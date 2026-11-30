package az.rusiiii.endir;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLException;
import com.yausername.youtubedl_android.YoutubeDLRequest;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import kotlin.Unit;

/** Endirmələri növbə ilə arxa fonda icra edir, gedişatı bildirişdə göstərir. */
public class DownloadService extends Service {
    private static final String CH_PROGRESS = "progress";
    private static final String CH_DONE = "done";
    private static final int FG_ID = 1;

    private static final String EXTRA_URL = "url";
    private static final String EXTRA_FORMAT = "format";
    private static final String EXTRA_JOB = "job";
    private static final String ACTION_CANCEL = "az.rusiiii.endir.CANCEL";

    private static final AtomicInteger IDS = new AtomicInteger(100);

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicInteger pending = new AtomicInteger();
    private final Set<Integer> cancelled = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private NotificationManager nm;
    private volatile long lastNotify;

    public static void start(Context c, String url, Format f) {
        Intent i = new Intent(c, DownloadService.class)
                .putExtra(EXTRA_URL, url)
                .putExtra(EXTRA_FORMAT, f.name());
        c.startForegroundService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        nm = getSystemService(NotificationManager.class);
        NotificationChannel p = new NotificationChannel(CH_PROGRESS, "Endirmə gedişatı",
                NotificationManager.IMPORTANCE_LOW);
        NotificationChannel d = new NotificationChannel(CH_DONE, "Hazır fayllar",
                NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(p);
        nm.createNotificationChannel(d);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            if (pending.get() == 0) stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (ACTION_CANCEL.equals(intent.getAction())) {
            int job = intent.getIntExtra(EXTRA_JOB, -1);
            cancelled.add(job);
            YoutubeDL.getInstance().destroyProcessById(pid(job));
            return START_NOT_STICKY;
        }

        String url = intent.getStringExtra(EXTRA_URL);
        Format fmt;
        try {
            fmt = Format.valueOf(intent.getStringExtra(EXTRA_FORMAT));
        } catch (Exception e) {
            fmt = Format.BEST;
        }
        int job = IDS.incrementAndGet();
        int waiting = pending.incrementAndGet();

        Notification n = progress(job, Links.platform(url),
                waiting > 1 ? "Növbədə…" : "Hazırlanır…", -1);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(FG_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(FG_ID, n);
        }

        final Format f = fmt;
        worker.execute(() -> {
            try {
                run(job, url, f);
            } finally {
                if (pending.decrementAndGet() == 0) {
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    stopSelf(startId);
                }
            }
        });
        return START_NOT_STICKY;
    }

    private void run(int job, String url, Format fmt) {
        String platform = Links.platform(url);
        if (cancelled.remove(job)) return;
        File dir = new File(getCacheDir(), "dl/" + job);
        try {
            notifyProgress(job, platform, "Hazırlanır… (ilk dəfə bir az çəkir)", -1, true);
            Engine.init(this);
            Engine.maybeUpdate(this);

            String real = Links.resolve(url);
            deleteRecursive(dir);
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();

            try {
                download(job, platform, real, fmt, dir);
            } catch (YoutubeDLException e) {
                // Foto postda video olmur — avtomatik şəkil kimi götürürük.
                if (fmt != Format.PHOTO && isNoVideo(e.getMessage())) {
                    download(job, platform, real, Format.PHOTO, dir);
                } else {
                    throw e;
                }
            }

            List<File> files = results(dir);
            if (files.isEmpty()) throw new Exception("Fayl tapılmadı");

            notifyProgress(job, platform, "Qalereyaya yazılır…", -1, true);
            Saver.Saved first = null;
            String firstName = null;
            for (File f : files) {
                Saver.Saved s = Saver.save(this, f);
                if (first == null) {
                    first = s;
                    firstName = f.getName();
                }
            }
            done(job, platform, prettyName(firstName), files.size(), first);
        } catch (YoutubeDL.CanceledException e) {
            nm.cancel(job);
        } catch (Throwable e) {
            if (cancelled.remove(job)) {
                nm.cancel(job);
            } else {
                failed(job, platform, url, friendly(e.getMessage(), url));
            }
        } finally {
            deleteRecursive(dir);
        }
    }

    private void download(int job, String platform, String url, Format fmt, File dir)
            throws Exception {
        YoutubeDLRequest r = new YoutubeDLRequest(url);
        r.addOption("-o", dir.getAbsolutePath() + "/%(title).70B [%(id)s].%(ext)s");
        r.addOption("--no-playlist");
        r.addOption("--no-mtime"); // qalereyada ən üstdə görünsün
        r.addOption("--newline");
        File cookies = Engine.cookies(this);
        if (Links.isInstagram(url) && cookies.exists()) {
            r.addOption("--cookies", cookies.getAbsolutePath());
        }
        fmt.apply(r);

        String what = fmt == Format.MP3 ? "Səs" : fmt == Format.PHOTO ? "Şəkil" : "Video";
        notifyProgress(job, platform, what + " endirilir…", -1, true);
        YoutubeDL.getInstance().execute(r, pid(job), (progress, eta, line) -> {
            String text = what + " endirilir…";
            int p = progress == null ? -1 : Math.round(progress);
            if (line != null) {
                if (line.contains("[Merger]") || line.contains("[VideoRemuxer]")) {
                    text = "Birləşdirilir…";
                    p = -1;
                } else if (line.contains("[ExtractAudio]")) {
                    text = "MP3-ə çevrilir…";
                    p = -1;
                }
            }
            notifyProgress(job, platform, text, p, false);
            return Unit.INSTANCE;
        });
    }

    // ---------- bildirişlər ----------

    private void notifyProgress(int job, String platform, String text, int percent, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotify < 700) return;
        lastNotify = now;
        nm.notify(FG_ID, progress(job, platform, text, percent));
    }

    private Notification progress(int job, String platform, String text, int percent) {
        int queued = Math.max(0, pending.get() - 1);
        String title = "Endir · " + platform;
        if (queued > 0) title += "  (+" + queued + " növbədə)";
        Intent cancel = new Intent(this, DownloadService.class)
                .setAction(ACTION_CANCEL)
                .putExtra(EXTRA_JOB, job);
        PendingIntent pi = PendingIntent.getService(this, job, cancel,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CH_PROGRESS)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(title)
                .setContentText(percent >= 0 ? text + "  " + percent + "%" : text)
                .setProgress(100, Math.max(0, percent), percent < 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setColor(getColor(R.color.accent))
                .addAction(0, "Ləğv et", pi);
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }

    private void done(int job, String platform, String name, int count, Saver.Saved s) {
        Notification.Builder b = new Notification.Builder(this, CH_DONE)
                .setSmallIcon(R.drawable.ic_notif)
                .setColor(getColor(R.color.accent))
                .setContentTitle("Hazırdır ✓  " + platform)
                .setContentText(count > 1 ? name + "  (+" + (count - 1) + " fayl)" : name)
                .setAutoCancel(true);
        if (s != null && s.uri != null) {
            Intent open = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(s.uri, s.mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            b.setContentIntent(PendingIntent.getActivity(this, job, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));

            Intent share = new Intent(Intent.ACTION_SEND)
                    .setType(s.mime)
                    .putExtra(Intent.EXTRA_STREAM, s.uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(share, "Paylaş")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            b.addAction(0, "Paylaş", PendingIntent.getActivity(this, job + 50000, chooser,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        nm.notify(job, b.build());
    }

    private void failed(int job, String platform, String url, String message) {
        Notification.Builder b = new Notification.Builder(this, CH_DONE)
                .setSmallIcon(R.drawable.ic_notif)
                .setColor(0xFFB91C1C)
                .setContentTitle("Alınmadı · " + platform)
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setAutoCancel(true);
        Intent app = new Intent(this, MainActivity.class)
                .putExtra(MainActivity.EXTRA_URL, url)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        b.setContentIntent(PendingIntent.getActivity(this, job, app,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        nm.notify(job, b.build());
    }

    // ---------- köməkçilər ----------

    private static String pid(int job) {
        return "job" + job;
    }

    private static boolean isNoVideo(String err) {
        if (err == null) return false;
        String e = err.toLowerCase(Locale.ROOT);
        return e.contains("no video formats") || e.contains("no formats found")
                || e.contains("there is no video in this post");
    }

    static String friendly(String err, String url) {
        String e = err == null ? "" : err;
        String l = e.toLowerCase(Locale.ROOT);
        if (Links.isInstagram(url) && (l.contains("login") || l.contains("rate-limit")
                || l.contains("cookies") || l.contains("not available")
                || l.contains("401") || l.contains("403"))) {
            return "Instagram giriş tələb edir. Endir tətbiqini aç → «Instagram-a daxil ol», sonra yenidən yoxla.";
        }
        if (l.contains("private")) return "Bu paylaşım gizlidir (private) — endirmək olmur.";
        if (l.contains("unsupported url")) return "Bu link dəstəklənmir.";
        if (l.contains("sign in to confirm") || l.contains("not a bot")) {
            return "YouTube yoxlama istəyir. Tətbiqdə «Yenilə» bas və bir az sonra yenidən yoxla.";
        }
        if (l.contains("unable to download") || l.contains("timed out")
                || l.contains("network") || l.contains("resolve host")) {
            return "İnternet bağlantısını yoxla və yenidən cəhd et.";
        }
        if (l.contains("no space")) return "Telefonda yer qalmayıb.";
        for (String line : e.split("\n")) {
            if (line.startsWith("ERROR:")) {
                String m = line.substring(6).trim();
                return m.length() > 220 ? m.substring(0, 220) + "…" : m;
            }
        }
        String m = e.trim();
        if (m.isEmpty()) m = "Naməlum xəta";
        return m.length() > 220 ? m.substring(0, 220) + "…" : m;
    }

    private static List<File> results(File dir) {
        List<File> out = new ArrayList<>();
        File[] all = dir.listFiles();
        if (all == null) return out;
        Arrays.sort(all);
        for (File f : all) {
            if (f.isFile() && f.length() > 0 && Saver.mimeOf(f.getName()) != null) out.add(f);
        }
        return out;
    }

    private static String prettyName(String file) {
        if (file == null) return "";
        String n = file.replaceAll("\\s*\\[[^\\]]*\\]\\.[A-Za-z0-9]+$", "");
        return n.isEmpty() ? file : n;
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRecursive(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
