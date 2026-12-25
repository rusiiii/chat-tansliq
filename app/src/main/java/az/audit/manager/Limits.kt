package az.audit.manager

import android.content.Context
import android.content.SharedPreferences

/**
 * Funksiya limitləri: hər funksiya üçün saatlıq və günlük (son 60 dəqiqə / son 24 saat) say.
 * 0 = limitsiz. Sayğaclar yalnız uğurlu əməliyyat anında artır və yaddaşda saxlanılır.
 * Limit dolanda yalnız həmin funksiya dayanır (digərləri davam edir), Bildiriş qutusuna yazılır.
 */
object Limits {
    class Def(val key: String, val title: String, val note: String)

    val defs = listOf(
        Def("follow", "Follow", "Bütün follow əməliyyatları (Follow tabı, Story/Like/Hashtag daxilində təsadüfi follow, Etkileşim)"),
        Def("plike", "Post / video / reels bəyənmə", "Ana lent, profil postu, hashtag postu və Etkileşim daxil olmaqla bütün post bəyənmələri"),
        Def("swatch", "Stori izləmə", "Baxılan hər stori kadrı"),
        Def("slike", "Stori bəyənmə", "Stori ürəyi"),
        Def("cmlike", "Şərh bəyənmə", "Postların altındakı şərhlərin bəyənilməsi"),
        Def("unfollow", "Unfollow", "Takibdən çıxarma"),
        Def("dm", "Mesaj göndərmə", "Mesaj tabından göndərilən mesajlar")
    )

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

    @Synchronized fun capH(k: String): Int = prefs?.getInt("h_$k", 0) ?: 0
    @Synchronized fun capD(k: String): Int = prefs?.getInt("d_$k", 0) ?: 0
    @Synchronized fun setCapH(k: String, v: Int) { prefs?.edit()?.putInt("h_$k", v.coerceAtLeast(0))?.apply(); version++ }
    @Synchronized fun setCapD(k: String, v: Int) { prefs?.edit()?.putInt("d_$k", v.coerceAtLeast(0))?.apply(); version++ }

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

    /** Limit dolubsa true (saatlıq və ya günlük). */
    @Synchronized fun full(k: String): Boolean = leftMs(k) > 0

    /** Limit dolubsa, yenidən icazə verilənə qədər qalan müddət. */
    @Synchronized fun leftMs(k: String): Long {
        val now = System.currentTimeMillis()
        val l = trim(k, now)
        var left = 0L
        val ch = capH(k)
        if (ch > 0) {
            val inH = l.filter { now - it <= H }
            if (inH.size >= ch) left = maxOf(left, inH[inH.size - ch] + H - now)
        }
        val cd = capD(k)
        if (cd > 0 && l.size >= cd) left = maxOf(left, l[l.size - cd] + D - now)
        return left.coerceAtLeast(0L)
    }

    fun leftText(k: String): String {
        val m = (leftMs(k) + 59_999L) / 60_000L
        return if (m >= 60) "${m / 60} saat ${m % 60} dəq" else "$m dəq"
    }

    /** Limit dolduğu üçün funksiya keçiləndə Bildiriş qutusuna yazır (10 dəqiqədə bir dəfə). */
    fun report(k: String) {
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (now - (reported[k] ?: 0L) < 600_000L) return
            reported[k] = now
        }
        val ch = capH(k); val cd = capD(k)
        val cap = buildString {
            if (ch > 0) append("saatda $ch (indi ${countH(k)})")
            if (ch > 0 && cd > 0) append(", ")
            if (cd > 0) append("gündə $cd (indi ${countD(k)})")
        }
        Notice.add("info", "${title(k)} limiti doldu: $cap. Bu funksiya təxminən ${leftText(k)} dayanır, digər funksiyalar davam edir.")
        DiagLog.log(Notice.section(), "LİMİT: ${title(k)} doldu ($cap), ${leftText(k)} gözlənilir")
    }

    @Synchronized fun resetCounts() {
        for (d in defs) stamps[d.key]?.clear()
        prefs?.edit()?.apply { for (d in defs) remove("t_${d.key}") }?.apply()
        reported.clear()
        version++
    }
}
