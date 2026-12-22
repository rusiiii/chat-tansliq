package az.audit.manager

import android.content.Context
import android.content.SharedPreferences

/**
 * Etkileşim modulunun bütün ayarları və davamlı vəziyyəti (öz faylında: "engage_settings").
 * Hər dəyişiklik dərhal yazılır; proqram bağlansa belə seans məlumatları itmir.
 */
object EngageStore {
    private var prefs: SharedPreferences? = null

    fun init(c: Context) {
        if (prefs != null) return
        prefs = c.applicationContext.getSharedPreferences("engage_settings", Context.MODE_PRIVATE)
        migrateLinks()
    }

    /** Köhnə çoxsətirli "links" sahəsi varsa, 10 ayrı xanaya köçürülür (itki olmasın). */
    private fun migrateLinks() {
        val old = gs("links", "")
        if (old.isBlank()) return
        if ((0 until LINK_SLOTS).all { linkSlot(it).isEmpty() }) {
            val l = old.split('\n', ' ', ',', ';', '\t').map { it.trim() }.filter { it.startsWith("http") }.distinct()
            l.take(LINK_SLOTS).forEachIndexed { i, u -> setLinkSlot(i, u) }
        }
        ss("links", "")
    }

    const val LINK_SLOTS = 10
    fun linkSlot(i: Int): String = gs("lnSlot$i", "")
    fun setLinkSlot(i: Int, v: String) = ss("lnSlot$i", v.trim())

    private fun gi(k: String, d: Int) = prefs?.getInt(k, d) ?: d
    private fun si(k: String, v: Int) { prefs?.edit()?.putInt(k, v)?.apply() }
    private fun gl(k: String, d: Long) = prefs?.getLong(k, d) ?: d
    private fun sl(k: String, v: Long) { prefs?.edit()?.putLong(k, v)?.apply() }
    private fun gs(k: String, d: String) = prefs?.getString(k, d) ?: d
    private fun ss(k: String, v: String) { prefs?.edit()?.putString(k, v)?.apply() }
    private fun gb(k: String, d: Boolean) = prefs?.getBoolean(k, d) ?: d
    private fun sb(k: String, v: Boolean) { prefs?.edit()?.putBoolean(k, v)?.apply() }

    // ---------- seans ----------
    var sessMin: Int get() = gi("sessMin", 120); set(v) = si("sessMin", v)
    var brkOn: Boolean get() = gb("brkOn", true); set(v) = sb("brkOn", v)
    var brkEveryMin: Int get() = gi("brkEveryMin", 20); set(v) = si("brkEveryMin", v)
    var brkEveryMax: Int get() = gi("brkEveryMax", 35); set(v) = si("brkEveryMax", v)
    var brkLenMin: Int get() = gi("brkLenMin", 3); set(v) = si("brkLenMin", v)
    var brkLenMax: Int get() = gi("brkLenMax", 8); set(v) = si("brkLenMax", v)
    var gapMin: Int get() = gi("gapMin", 25); set(v) = si("gapMin", v)
    var gapMax: Int get() = gi("gapMax", 90); set(v) = si("gapMax", v)
    var warmMin: Int get() = gi("warmMin", 5); set(v) = si("warmMin", v)
    var offMin: Int get() = gi("offMin", 5); set(v) = si("offMin", v)
    val links: String get() = (0 until LINK_SLOTS).map { linkSlot(it) }.filter { it.isNotEmpty() }.joinToString("\n")

    // ---------- ana səhifə lenti ----------
    var fdOn: Boolean get() = gb("fdOn", true); set(v) = sb("fdOn", v)
    var fdW: Int get() = gi("fdW", 3); set(v) = si("fdW", v)
    var fdDurMin: Int get() = gi("fdDurMin", 40); set(v) = si("fdDurMin", v)
    var fdDurMax: Int get() = gi("fdDurMax", 100); set(v) = si("fdDurMax", v)
    var fdLike: Boolean get() = gb("fdLike", true); set(v) = sb("fdLike", v)
    var fdLkMin: Int get() = gi("fdLkMin", 1); set(v) = si("fdLkMin", v)
    var fdLkMax: Int get() = gi("fdLkMax", 3); set(v) = si("fdLkMax", v)
    var fdProb: Int get() = gi("fdProb", 60); set(v) = si("fdProb", v)
    var fdComment: Boolean get() = gb("fdComment", false); set(v) = sb("fdComment", v)

    // ---------- ana səhifə storiləri ----------
    var stOn: Boolean get() = gb("stOn", true); set(v) = sb("stOn", v)
    var stW: Int get() = gi("stW", 3); set(v) = si("stW", v)
    var stMin: Int get() = gi("stMin", 2); set(v) = si("stMin", v)
    var stMax: Int get() = gi("stMax", 4); set(v) = si("stMax", v)
    var stFrMin: Int get() = gi("stFrMin", 3); set(v) = si("stFrMin", v)
    var stFrMax: Int get() = gi("stFrMax", 7); set(v) = si("stFrMax", v)
    var stLike: Boolean get() = gb("stLike", true); set(v) = sb("stLike", v)
    var stProb: Int get() = gi("stProb", 50); set(v) = si("stProb", v)

    // ---------- post linkləri ----------
    var lnOn: Boolean get() = gb("lnOn", true); set(v) = sb("lnOn", v)
    var lnW: Int get() = gi("lnW", 2); set(v) = si("lnW", v)
    var lnLike: Boolean get() = gb("lnLike", true); set(v) = sb("lnLike", v)
    var lnComment: Boolean get() = gb("lnComment", false); set(v) = sb("lnComment", v)
    var lnLikers: Boolean get() = gb("lnLikers", false); set(v) = sb("lnLikers", v)
    var lnCommenters: Boolean get() = gb("lnCommenters", false); set(v) = sb("lnCommenters", v)
    var lnCmLike: Boolean get() = gb("lnCmLike", false); set(v) = sb("lnCmLike", v)
    var lnCmLikes: Int get() = gi("lnCmLikes", 3); set(v) = si("lnCmLikes", v)
    var lnPerPost: Int get() = gi("lnPerPost", 10); set(v) = si("lnPerPost", v)
    var lnFollowOwner: Boolean get() = gb("lnFollowOwner", false); set(v) = sb("lnFollowOwner", v)
    var lnRepeat: Boolean get() = gb("lnRepeat", true); set(v) = sb("lnRepeat", v)

    // ---------- hashtag (link postları ilə eyni əməliyyatlar) ----------
    var htOn: Boolean get() = gb("htOn", false); set(v) = sb("htOn", v)
    var htW: Int get() = gi("htW", 2); set(v) = si("htW", v)
    var htTag: String get() = gs("htTag", ""); set(v) = ss("htTag", v)
    fun htName(): String = htTag.trim().removePrefix("#").replace(" ", "").lowercase()
    fun htSeen(k: String): Boolean = getList("htSeen").contains(k)
    fun htMark(k: String) { val d = getList("htSeen"); if (!d.contains(k)) d.add(k); putList("htSeen", d.takeLast(1500)) }
    fun htReset() = putList("htSeen", emptyList())

    // ---------- mənbələr: mənim stori baxanlarım, mesaj göndərdiklərim ----------
    var hvOn: Boolean get() = gb("hvOn", false); set(v) = sb("hvOn", v)
    var hvW: Int get() = gi("hvW", 1); set(v) = si("hvW", v)
    var hvViewers: Boolean get() = gb("hvViewers", true); set(v) = sb("hvViewers", v)
    var hvDm: Boolean get() = gb("hvDm", true); set(v) = sb("hvDm", v)
    var hvMax: Int get() = gi("hvMax", 40); set(v) = si("hvMax", v)
    var hvEveryMin: Int get() = gi("hvEveryMin", 90); set(v) = si("hvEveryMin", v)
    var hvLast: Long get() = gl("hvLast", 0L); set(v) = sl("hvLast", v)
    var hvDmManual: String get() = gs("hvDmManual", ""); set(v) = ss("hvDmManual", v)
    var hvFollow: Boolean get() = gb("hvFollow", false); set(v) = sb("hvFollow", v)

    // ---------- adamlar (postu bəyənən/şərh yazanlar) ----------
    var ppOn: Boolean get() = gb("ppOn", true); set(v) = sb("ppOn", v)
    var ppW: Int get() = gi("ppW", 2); set(v) = si("ppW", v)
    var ppStory: Boolean get() = gb("ppStory", true); set(v) = sb("ppStory", v)
    var ppStoryLike: Boolean get() = gb("ppStoryLike", true); set(v) = sb("ppStoryLike", v)
    var ppStoryCmt: Boolean get() = gb("ppStoryCmt", false); set(v) = sb("ppStoryCmt", v)
    var ppPost: Boolean get() = gb("ppPost", true); set(v) = sb("ppPost", v)
    var ppPostCmt: Boolean get() = gb("ppPostCmt", false); set(v) = sb("ppPostCmt", v)
    var ppFollow: Boolean get() = gb("ppFollow", false); set(v) = sb("ppFollow", v)

    // ---------- follow ----------
    var flOn: Boolean get() = gb("flOn", false); set(v) = sb("flOn", v)
    var flW: Int get() = gi("flW", 1); set(v) = si("flW", v)
    var flMin: Int get() = gi("flMin", 1); set(v) = si("flMin", v)
    var flMax: Int get() = gi("flMax", 3); set(v) = si("flMax", v)
    /** Etkileşim follow filtrləri: cins (all/male/female), açıq profil, qapalı profil. */
    var flGender: String get() = gs("flGender", "all"); set(v) = ss("flGender", v)
    var fvSaved: Boolean get() = gb("fvSaved", false); set(v) = sb("fvSaved", v)
    var fvG: String get() = gs("fvG", "all"); set(v) = ss("fvG", v)
    var fvO: Boolean get() = gb("fvO", true); set(v) = sb("fvO", v)
    var fvP: Boolean get() = gb("fvP", true); set(v) = sb("fvP", v)
    var flOpen: Boolean get() = gb("flOpen", true); set(v) = sb("flOpen", v)
    var flPrivate: Boolean get() = gb("flPrivate", true); set(v) = sb("flPrivate", v)

    // ---------- limitlər (spamdan qorunma) ----------
    var capLikeH: Int get() = gi("capLikeH", 30); set(v) = si("capLikeH", v)
    var capCmH: Int get() = gi("capCmH", 4); set(v) = si("capCmH", v)
    var capFolH: Int get() = gi("capFolH", 8); set(v) = si("capFolH", v)
    var capStH: Int get() = gi("capStH", 60); set(v) = si("capStH", v)
    var capLikeD: Int get() = gi("capLikeD", 150); set(v) = si("capLikeD", v)
    var capCmD: Int get() = gi("capCmD", 15); set(v) = si("capCmD", v)
    var capFolD: Int get() = gi("capFolD", 40); set(v) = si("capFolD", v)

    // ---------- davamlı seans vəziyyəti ----------
    var endAt: Long get() = gl("endAt", 0L); set(v) = sl("endAt", v)
    var startedAt: Long get() = gl("startedAt", 0L); set(v) = sl("startedAt", v)
    /** Yarımçıq (dayandırılmış, vaxtı qalan) seans varmı. */
    var resumable: Boolean get() = gb("resumable", false); set(v) = sb("resumable", v)
    var linkIdx: Int get() = gi("linkIdx", 0); set(v) = si("linkIdx", v)

    var sActs: Int get() = gi("sActs", 0); set(v) = si("sActs", v)
    var sLikes: Int get() = gi("sLikes", 0); set(v) = si("sLikes", v)
    var sCm: Int get() = gi("sCm", 0); set(v) = si("sCm", v)
    var sFol: Int get() = gi("sFol", 0); set(v) = si("sFol", v)
    var sSt: Int get() = gi("sSt", 0); set(v) = si("sSt", v)
    var sLinks: Int get() = gi("sLinks", 0); set(v) = si("sLinks", v)
    var sPeople: Int get() = gi("sPeople", 0); set(v) = si("sPeople", v)
    var sFails: Int get() = gi("sFails", 0); set(v) = si("sFails", v)

    fun resetStats() {
        sActs = 0; sLikes = 0; sCm = 0; sFol = 0; sSt = 0; sLinks = 0; sPeople = 0; sFails = 0; linkIdx = 0
    }

    // ---------- adı olan siyahılar (itkisiz saxlanır) ----------
    private fun getList(k: String): MutableList<String> =
        gs(k, "").split('\n').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
    private fun putList(k: String, l: List<String>) = ss(k, l.joinToString("\n"))

    /** Adamlar növbəsi (hələ işlənməmiş). */
    fun poolAdd(names: Collection<String>) {
        val done = getList("ppDone").toHashSet()
        val cur = getList("pool")
        val have = cur.toHashSet()
        for (n in names) if (n !in done && n !in have) { cur.add(n); have.add(n) }
        putList("pool", cur.takeLast(2000))
    }
    fun poolNext(): String? {
        val cur = getList("pool")
        if (cur.isEmpty()) return null
        val n = cur.removeAt(0)
        putList("pool", cur)
        val d = getList("ppDone"); d.add(n); putList("ppDone", d.takeLast(5000))
        return n
    }
    fun poolSize() = getList("pool").size

    /** Follow namizədləri (hələ follow edilməmiş). */
    fun folAdd(names: Collection<String>) {
        val done = getList("folDone").toHashSet()
        val cur = getList("folQ")
        val have = cur.toHashSet()
        for (n in names) if (n !in done && n !in have) { cur.add(n); have.add(n) }
        putList("folQ", cur.takeLast(2000))
    }
    fun folTake(k: Int): List<String> {
        val cur = getList("folQ")
        val out = ArrayList<String>()
        while (out.size < k && cur.isNotEmpty()) out.add(cur.removeAt(0))
        putList("folQ", cur)
        val d = getList("folDone"); d.addAll(out); putList("folDone", d.takeLast(5000))
        return out
    }
    fun folSize() = getList("folQ").size

    /** İşlənmiş post linkləri. */
    fun linkDone(u: String): Boolean = getList("linkDone").contains(u)
    fun linkMark(u: String) { val d = getList("linkDone"); if (!d.contains(u)) d.add(u); putList("linkDone", d.takeLast(1000)) }
    fun linkReset() = putList("linkDone", emptyList())
    fun doneSize() = getList("ppDone").size

    fun parseLinks(): List<String> =
        links.split('\n', ' ', ',', ';', '\t').map { it.trim() }
            .filter { it.startsWith("http") && it.contains("instagram.com") }.distinct()
    fun linksLeft(): Int = parseLinks().count { !linkDone(it) }

    fun clearPools() { putList("pool", emptyList()); putList("folQ", emptyList()); htReset() }

    // ---------- limit sayğacları (vaxt damğaları) ----------
    private fun tsGet(k: String): MutableList<Long> =
        gs(k, "").split(',').mapNotNull { it.toLongOrNull() }.toMutableList()

    fun tsAdd(k: String, n: Int = 1) {
        if (n <= 0) return
        val now = System.currentTimeMillis()
        val l = tsGet(k).filter { now - it < 26L * 3600_000L }.toMutableList()
        repeat(n) { l.add(now) }
        ss(k, l.joinToString(","))
    }

    fun tsCount(k: String, windowMs: Long): Int {
        val now = System.currentTimeMillis()
        return tsGet(k).count { now - it < windowMs }
    }

    /** Ən köhnə damğa nə vaxt pəncərədən çıxır (ms), boşdursa 0. */
    fun tsFreeIn(k: String, windowMs: Long): Long {
        val now = System.currentTimeMillis()
        val l = tsGet(k).filter { now - it < windowMs }
        return if (l.isEmpty()) 0L else ((l.minOrNull() ?: now) + windowMs - now).coerceAtLeast(0L)
    }
}
