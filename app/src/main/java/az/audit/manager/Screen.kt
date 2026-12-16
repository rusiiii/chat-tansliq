package az.audit.manager

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/** Instagram ekranını oxumaq üçün ortaq köməkçilər (hər iki bölmə istifadə edir). */
object Screen {

    class Users(val all: List<String>, val withStory: List<String>)

    private val storyRe = Regex("view\\s+([a-z0-9._]+)['’]s\\s+(?:\\w+\\s+)?story", RegexOption.IGNORE_CASE)
    private val profileRe = Regex("go to\\s+([a-z0-9._]+)['’]s\\s+profile", RegexOption.IGNORE_CASE)
    private val ownerRe = Regex("([a-z0-9._]+)['’]s\\s+(?:profile|story)", RegexOption.IGNORE_CASE)

    fun norm(s: CharSequence?): String = s?.toString()?.trim()?.lowercase(Locale.ROOT) ?: ""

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
    fun users(root: AccessibilityNodeInfo): Users {
        val everyone = LinkedHashSet<String>()
        val withStory = LinkedHashSet<String>()
        for (n in ordered(root)) {
            val d = n.contentDescription?.toString() ?: continue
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
        return Users(everyone.toList(), withStory.toList())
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
