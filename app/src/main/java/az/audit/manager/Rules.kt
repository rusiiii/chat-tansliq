package az.audit.manager

import java.util.Locale

/**
 * Daimi qaydalar (söndürülmür):
 *  1) Ərəb (Fars daxil), Kiril (Rus), Erməni yazısı olan profillərə follow, like, stori baxışı və şərh bəyənməsi edilmir.
 *  2) "Adları nəzərə al" rejimində yalnız düzgün yazılmış (Latın əlifbası, Baş Hərflə) adı olanlara follow edilir.
 */
object Rules {
    private fun blockedCp(c: Int): Boolean =
        (c in 0x0600..0x06FF) || (c in 0x0750..0x077F) || (c in 0x08A0..0x08FF) ||
        (c in 0xFB50..0xFDFF) || (c in 0xFE70..0xFEFF) ||            // Ərəb / Fars
        (c in 0x0400..0x052F) || (c in 0x1C80..0x1C8F) || (c in 0x2DE0..0x2DFF) || (c in 0xA640..0xA69F) || // Kiril
        (c in 0x0530..0x058F) || (c in 0xFB13..0xFB17)               // Erməni

    fun hasBlockedScript(s: String?): Boolean {
        if (s.isNullOrEmpty()) return false
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (blockedCp(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    fun anyBlocked(texts: Iterable<String?>): Boolean = texts.any { hasBlockedScript(it) }

    /** Düzgün ad: 1-3 söz, hər söz Latın hərfləri ilə, Baş Hərflə başlayır, qalanı kiçik (Ana-Maria də olar). */
    fun properName(display: String?, username: String): Boolean {
        val d = display?.trim() ?: return false
        if (d.isEmpty() || d.equals(username, ignoreCase = true)) return false
        val words = d.split(Regex("\\s+"))
        if (words.size !in 1..3) return false
        for (w in words) {
            for (part in w.split('-')) {
                if (part.length < 2 || part.length > 20) return false
                var i = 0
                var first = true
                while (i < part.length) {
                    val cp = part.codePointAt(i)
                    if (!Character.isLetter(cp)) return false
                    if (Character.UnicodeScript.of(cp) != Character.UnicodeScript.LATIN) return false
                    if (first) { if (!Character.isUpperCase(cp)) return false }
                    else if (Character.isUpperCase(cp)) return false
                    first = false
                    i += Character.charCount(cp)
                }
            }
        }
        return true
    }

    fun lower(s: String) = s.lowercase(Locale.ROOT)

    /** "Təsdiqlənmiş hesab" (mavi qalıq) işarəsi: "Verified", "ad, Verified", "ad Verified". */
    fun isVerifiedLabel(s: String?): Boolean {
        val t = s?.trim()?.lowercase(Locale.ROOT) ?: return false
        if (t.isEmpty() || t.length > 90) return false
        return t == "verified" || t == "verified account" || t.endsWith(", verified") || t.endsWith(" verified") ||
            t == "doğrulanmış hesap" || t == "doğrulanmış" || t.endsWith(" doğrulanmış hesap") || t == "onaylı hesap" ||
            t == "подтвержденный аккаунт"
    }

    /** Ekranın yuxarı hissəsində (Y < [maxTop]) təsdiqlənmiş hesab işarəsi varmı. */
    fun verifiedAbove(root: android.view.accessibility.AccessibilityNodeInfo, maxTop: Int): Boolean {
        val r = android.graphics.Rect()
        for (n in Screen.ordered(root)) {
            if (!isVerifiedLabel(n.text?.toString()) && !isVerifiedLabel(n.contentDescription?.toString())) continue
            n.getBoundsInScreen(r)
            if (r.width() > 0 && r.top < maxTop) return true
        }
        return false
    }

    /** Sponsorlu / reklam yazısı (dəqiq söz). */
    fun isSponsoredLabel(s: String?): Boolean {
        val t = s?.trim()?.lowercase(Locale.ROOT) ?: return false
        return t == "sponsored" || t == "sponsorlu" || t == "reklam" || t == "реклама" || t == "paid partnership" ||
            t.startsWith("sponsored ") || t.startsWith("sponsorlu ")
    }
}
