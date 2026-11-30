package az.rusiiii.endir;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Paylaşılan mətndən linki çıxarmaq və platformanı tanımaq. */
public final class Links {
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"']+");

    private Links() {}

    public static String extract(String text) {
        if (text == null) return null;
        Matcher m = URL.matcher(text);
        return m.find() ? m.group() : null;
    }

    public static String platform(String url) {
        String l = url == null ? "" : url.toLowerCase(Locale.ROOT);
        if (l.contains("instagram.com") || l.contains("instagr.am")) return "Instagram";
        if (l.contains("tiktok.com")) return "TikTok";
        if (l.contains("youtube.com") || l.contains("youtu.be")) return "YouTube";
        if (l.contains("pinterest.") || l.contains("pin.it")) return "Pinterest";
        return "Link";
    }

    public static boolean isInstagram(String url) {
        return "Instagram".equals(platform(url));
    }

    /** pin.it kimi qısa linkləri açır (yt-dlp-yə tam link verilsin). */
    public static String resolve(String url) {
        String l = url.toLowerCase(Locale.ROOT);
        if (!l.contains("://pin.it/")) return url;
        String current = url;
        try {
            for (int i = 0; i < 6; i++) {
                HttpURLConnection c = (HttpURLConnection) new URL(current).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(10000);
                c.setReadTimeout(10000);
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Mobile");
                int code = c.getResponseCode();
                String next = c.getHeaderField("Location");
                c.disconnect();
                if (code < 300 || code >= 400 || next == null) break;
                current = new URL(new URL(current), next).toString();
                if (current.contains("/pin/")) break;
            }
        } catch (Exception ignored) {
            // açılmasa, orijinal linklə yoxlayırıq
        }
        return current;
    }
}
