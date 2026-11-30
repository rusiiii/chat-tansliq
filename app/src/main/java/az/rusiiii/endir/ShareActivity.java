package az.rusiiii.endir;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

/** Paylaş menyusundan açılan alt panel: format seç → endir. */
public class ShareActivity extends Activity {
    private String url;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent in = getIntent();
        String text = in.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null) text = in.getStringExtra(Intent.EXTRA_SUBJECT);
        url = Links.extract(text);
        if (url == null) {
            Toast.makeText(this, "Paylaşılan mətndə link tapılmadı", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        setContentView(R.layout.activity_share);
        ((TextView) findViewById(R.id.title)).setText("Endir · " + Links.platform(url));
        ((TextView) findViewById(R.id.link)).setText(url);

        Format.bind(findViewById(R.id.sheet), this::start);
        findViewById(R.id.cancel).setOnClickListener(v -> finish());
        findViewById(R.id.outside).setOnClickListener(v -> finish());
    }

    private void start(Format f) {
        DownloadService.start(this, url, f);
        Toast.makeText(this, f.label + " endirilir… Gedişatı bildirişdə izlə",
                Toast.LENGTH_SHORT).show();
        finish();
    }
}
