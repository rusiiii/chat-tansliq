package az.audit.manager

import android.content.Context
import android.content.SharedPreferences

/**
 * Qapalı profillərə göndərilmiş izləmə sorğularının yaddaşı (yalnız telefonda).
 * Vəziyyət: P = gözləyir, A = qəbul edildi, W = geri çəkildi.
 */
object Requests {
    class Req(val name: String, var ts: Long, var state: Char)

    private var prefs: SharedPreferences? = null
    private val items = ArrayList<Req>()
    @Volatile var version = 0
    @Volatile var wdDone = 0
    @Volatile var wdAccepted = 0
    @Volatile var wdFail = 0

    @Synchronized fun init(ctx: Context) {
        if (prefs != null) return
        prefs = ctx.getSharedPreferences("requests", Context.MODE_PRIVATE)
        for (l in (prefs?.getString("list", "") ?: "").split('\n')) {
            val p = l.split('|')
            if (p.size == 3 && p[0].isNotEmpty()) items.add(Req(p[0], p[1].toLongOrNull() ?: 0L, p[2].firstOrNull() ?: 'P'))
        }
    }

    private fun save() {
        prefs?.edit()?.putString("list", items.joinToString("\n") { "${it.name}|${it.ts}|${it.state}" })?.apply()
        version++
    }

    @Synchronized fun add(name: String) {
        val e = items.firstOrNull { it.name == name }
        if (e != null) { e.ts = System.currentTimeMillis(); e.state = 'P' }
        else items.add(Req(name, System.currentTimeMillis(), 'P'))
        save()
    }

    @Synchronized fun setState(name: String, st: Char) {
        items.firstOrNull { it.name == name }?.let { it.state = st; save() }
    }

    @Synchronized fun snapshot(): List<Req> = items.map { Req(it.name, it.ts, it.state) }

    /** Gözləyənlər; [minAgeMs] > 0 olarsa yalnız həmin müddətdən köhnələr. */
    @Synchronized fun pending(minAgeMs: Long): List<String> {
        val now = System.currentTimeMillis()
        return items.filter { it.state == 'P' && now - it.ts >= minAgeMs }.sortedBy { it.ts }.map { it.name }
    }

    @Synchronized fun count(st: Char) = items.count { it.state == st }

    @Synchronized fun todayAdded(): Int {
        val d = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
        val t = d.format(java.util.Date())
        return items.count { d.format(java.util.Date(it.ts)) == t }
    }

    @Synchronized fun clear() { items.clear(); save() }

    var hours: Int
        get() = prefs?.getInt("hours", 24) ?: 24
        set(v) { prefs?.edit()?.putInt("hours", v)?.apply() }
    var dMin: Int
        get() = prefs?.getInt("dmin", 8) ?: 8
        set(v) { prefs?.edit()?.putInt("dmin", v)?.apply() }
    var dMax: Int
        get() = prefs?.getInt("dmax", 20) ?: 20
        set(v) { prefs?.edit()?.putInt("dmax", v)?.apply() }
}
