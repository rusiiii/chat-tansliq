package az.audit.manager

import android.content.Context
import android.content.SharedPreferences
import java.util.Calendar

/**
 * Funksiya limitləri: hər funksiya üçün saatlıq və günlük (son 60 dəqiqə / son 24 saat) say.
 * 0 = limitsiz. Sayğaclar yalnız uğurlu əməliyyat anında artır və yaddaşda saxlanılır.
 * Əlavə: ümumi gündəlik limit, yeni hesab rejimi (limitlər hər gün artır), iş saatı rejimi.
 * Limit dolanda (və ya iş saatı bitəndə) yalnız həmin funksiya dayanır, Bildiriş qutusuna yazılır.
 */
object Limits {
    class Def(val key: String, val title: String, val note: String)

    val defs = listOf(
        Def("follow", "Follow", "Bütün follow əməliyyatları (Follow tabı, Story/Like/Hashtag daxilində təsadüfi follow, Etkileşim)"),
        Def("plike", "Post / video / reels bəyənmə", "Ana lent, profil postu, hashtag postu və Etkileşim daxil olmaqla bütün post bəyənmələri"),
        Def("swatch", "Stori izləmə", "Baxılan hər stori kadrı"),
        Def("slike", "Stori bəyənmə", "Stori ürəyi"),
        Def("cmlike", "Şərh bəyənmə", "Postların altındakı şərhlərin bəyənilməsi"),
        Def("comment", "Şərh yazma", "Postlara və storilərə yazılan şərhlər"),
        Def("unfollow", "Unfollow", "Takibdən çıxarma"),
        Def("dm", "Mesaj göndərmə", "Mesaj tabından göndərilən mesajlar")
    )

    /** Yeni hesab rejimində limit boş buraxılıbsa istifadə olunan təhlükəsiz ən yuxarı say. */
    private val safeH = mapOf("follow" to 10, "plike" to 30, "swatch" to 100, "slike" to 40, "cmlike" to 30, "comment" to 5, "unfollow" to 10, "dm" to 5)
    private val safeD = mapOf("follow" to 100, "plike" to 300, "swatch" to 800, "slike" to 300, "cmlike" to 200, "comment" to 30, "unfollow" to 100, "dm" to 30)
    private const val SAFE_TOTAL = 600

    private const val H = 3_600_000L
    private const val D = 86_400_000L
    private var prefs: SharedPreferences? = null
    private var appCtx: Context? = null
    private val stamps = HashMap<String, ArrayList<Long>>()
    private val reported = HashMap<String, Long>()
    @Volatile var version = 0

    @Synchronized fun init(c: Context) {
        if (prefs != null) return
        appCtx = c.applicationContext
        prefs = c.applicationContext.getSharedPreferences("limits", Context.MODE_PRIVATE)
        for (d in defs) {
            val l = ArrayList<Long>()
            for (p in (prefs?.getString("t_${d.key}", "") ?: "").split(',')) p.toLongOrNull()?.let { l.add(it) }
            stamps[d.key] = l
        }
    }

    fun title(k: String) = defs.firstOrNull { it.key == k }?.title ?: k

    // ---------- ayarlar ----------
    @Synchronized fun capH(k: String): Int = prefs?.getInt("h_$k", 0) ?: 0
    @Synchronized fun capD(k: String): Int = prefs?.getInt("d_$k", 0) ?: 0
    @Synchronized fun setCapH(k: String, v: Int) { prefs?.edit()?.putInt("h_$k", v.coerceAtLeast(0))?.apply(); version++ }
    @Synchronized fun setCapD(k: String, v: Int) { prefs?.edit()?.putInt("d_$k", v.coerceAtLeast(0))?.apply(); version++ }

    var totalCap: Int
        get() = prefs?.getInt("total_d", 0) ?: 0
        set(v) { prefs?.edit()?.putInt("total_d", v.coerceAtLeast(0))?.apply(); version++ }

    var newOn: Boolean
        get() = prefs?.getBoolean("new_on", false) ?: false
        set(v) {
            val ed = prefs?.edit() ?: return
            ed.putBoolean("new_on", v)
            if (v && (prefs?.getLong("new_start", 0L) ?: 0L) == 0L) ed.putLong("new_start", System.currentTimeMillis())
            if (!v) ed.remove("new_start")
            ed.apply(); version++
        }

    /** Yeni hesab rejimi: 1-ci gün limitlərin 20%-i, hər gün +10%, 9-cu gündən tam. */
    fun newDay(): Int {
        val s = prefs?.getLong("new_start", 0L) ?: 0L
        return if (s == 0L) 0 else ((System.currentTimeMillis() - s) / D).toInt()
    }
    fun newFactor(): Double = if (!newOn) 1.0 else minOf(1.0, 0.2 + 0.1 * newDay())
    fun restartNew() { prefs?.edit()?.putLong("new_start", System.currentTimeMillis())?.apply(); version++ }

    var workOn: Boolean
        get() = prefs?.getBoolean("work_on", false) ?: false
        set(v) { prefs?.edit()?.putBoolean("work_on", v)?.apply(); version++ }
    var workFrom: Int
        get() = prefs?.getInt("work_from", 9) ?: 9
        set(v) { prefs?.edit()?.putInt("work_from", v.coerceIn(0, 23))?.apply(); version++ }
    var workTo: Int
        get() = prefs?.getInt("work_to", 23) ?: 23
        set(v) { prefs?.edit()?.putInt("work_to", v.coerceIn(0, 23))?.apply(); version++ }

    private fun scaled(base: Int): Int = if (base <= 0) 0 else maxOf(1, Math.round(base * newFactor()).toInt())
    /** Hazırda təsir edən saatlıq / günlük / ümumi limit (yeni hesab rejimi nəzərə alınır). */
    fun effH(k: String): Int { val c = capH(k); return scaled(if (c > 0) c else if (newOn) safeH[k] ?: 0 else 0) }
    fun effD(k: String): Int { val c = capD(k); return scaled(if (c > 0) c else if (newOn) safeD[k] ?: 0 else 0) }
    fun effTotal(): Int { val c = totalCap; return scaled(if (c > 0) c else if (newOn) SAFE_TOTAL else 0) }

    // ---------- iş saatı ----------
    fun inWork(): Boolean {
        if (!workOn) return true
        val f = workFrom; val t = workTo
        if (f == t) return true
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (f < t) h in f until t else (h >= f || h < t)
    }

    private fun workLeftMs(): Long {
        if (inWork()) return 0L
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, workFrom); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        var ms = c.timeInMillis - System.currentTimeMillis()
        if (ms <= 0) ms += D
        return ms
    }

    // ---------- sayğaclar ----------
    private fun trim(k: String, now: Long): ArrayList<Long> {
        val l = stamps.getOrPut(k) { ArrayList() }
        while (l.isNotEmpty() && now - l[0] > D) l.removeAt(0)
        while (l.size > 5000) l.removeAt(0)
        return l
    }

    /** Uğurlu əməliyyat: sayğacı artırır. */
    @Synchronized fun hit(k: String) {
        val now = System.currentTimeMillis()
        val l = trim(k, now)
        l.add(now)
        prefs?.edit()?.putString("t_$k", l.joinToString(","))?.apply()
        version++
    }

    @Synchronized fun countH(k: String): Int { val now = System.currentTimeMillis(); return trim(k, now).count { now - it <= H } }
    @Synchronized fun countD(k: String): Int = trim(k, System.currentTimeMillis()).size
    @Synchronized fun totalD(): Int { val now = System.currentTimeMillis(); return defs.sumOf { trim(it.key, now).size } }

    /** Limit dolubsa və ya iş saatı bitibsə true. */
    @Synchronized fun full(k: String): Boolean = leftMs(k) > 0

    /** Funksiyanın yenidən işləməsinə qalan müddət (0 = icazə var). */
    @Synchronized fun leftMs(k: String): Long {
        val now = System.currentTimeMillis()
        var left = workLeftMs()
        val l = trim(k, now)
        val ch = effH(k)
        if (ch > 0) {
            val inH = l.filter { now - it <= H }
            if (inH.size >= ch) left = maxOf(left, inH[inH.size - ch] + H - now)
        }
        val cd = effD(k)
        if (cd > 0 && l.size >= cd) left = maxOf(left, l[l.size - cd] + D - now)
        val tc = effTotal()
        if (tc > 0) {
            val all = ArrayList<Long>()
            for (d in defs) all.addAll(trim(d.key, now))
            all.sort()
            if (all.size >= tc) left = maxOf(left, all[all.size - tc] + D - now)
        }
        return left.coerceAtLeast(0L)
    }

    fun leftText(k: String): String {
        val m = (leftMs(k) + 59_999L) / 60_000L
        return if (m >= 60) "${m / 60} saat ${m % 60} dəq" else "$m dəq"
    }

    /** Dayanma səbəbi (qısa). */
    fun reason(k: String): String {
        if (!inWork()) return "iş saatından kənardır (${"%02d".format(workFrom)}:00–${"%02d".format(workTo)}:00)"
        val parts = ArrayList<String>()
        val now = System.currentTimeMillis()
        val ch = effH(k); val cd = effD(k); val tc = effTotal()
        if (ch > 0 && countH(k) >= ch) parts.add("saatda $ch")
        if (cd > 0 && countD(k) >= cd) parts.add("gündə $cd")
        if (tc > 0 && totalD() >= tc) parts.add("ümumi gündəlik $tc")
        return if (parts.isEmpty()) "limit doldu" else "limit doldu (" + parts.joinToString(", ") + ")"
    }

    /** Dayanma haqqında tam mesaj: "Follow dayandı: limit doldu (saatda 5), 12 dəq sonra davam edə bilər". */
    fun msg(k: String): String = "${title(k)} dayandı: ${reason(k)}, ${leftText(k)} sonra davam edə bilər"

    /** Funksiya keçiləndə Bildiriş qutusuna yazır və telefona bildiriş göndərir (10 dəqiqədə bir dəfə). */
    fun report(k: String) {
        val now = System.currentTimeMillis()
        val rk = if (!inWork()) "work" else k
        synchronized(this) {
            if (now - (reported[rk] ?: 0L) < 600_000L) return
            reported[rk] = now
        }
        val text = if (!inWork()) "İş saatı rejimi: proqram ${"%02d".format(workFrom)}:00–${"%02d".format(workTo)}:00 arasında işləyir, indi gözləmədədir (${leftText(k)} sonra davam edir)."
        else "${msg(k)}. Digər funksiyalar davam edir."
        Notice.add("limit", text)
        DiagLog.log(Notice.section(), "LİMİT: ${msg(k)}")
    }

    @Synchronized fun resetCounts() {
        for (d in defs) stamps[d.key]?.clear()
        prefs?.edit()?.apply { for (d in defs) remove("t_${d.key}") }?.apply()
        reported.clear()
        version++
    }

    /** Hesabat üçün: hər funksiyanın saat/gün sayı və limiti. */
    fun summary(): String {
        val sb = StringBuilder()
        for (d in defs) {
            val h = effH(d.key); val dd = effD(d.key)
            sb.append(d.title).append(": saat ").append(countH(d.key)).append('/').append(if (h > 0) h.toString() else "∞")
                .append(", gün ").append(countD(d.key)).append('/').append(if (dd > 0) dd.toString() else "∞")
                .append(if (full(d.key)) "  ● dayanıb (${leftText(d.key)})" else "").append('\n')
        }
        val tc = effTotal()
        sb.append("Ümumi gündəlik: ").append(totalD()).append('/').append(if (tc > 0) tc.toString() else "∞").append('\n')
        if (newOn) sb.append("Yeni hesab rejimi: ").append(newDay() + 1).append("-ci gün, limitlər ").append(Math.round(newFactor() * 100)).append("%-də\n")
        if (workOn) sb.append("İş saatı: ").append("%02d".format(workFrom)).append(":00–").append("%02d".format(workTo)).append(":00 (")
            .append(if (inWork()) "indi işləyir" else "indi gözləmədə").append(")\n")
        return sb.toString().trimEnd()
    }
}
