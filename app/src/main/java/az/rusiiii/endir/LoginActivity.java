package az.rusiiii.endir;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Öz Instagram hesabına daxil olmaq üçün. Parol tətbiqdə saxlanmır —
 * yalnız giriş cookie-ləri telefonun daxili yaddaşında qalır (yt-dlp üçün).
 */
public class LoginActivity extends Activity {
    private static final String IG = "https://www.instagram.com";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebView web;
    private boolean saved;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (checkAndSave()) return;
            handler.postDelayed(this, 1500);
        }
    };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        setContentView(web);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUserAgentString(s.getUserAgentString().replace("; wv", ""));

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                checkAndSave();
            }
        });
        web.loadUrl(IG + "/accounts/login/");
        handler.postDelayed(poll, 1500);
        Toast.makeText(this, "Öz Instagram hesabına daxil ol", Toast.LENGTH_LONG).show();
    }

    private boolean checkAndSave() {
        if (saved) return true;
        String cookies = CookieManager.getInstance().getCookie(IG);
        if (cookies == null || !cookies.contains("sessionid=")) return false;
        try {
            write(Engine.cookies(this), cookies);
            saved = true;
            Toast.makeText(this, "Instagram-a daxil olundu ✓", Toast.LENGTH_SHORT).show();
            setResult(RESULT_OK);
            finish();
        } catch (Exception e) {
            Toast.makeText(this, "Saxlamaq olmadı: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
        return saved;
    }

    /** Netscape cookies.txt formatı (yt-dlp --cookies). */
    private static void write(File out, String header) throws Exception {
        long exp = System.currentTimeMillis() / 1000 + 365L * 24 * 3600;
        StringBuilder sb = new StringBuilder("# Netscape HTTP Cookie File\n");
        for (String part : header.split(";")) {
            String p = part.trim();
            int eq = p.indexOf('=');
            if (eq <= 0) continue;
            sb.append(".instagram.com\tTRUE\t/\tTRUE\t").append(exp).append('\t')
                    .append(p.substring(0, eq)).append('\t')
                    .append(p.substring(eq + 1)).append('\n');
        }
        try (FileOutputStream o = new FileOutputStream(out)) {
            o.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(poll);
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
