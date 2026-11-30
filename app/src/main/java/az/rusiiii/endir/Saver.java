package az.rusiiii.endir;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/** Hazır faylı qalereyaya (Movies / Music / Pictures → Endir) köçürür. */
public final class Saver {
    public static final class Saved {
        public final Uri uri;
        public final String mime;

        Saved(Uri uri, String mime) {
            this.uri = uri;
            this.mime = mime;
        }
    }

    private Saver() {}

    public static String mimeOf(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".webm")) return "video/webm";
        if (n.endsWith(".mkv")) return "video/x-matroska";
        if (n.endsWith(".mov")) return "video/quicktime";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".m4a")) return "audio/mp4";
        if (n.endsWith(".opus") || n.endsWith(".ogg")) return "audio/ogg";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        return null;
    }

    public static Saved save(Context c, File f) throws IOException {
        String name = f.getName();
        String mime = mimeOf(name);
        if (mime == null) mime = "application/octet-stream";
        ContentResolver cr = c.getContentResolver();

        Uri collection;
        String dirType;
        if (mime.startsWith("video")) {
            dirType = Environment.DIRECTORY_MOVIES;
            collection = Build.VERSION.SDK_INT >= 29
                    ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        } else if (mime.startsWith("audio")) {
            dirType = Environment.DIRECTORY_MUSIC;
            collection = Build.VERSION.SDK_INT >= 29
                    ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        } else {
            dirType = Environment.DIRECTORY_PICTURES;
            collection = Build.VERSION.SDK_INT >= 29
                    ? MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        }

        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, dirType + "/Endir");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = cr.insert(collection, v);
            if (uri == null) throw new IOException("Qalereyaya yazmaq olmadı");
            try (InputStream in = new FileInputStream(f);
                 OutputStream out = cr.openOutputStream(uri)) {
                if (out == null) throw new IOException("Qalereyaya yazmaq olmadı");
                copy(in, out);
            } catch (IOException e) {
                cr.delete(uri, null, null);
                throw e;
            }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(uri, v, null, null);
            return new Saved(uri, mime);
        }

        // Android 8–9: birbaşa ümumi qovluğa yazırıq və qalereyaya bildiririk.
        File dir = new File(Environment.getExternalStoragePublicDirectory(dirType), "Endir");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("Qovluq yaradılmadı");
        File out = unique(dir, name);
        try (InputStream in = new FileInputStream(f);
             OutputStream o = new FileOutputStream(out)) {
            copy(in, o);
        }
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DATA, out.getAbsolutePath());
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, out.getName());
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        Uri uri = cr.insert(collection, v);
        return new Saved(uri, mime);
    }

    private static File unique(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            f = new File(dir, base + " (" + i + ")" + ext);
            if (!f.exists()) return f;
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
