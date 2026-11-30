package az.rusiiii.endir;

import android.content.Context;
import android.content.SharedPreferences;

import com.yausername.ffmpeg.FFmpeg;
import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLException;

import java.io.File;

/** yt-dlp mühərriki: işə salma, yeniləmə, cookie faylı. */
public final class Engine {
    private static final long AUTO_UPDATE_EVERY = 3L * 24 * 60 * 60 * 1000; // 3 gün
    private static boolean ready;

    private Engine() {}

    public static synchronized void init(Context c) throws YoutubeDLException {
        if (ready) return;
        Context app = c.getApplicationContext();
        YoutubeDL.getInstance().init(app);
        FFmpeg.getInstance().init(app);
        ready = true;
    }

    /** @return true — yeni versiya yükləndi, false — artıq ən sonuncudur. */
    public static boolean update(Context c) throws YoutubeDLException {
        init(c);
        prefs(c).edit().putLong("last_update", System.currentTimeMillis()).apply();
        YoutubeDL.UpdateStatus s = YoutubeDL.getInstance()
                .updateYoutubeDL(c.getApplicationContext(), YoutubeDL.UpdateChannel._STABLE);
        return s == YoutubeDL.UpdateStatus.DONE;
    }

    /** Saytlar tez-tez dəyişir — yt-dlp-ni arada bir özümüz yeniləyirik. */
    public static void maybeUpdate(Context c) {
        long last = prefs(c).getLong("last_update", 0);
        if (System.currentTimeMillis() - last < AUTO_UPDATE_EVERY) return;
        try {
            update(c);
        } catch (Exception ignored) {
            // internet yoxdursa, mövcud versiya ilə davam edirik
        }
    }

    public static String version(Context c) {
        String v = YoutubeDL.getInstance().versionName(c.getApplicationContext());
        return v == null ? "?" : v;
    }

    public static File cookies(Context c) {
        return new File(c.getFilesDir(), "instagram_cookies.txt");
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("engine", Context.MODE_PRIVATE);
    }
}
