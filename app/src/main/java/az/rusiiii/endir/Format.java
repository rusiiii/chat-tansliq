package az.rusiiii.endir;

import android.view.View;

import com.yausername.youtubedl_android.YoutubeDLRequest;

import java.util.function.Consumer;

/** Endirmə formatları və onların yt-dlp seçimləri. */
public enum Format {
    BEST(R.id.fmt_best, "Video (ən yaxşı)"),
    P720(R.id.fmt_720, "Video 720p"),
    P480(R.id.fmt_480, "Video 480p"),
    MP3(R.id.fmt_mp3, "MP3"),
    PHOTO(R.id.fmt_photo, "Şəkil");

    public final int buttonId;
    public final String label;

    Format(int buttonId, String label) {
        this.buttonId = buttonId;
        this.label = label;
    }

    /** Formatı yt-dlp sorğusuna tətbiq edir. */
    public void apply(YoutubeDLRequest r) {
        switch (this) {
            case BEST:
                video(r, 1080);
                break;
            case P720:
                video(r, 720);
                break;
            case P480:
                video(r, 480);
                break;
            case MP3:
                r.addOption("-f", "ba/b");
                r.addOption("-x");
                r.addOption("--audio-format", "mp3");
                r.addOption("--audio-quality", "0");
                break;
            case PHOTO:
                // Foto postlarda video yoxdur — əsl şəkli (ən böyük ölçü) götürürük.
                r.addOption("--skip-download");
                r.addOption("--write-thumbnail");
                r.addOption("--convert-thumbnails", "jpg");
                r.addOption("--ignore-no-formats-error");
                break;
        }
    }

    private static void video(YoutubeDLRequest r, int maxHeight) {
        // Göstərilən hündürlüyə qədər ən yaxşısı; eyni ölçüdə H.264 üstün tutulur
        // ki, bütün telefonların qalereyasında rahat açılsın.
        r.addOption("-f", "bv*+ba/b");
        r.addOption("-S", "res:" + maxHeight + ",vcodec:h264,acodec:m4a");
        r.addOption("--merge-output-format", "mp4");
        r.addOption("--remux-video", "mp4");
    }

    /** Düymələri (layout/formats.xml) formatlara bağlayır. */
    public static void bind(View root, Consumer<Format> onPick) {
        for (Format f : values()) {
            View b = root.findViewById(f.buttonId);
            if (b != null) b.setOnClickListener(v -> onPick.accept(f));
        }
    }
}
