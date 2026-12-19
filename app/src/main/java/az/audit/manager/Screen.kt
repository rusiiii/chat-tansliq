package az.audit.manager

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/** Instagram ekranını oxumaq üçün ortaq köməkçilər (hər iki bölmə istifadə edir). */
object Screen {

    /** [textOnly] = siyahı yalnız mətn sətirlərindən oxunub, storisi olub-olmaması bilinmir. */
    class Users(val all: List<String>, val withStory: List<String>, val textOnly: Boolean = false)

    private val uiWords = setOf(
        "followers", "following", "mutual", "search", "remove", "message", "follow", "requested",
        "suggested", "likes", "verified", "all", "categories", "default", "earliest", "latest",
        "sort", "by", "date", "followed", "you", "your", "back", "close", "more", "view", "profile",
        "story", "stories", "posts", "reels", "tagged", "edit", "now", "yes", "no"
    )
    private val countRe = Regex("^[0-9][0-9.,]*[km]?$")

    private fun candidate(text: String): String? {
        val t = text.trim().lowercase(Locale.ROOT)
        if (t.length < 3 || t.contains(' ') || t in uiWords || countRe.matches(t)) return null
        val u = FileParser.normalize(t) ?: return null
        if (u.all { it.isDigit() || it == '.' || it == '_' }) return null
        return u
    }

    /** Ehtiyat üsul: sətirləri ekrandakı mövqeyinə görə qruplaşdırıb hər sətirin ilk istifadəçi adını götürür. */
    private val ringRe = Regex("^@\\d{6,}$")

    /** Sətirlərdən (ad, mərkəzY) siyahısı və stori halqası işarələrinin mərkəz Y-ləri. */
    private fun rowUsers(root: AccessibilityNodeInfo, screenH: Int, limitY: Int = Int.MAX_VALUE): Users {
        class T(val text: String, val top: Int, val left: Int)
        val items = ArrayList<T>()
        val r = Rect()
        val rings = ArrayList<Int>()
        for (n in ordered(root)) {
            val dd = n.contentDescription?.toString()?.trim() ?: ""
            if (dd.isNotEmpty() && ringRe.matches(dd)) {
                n.getBoundsInScreen(r)
                if (r.width() > 0 && r.height() > 0 && r.top >= screenH * 0.12 && r.top < limitY) rings.add(r.centerY())
            }
        }
        for (n in ordered(root)) {
            val t = n.text?.toString()?.trim() ?: continue
            if (t.isEmpty() || (n.className?.toString() ?: "").contains("EditText")) continue
            n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.top < screenH * 0.12 || r.top >= limitY) continue
            items.add(T(t, r.top, r.left))
        }
        items.sortWith(compareBy({ it.top }, { it.left }))
        val out = LinkedHashSet<String>()
        val story = LinkedHashSet<String>()
        val gap = (screenH * 0.04).toInt()
        val near = (screenH * 0.07).toInt()
        var lastTop = Int.MIN_VALUE
        var rowDone = false
        for (x in items) {
            if (lastTop == Int.MIN_VALUE || x.top - lastTop > gap) rowDone = false
            lastTop = x.top
            if (rowDone) continue
            val u = candidate(x.text) ?: continue
            out.add(u)
            // halqa işarəsi bu sətrin adına yaxındırsa, istifadəçinin storisi var
            val cy = x.top + (screenH * 0.012).toInt()
            if (rings.any { Math.abs(it - cy) <= near }) story.add(u)
            rowDone = true
        }
        return Users(out.toList(), story.toList(), true)
    }

    private val storyRe = Regex("view\\s+([a-z0-9._]+)['’]s\\s+(?:\\w+\\s+)?story", RegexOption.IGNORE_CASE)
    private val profileRe = Regex("go to\\s+([a-z0-9._]+)['’]s\\s+profile", RegexOption.IGNORE_CASE)
    private val ownerRe = Regex("([a-z0-9._]+)['’]s\\s+(?:profile|story)", RegexOption.IGNORE_CASE)

    fun norm(s: CharSequence?): String = s?.toString()?.trim()?.lowercase(Locale.ROOT)?.replace("\u0307", "") ?: ""

    /** Bütün elementlər, oxuma sırası ilə. */
    fun ordered(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 60 || out.size > 3000) return
            out.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(root, 0)
        return out
    }

    /**
     * Siyahı ekranından (bəyənənlər, izləyicilər) istifadəçilər:
     * "View X's story" = storisi var, "Go to X's profile" = storisi yoxdur.
     */
    fun users(root: AccessibilityNodeInfo, screenH: Int = 2400, limitY: Int = Int.MAX_VALUE): Users {
        val everyone = LinkedHashSet<String>()
        val withStory = LinkedHashSet<String>()
        for (n in ordered(root)) {
            val d = n.contentDescription?.toString() ?: continue
            if (limitY != Int.MAX_VALUE) {
                val b = Rect(); n.getBoundsInScreen(b)
                if (b.top >= limitY) continue
            }
            val s = storyRe.find(d)
            if (s != null) {
                val u = s.groupValues[1].lowercase(Locale.ROOT)
                everyone.add(u)
                withStory.add(u)
                continue
            }
            val p = profileRe.find(d)
            if (p != null) everyone.add(p.groupValues[1].lowercase(Locale.ROOT))
        }
        if (everyone.size >= 3) return Users(everyone.toList(), withStory.toList())
        val rows = rowUsers(root, screenH, limitY)
        return if (rows.all.size > everyone.size) rows
        else Users(everyone.toList(), withStory.toList())
    }

    private val picRe = Regex("profile picture of\\s+([a-z0-9._]+)", RegexOption.IGNORE_CASE)
    private val picRe2 = Regex("([a-z0-9._]+)['’]s profile picture", RegexOption.IGNORE_CASE)

    /** Şərh sətirlərinin avatarları: (istifadəçi adı, mərkəz Y). */
    fun commentAvatars(root: AccessibilityNodeInfo, screenH: Int): List<Pair<String, Int>> {
        val out = ArrayList<Pair<String, Int>>()
        val r = Rect()
        for (n in ordered(root)) {
            val d = n.contentDescription?.toString()?.trim() ?: continue
            n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) continue
            val m = storyRe.find(d)?.let { it.groupValues[1] } ?: (profileRe.find(d) ?: picRe.find(d) ?: picRe2.find(d))?.groupValues?.get(1) ?: continue
            out.add(Pair(m.lowercase(Locale.ROOT), r.centerY()))
        }
        return out
    }

    /** Şərh siyahısı: avatar təsvirlərindən istifadəçilər, storisi olanlar (View X's story və ya halqa işarəsi). */
    fun commentUsers(root: AccessibilityNodeInfo, screenH: Int, limitY: Int = Int.MAX_VALUE): Users {
        class A(val name: String, val y: Int)
        val avatars = ArrayList<A>()
        val all = LinkedHashSet<String>()
        val story = LinkedHashSet<String>()
        val rings = ArrayList<Int>()
        val r = Rect()
        for (n in ordered(root)) {
            val d = n.contentDescription?.toString()?.trim() ?: continue
            if (d.isEmpty()) continue
            n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0 || r.top < screenH * 0.10 || r.top >= limitY) continue
            if (ringRe.matches(d)) { rings.add(r.centerY()); continue }
            val s = storyRe.find(d)
            if (s != null) {
                val u = s.groupValues[1].lowercase(Locale.ROOT)
                all.add(u); story.add(u); continue
            }
            val m = profileRe.find(d) ?: picRe.find(d) ?: picRe2.find(d)
            if (m != null) {
                val u = m.groupValues[1].lowercase(Locale.ROOT)
                all.add(u); avatars.add(A(u, r.centerY()))
            }
        }
        val near = (screenH * 0.07).toInt()
        for (y in rings) {
            val a = avatars.minByOrNull { Math.abs(it.y - y) } ?: continue
            if (Math.abs(a.y - y) <= near) story.add(a.name)
        }
        return Users(all.toList(), story.toList(), false)
    }

    /** Elementin təsvirindən sahibin adı ("Go to X's profile" / "X's story"). */
    fun ownerFromDesc(d: String): String? {
        val m = ownerRe.find(d) ?: return null
        return m.groupValues[1].lowercase(Locale.ROOT)
    }

    fun findEditText(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (n in ordered(root)) {
            if ((n.className?.toString() ?: "").contains("EditText")) return n
        }
        return null
    }

    /** Ekranın element ağacını mətnə çevirir (diaqnostika faylı üçün). */
    fun dump(root: AccessibilityNodeInfo, limit: Int = 900): String {
        val sb = StringBuilder()
        var lines = 0
        val r = Rect()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (lines >= limit || depth > 60) return
            lines++
            val cn = (n.className?.toString() ?: "").substringAfterLast('.')
            val t = n.text?.toString()?.take(80)?.replace("\n", " ") ?: ""
            val d = n.contentDescription?.toString()?.take(80)?.replace("\n", " ") ?: ""
            val hint = n.hintText?.toString()?.take(60)?.replace("\n", " ") ?: ""
            n.getBoundsInScreen(r)
            sb.append("  ".repeat(depth)).append(cn)
            if (t.isNotEmpty()) sb.append(" t=\"").append(t).append('"')
            if (d.isNotEmpty()) sb.append(" d=\"").append(d).append('"')
            if (hint.isNotEmpty()) sb.append(" hint=\"").append(hint).append('"')
            if (n.isClickable) sb.append(" [click]")
            if (n.isScrollable) sb.append(" [scroll]")
            if (n.isFocused) sb.append(" [focus]")
            sb.append(" @").append(r.left).append(',').append(r.top).append(',')
                .append(r.right).append(',').append(r.bottom)
            sb.append('\n')
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(root, 0)
        return sb.toString()
    }
}
