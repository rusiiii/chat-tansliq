package az.audit.manager

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * "Siyahı" tabının mərkəzi ad bazası (maks. 5000 ad) və ayarları.
 * Hər adın mənbəyi, əlavə olunma vaxtı və hər əməliyyat üzrə statusu saxlanılır ki, eyni adam iki dəfə işlənməsin.
 * Fayl: filesDir/names.tsv, ayarlar: "list_settings".
 */
object ListStore {
    const val CAP = 5000

    // əməliyyat bitləri
    const val FOL = 1      // follow
    const val STW = 2      // stori izləmə
    const val STL = 4      // stori bəyənmə
    const val PLK = 8      // 1-ci postu bəyənmə
    const val MSG = 16     // mesaj
    const val CMT = 32     // şərh yazma
    const val DONE = 128   // adamla iş bir dəfə tam başa çatıb

    class E(val name: String, val src: String, val at: Long, var f: Int)

    private val map = LinkedHashMap<String, E>()
    private var file: File? = null
    private var prefs: SharedPreferences? = null
    private val io = Executors.newSingleThreadExecutor()
    private val nameRe = Regex("^[a-z0-9._]{1,30}$")
    private val dayFmt = SimpleDateFormat("dd.MM HH:mm", Locale.US)
    @Volatile var version = 0

    @Synchronized
    fun init(c: Context) {
        if (prefs != null) return
        val app = c.applicationContext
        prefs = app.getSharedPreferences("list_settings", Context.MODE_PRIVATE)
        file = File(app.filesDir, "names.tsv")
        try {
            file?.takeIf { it.exists() }?.forEachLine { ln ->
                val p = ln.split('\t')
                if (p.size >= 4) {
                    val nm = p[0]
                    if (nameRe.matches(nm) && !map.containsKey(nm)) map[nm] = E(nm, p[1], p[2].toLongOrNull() ?: 0L, p[3].toIntOrNull() ?: 0)
                }
            }
        } catch (e: Exception) { }
    }

    private fun save() {
        val snap: String
        synchronized(this) {
            val sb = StringBuilder()
            for (e in map.values) sb.append(e.name).append('\t').append(e.src.replace('\t', ' ').replace('\n', ' ')).append('\t').append(e.at).append('\t').append(e.f).append('\n')
            snap = sb.toString()
        }
        val f = file ?: return
        io.execute { try { f.writeText(snap) } catch (e: Exception) { } }
    }

    fun norm(s: String): String = s.trim().removePrefix("@").lowercase()

    // ---------- ad bazası ----------
    @Synchronized fun size(): Int = map.size
    @Synchronized fun room(): Int = (CAP - map.size).coerceAtLeast(0)

    /** Yeni adları əlavə edir (təkrarlar atılır, 5000 limitindən artıq götürülmür). Yeni əlavə olunanların sayını qaytarır. */
    fun add(names: Collection<String>, src: String): Int {
        var n = 0
        var full = false
        synchronized(this) {
            val now = System.currentTimeMillis()
            for (raw in names) {
                val nm = norm(raw)
                if (!nameRe.matches(nm) || map.containsKey(nm)) continue
                if (map.size >= CAP) { full = true; break }
                map[nm] = E(nm, src, now, 0); n++
            }
        }
        if (n > 0) { save(); version++ }
        if (full) Notice.add("info", "Siyahı doludur (maks. $CAP ad). Yeni adlar əlavə olunmadı; \"Adları təmizlə\" ilə yer açın.")
        return n
    }

    @Synchronized fun has(name: String) = map.containsKey(norm(name))
    @Synchronized fun flags(name: String): Int = map[norm(name)]?.f ?: 0

    fun mark(name: String, bits: Int) {
        synchronized(this) { map[norm(name)]?.let { it.f = it.f or bits } }
        save(); version++
    }

    fun remove(name: String): Boolean {
        val r = synchronized(this) { map.remove(norm(name)) != null }
        if (r) { save(); version++ }
        return r
    }

    @Synchronized fun all(): List<E> = map.values.toList()

    @Synchronized fun sources(): List<Pair<String, Int>> =
        map.values.groupBy { it.src }.map { it.key to it.value.size }.sortedByDescending { it.second }

    /** Hazırda yandırılmış əməliyyatlardan hələ görülməyəni olan adlar (ardıcıllıqla). */
    @Synchronized fun pending(mask: Int, max: Int = Int.MAX_VALUE): List<String> {
        if (mask == 0) return emptyList()
        val out = ArrayList<String>()
        for (e in map.values) {
            if ((mask and e.f.inv()) != 0) { out.add(e.name); if (out.size >= max) break }
        }
        return out
    }

    @Synchronized fun pendingCount(mask: Int): Int = if (mask == 0) 0 else map.values.count { (mask and it.f.inv()) != 0 }
    @Synchronized fun doneCount(): Int = map.values.count { (it.f and DONE) != 0 }
    @Synchronized fun count(bit: Int): Int = map.values.count { (it.f and bit) != 0 }

    // ---------- təmizləmə (3 variant) ----------
    fun clearAll(): Int {
        val n = synchronized(this) { val k = map.size; map.clear(); k }
        save(); version++; return n
    }

    /** Yalnız işlənmişlər (adamla iş başa çatanlar). */
    fun clearProcessed(): Int {
        val n = synchronized(this) {
            val del = map.values.filter { (it.f and DONE) != 0 }.map { it.name }
            for (d in del) map.remove(d)
            del.size
        }
        save(); version++; return n
    }

    fun clearSource(src: String): Int {
        val n = synchronized(this) {
            val del = map.values.filter { it.src == src }.map { it.name }
            for (d in del) map.remove(d)
            del.size
        }
        save(); version++; return n
    }

    fun flagText(f: Int): String {
        val sb = StringBuilder()
        if (f and FOL != 0) sb.append("F")
        if (f and STW != 0) sb.append("S")
        if (f and STL != 0) sb.append("L")
        if (f and PLK != 0) sb.append("P")
        if (f and MSG != 0) sb.append("M")
        if (f and CMT != 0) sb.append("C")
        return if (sb.isEmpty()) "-" else sb.toString()
    }

    fun dateText(t: Long): String = dayFmt.format(Date(t))

    fun csv(): String {
        val sb = StringBuilder("ad,mənbə,tarix,follow,stori izləndi,stori bəyənildi,post bəyənildi,mesaj,şərh,işlənib\n")
        for (e in all()) {
            fun y(b: Int) = if (e.f and b != 0) "bəli" else ""
            sb.append(e.name).append(',').append('"').append(e.src.replace("\"", "\"\"")).append('"').append(',')
                .append(dateText(e.at)).append(',').append(y(FOL)).append(',').append(y(STW)).append(',').append(y(STL)).append(',')
                .append(y(PLK)).append(',').append(y(MSG)).append(',').append(y(CMT)).append(',').append(y(DONE)).append('\n')
        }
        return sb.toString()
    }

    /** CSV və ya mətndən adlar (ayırıcı: sətir, vergül, boşluq, nöqtəli vergül). */
    fun parseNames(text: String): List<String> =
        text.split('\n', ',', ';', ' ', '\t', '\r').map { norm(it) }.filter { nameRe.matches(it) }.distinct()

    // ---------- ayarlar ----------
    private fun gb(k: String, d: Boolean) = prefs?.getBoolean(k, d) ?: d
    private fun sb(k: String, v: Boolean) { prefs?.edit()?.putBoolean(k, v)?.apply() }
    private fun gi(k: String, d: Int) = prefs?.getInt(k, d) ?: d
    private fun si(k: String, v: Int) { prefs?.edit()?.putInt(k, v)?.apply() }
    private fun gs(k: String, d: String) = prefs?.getString(k, d) ?: d
    private fun ss(k: String, v: String) { prefs?.edit()?.putString(k, v)?.apply() }
    private fun gl(k: String, d: Long) = prefs?.getLong(k, d) ?: d
    private fun sl(k: String, v: Long) { prefs?.edit()?.putLong(k, v)?.apply() }

    // hər əməliyyat ayrıca açar
    var aFollow: Boolean get() = gb("aFollow", false); set(v) = sb("aFollow", v)
    var aPost: Boolean get() = gb("aPost", false); set(v) = sb("aPost", v)
    var aStory: Boolean get() = gb("aStory", false); set(v) = sb("aStory", v)
    var aStoryLike: Boolean get() = gb("aStoryLike", false); set(v) = sb("aStoryLike", v)
    var aMsg: Boolean get() = gb("aMsg", false); set(v) = sb("aMsg", v)
    var aComment: Boolean get() = gb("aComment", false); set(v) = sb("aComment", v)

    // follow filtrləri
    var fGender: String get() = gs("fGender", "all"); set(v) = ss("fGender", v)
    var fOpen: Boolean get() = gb("fOpen", true); set(v) = sb("fOpen", v)
    var fPrivate: Boolean get() = gb("fPrivate", true); set(v) = sb("fPrivate", v)

    // vaxtlar
    var wMin: Int get() = gi("wMin", 3); set(v) = si("wMin", v)
    var wMax: Int get() = gi("wMax", 7); set(v) = si("wMax", v)
    var gapMin: Int get() = gi("gapMin", 20); set(v) = si("gapMin", v)
    var gapMax: Int get() = gi("gapMax", 50); set(v) = si("gapMax", v)

    // toplayıcılar
    var cTags: String get() = gs("cTags", ""); set(v) = ss("cTags", v)
    var cLinks: String get() = gs("cLinks", ""); set(v) = ss("cLinks", v)
    var cPosts: Int get() = gi("cPosts", 5); set(v) = si("cPosts", v)
    var cPerPost: Int get() = gi("cPerPost", 40); set(v) = si("cPerPost", v)
    var cLikers: Boolean get() = gb("cLikers", true); set(v) = sb("cLikers", v)
    var cCommenters: Boolean get() = gb("cCommenters", true); set(v) = sb("cCommenters", v)
    var cOnlyStory: Boolean get() = gb("cOnlyStory", false); set(v) = sb("cOnlyStory", v)

    // avtomatik yeniləmə
    var rOn: Boolean get() = gb("rOn", false); set(v) = sb("rOn", v)
    var rBelow: Int get() = gi("rBelow", 50); set(v) = si("rBelow", v)
    var rMaxDay: Int get() = gi("rMaxDay", 3); set(v) = si("rMaxDay", v)

    // digər bölmələrdən siyahıya at (susmaya görə söndürülüb)
    var feedTag: Boolean get() = gb("feedTag", false); set(v) = sb("feedTag", v)
    var feedLike: Boolean get() = gb("feedLike", false); set(v) = sb("feedLike", v)
    var feedStory: Boolean get() = gb("feedStory", false); set(v) = sb("feedStory", v)
    var feedAct: Boolean get() = gb("feedAct", false); set(v) = sb("feedAct", v)
    var feedViewers: Boolean get() = gb("feedViewers", false); set(v) = sb("feedViewers", v)

    // statistika
    var sPeople: Int get() = gi("sPeople", 0); set(v) = si("sPeople", v)
    var sFol: Int get() = gi("sFol", 0); set(v) = si("sFol", v)
    var sSt: Int get() = gi("sSt", 0); set(v) = si("sSt", v)
    var sPost: Int get() = gi("sPost", 0); set(v) = si("sPost", v)
    var sMsg: Int get() = gi("sMsg", 0); set(v) = si("sMsg", v)
    var sCm: Int get() = gi("sCm", 0); set(v) = si("sCm", v)
    var sCollected: Int get() = gi("sCollected", 0); set(v) = si("sCollected", v)
    fun resetStats() { sPeople = 0; sFol = 0; sSt = 0; sPost = 0; sMsg = 0; sCm = 0; sCollected = 0 }

    // gündəlik yeniləmə sayğacı
    var refillDay: Long get() = gl("refillDay", 0L); set(v) = sl("refillDay", v)
    var refillCnt: Int get() = gi("refillCnt", 0); set(v) = si("refillCnt", v)
    fun refillsToday(): Int {
        val d = System.currentTimeMillis() / 86400000L
        if (refillDay != d) { refillDay = d; refillCnt = 0 }
        return refillCnt
    }
    fun refillHit() { refillsToday(); refillCnt = refillCnt + 1 }

    // artıq açılmış hashtag post açarları (təkrar eyni postlar açılmasın)
    fun seenKeys(tag: String): MutableSet<String> =
        gs("seen_" + tag.lowercase(), "").split('\u0001').filter { it.isNotEmpty() }.toMutableSet()
    fun addSeen(tag: String, key: String) {
        val l = gs("seen_" + tag.lowercase(), "").split('\u0001').filter { it.isNotEmpty() }.toMutableList()
        if (key in l) return
        l.add(key)
        while (l.size > 300) l.removeAt(0)
        ss("seen_" + tag.lowercase(), l.joinToString("\u0001"))
    }
    private val doneLinks: MutableSet<String> get() = gs("doneLinks", "").split('\n').filter { it.isNotEmpty() }.toMutableSet()
    fun linkDone(u: String) = doneLinks.contains(u)
    fun linkMark(u: String) { val s = doneLinks; s.add(u); ss("doneLinks", s.joinToString("\n")) }
    fun linksReset() { ss("doneLinks", "") }

    fun tags(): List<String> = cTags.split(',', '\n', ';').map { it.trim().removePrefix("#").trim() }.filter { it.isNotEmpty() }.distinct()
    fun links(): List<String> = cLinks.split('\n', ' ', ',', ';', '\t').map { it.trim() }.filter { it.startsWith("http") }.distinct()

    /** Yandırılmış əməliyyatların bit maskası. */
    fun mask(): Int {
        var m = 0
        if (aFollow) m = m or FOL
        if (aStory) m = m or STW
        if (aStoryLike) m = m or STL
        if (aPost) m = m or PLK
        if (aMsg) m = m or MSG
        if (aComment) m = m or CMT
        return m
    }

    fun hasCollectors() = tags().isNotEmpty() || links().isNotEmpty()
}
