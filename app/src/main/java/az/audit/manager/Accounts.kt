package az.audit.manager

import android.content.Context
import android.content.SharedPreferences

/** Instagram-da əlavə olunmuş hesabların adları (parol YOXDUR). Yalnız telefonda saxlanır. */
object Accounts {
    private var prefs: SharedPreferences? = null
    @Volatile var version = 0

    @Synchronized fun init(ctx: Context) {
        if (prefs == null) prefs = ctx.getSharedPreferences("accounts", Context.MODE_PRIVATE)
    }

    fun norm(s: String) = s.trim().removePrefix("@").trim().lowercase()

    fun list(): List<String> = (prefs?.getString("list", "") ?: "").split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun saveList(l: List<String>) { prefs?.edit()?.putString("list", l.joinToString(","))?.apply(); version++ }

    fun add(name: String): Boolean {
        val n = norm(name)
        if (!Regex("[a-z0-9._]{1,30}").matches(n)) return false
        val l = list()
        if (n !in l) saveList(l + n)
        return true
    }

    fun remove(name: String) {
        saveList(list().filter { it != name })
        if (selected == name) selected = ""
    }

    var selected: String
        get() = prefs?.getString("selected", "") ?: ""
        set(v) { prefs?.edit()?.putString("selected", v)?.apply(); version++ }
}
