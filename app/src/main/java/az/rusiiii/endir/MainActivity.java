package az.rusiiii.endir;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    public static final String EXTRA_URL = "url";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private EditText urlField;
    private TextView igStatus, engineStatus;
    private Button igButton, updateButton;
    private volatile boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        urlField = findViewById(R.id.url);
        igStatus = findViewById(R.id.ig_status);
        engineStatus = findViewById(R.id.engine_status);
        igButton = findViewById(R.id.ig_login);
        updateButton = findViewById(R.id.update);

        findViewById(R.id.open_smm).setOnClickListener(v -> {
            startActivity(new Intent(this, SmmActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
            finish();
        });

        findViewById(R.id.paste).setOnClickListener(v -> {
            String clip = clipboardLink();
            if (clip != null) urlField.setText(clip);
            else Toast.makeText(this, "Buferdə link yoxdur", Toast.LENGTH_SHORT).show();
        });

        Format.bind(getWindow().getDecorView(), f -> {
            String url = Links.extract(urlField.getText().toString());
            if (url == null) {
                Toast.makeText(this, "Əvvəlcə linki yapışdır", Toast.LENGTH_SHORT).show();
                return;
            }
            DownloadService.start(this, url, f);
            Toast.makeText(this, f.label + " endirilir… Gedişatı bildirişdə izlə",
                    Toast.LENGTH_SHORT).show();
            urlField.setText("");
        });

        igButton.setOnClickListener(v -> {
            if (Engine.cookies(this).exists()) {
                //noinspection ResultOfMethodCallIgnored
                Engine.cookies(this).delete();
                CookieManager.getInstance().removeAllCookies(null);
                refreshInstagram();
                Toast.makeText(this, "Instagram-dan çıxış edildi", Toast.LENGTH_SHORT).show();
            } else {
                startActivity(new Intent(this, LoginActivity.class));
            }
        });

        updateButton.setOnClickListener(v -> updateEngine(true));

        String fromNotif = getIntent().getStringExtra(EXTRA_URL);
        if (fromNotif != null) urlField.setText(fromNotif);

        askPermissions();
        prepareEngine();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String u = intent.getStringExtra(EXTRA_URL);
        if (u != null) urlField.setText(u);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshInstagram();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // Bufer yalnız pəncərə fokusda olanda oxuna bilir (Android 10+).
        if (hasFocus && urlField.getText().length() == 0) {
            String clip = clipboardLink();
            if (clip != null && !"Link".equals(Links.platform(clip))) urlField.setText(clip);
        }
    }

    private String clipboardLink() {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        if (cm == null || !cm.hasPrimaryClip()) return null;
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return null;
        CharSequence t = clip.getItemAt(0).coerceToText(this);
        return t == null ? null : Links.extract(t.toString());
    }

    private void refreshInstagram() {
        if (Engine.cookies(this).exists()) {
            igStatus.setText("Daxil olunub ✓ — gizli olmayan bütün postlar endirilir.");
            igButton.setText("Çıxış et");
        } else {
            igStatus.setText("Daxil olunmayıb. Instagram bəzi videolar üçün giriş istəyir — "
                    + "«alınmadı» desə, buradan öz hesabına daxil ol.");
            igButton.setText("Instagram-a daxil ol");
        }
    }

    private void prepareEngine() {
        engineStatus.setText("Hazırlanır… (ilk açılışda bir neçə saniyə)");
        new Thread(() -> {
            try {
                Engine.init(this);
                String v = Engine.version(this);
                ui.post(() -> engineStatus.setText("Versiya: " + v));
                if (getSharedPreferences("engine", MODE_PRIVATE).getLong("last_update", 0) == 0) {
                    ui.post(() -> updateEngine(false));
                }
            } catch (Exception e) {
                ui.post(() -> engineStatus.setText("Xəta: " + e.getMessage()));
            }
        }).start();
    }

    private void updateEngine(boolean manual) {
        if (busy) return;
        busy = true;
        updateButton.setEnabled(false);
        engineStatus.setText("Yenilənir…");
        new Thread(() -> {
            String msg;
            try {
                boolean changed = Engine.update(this);
                msg = changed ? "Yeniləndi ✓" : "Artıq ən son versiyadır ✓";
            } catch (Exception e) {
                msg = "Yeniləmək olmadı — internetə bax";
            }
            final String m = msg;
            String v;
            try {
                v = Engine.version(this);
            } catch (Exception e) {
                v = "?";
            }
            final String ver = v;
            ui.post(() -> {
                busy = false;
                updateButton.setEnabled(true);
                engineStatus.setText("Versiya: " + ver + "  ·  " + m);
                if (manual) Toast.makeText(this, m, Toast.LENGTH_SHORT).show();
            });
        }).start();
    }

    private void askPermissions() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 1);
    }
}
