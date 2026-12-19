package az.audit.manager

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Profile(val name: String, var status: Int = 0, var note: String = "")

/** Bütün məlumatlar telefonda saxlanılır: profillər faylda, parametrlər SharedPreferences-də. */
object Store {
    const val PENDING = 0
    const val OK = 1
    const val FAIL = 2
    const val SKIP = 3

    val profiles = ArrayList<Profile>()

    @Volatile var state = "idle" // idle | running | paused
    @Volatile var mode = "follow" // follow | story
    @Volatile var statusText = "Hazırdır"
    @Volatile var nextAt = 0L
    @Volatile var current: String? = null
    @Volatile var version = 0

    private var prefs: SharedPreferences? = null
    private var file: File? = null
    private var ready = false

    fun init(c: Context) {
        if (ready) return
        val app = c.applicationContext
        prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
        file = File(app.filesDir, "profiles.tsv")
        load()
        ready = true
    }

    private fun load() {
        profiles.clear()
        val f = file ?: return
        if (!f.exists()) return
        f.forEachLine { line ->
            val p = line.split("\t", limit = 3)
            if (p.isNotEmpty() && p[0].isNotBlank()) {
                profiles.add(Profile(p[0], p.getOrNull(1)?.toIntOrNull() ?: 0, p.getOrNull(2) ?: ""))
            }
        }
    }

    fun save() {
        val f = file ?: return
        val tmp = File(f.parentFile, "profiles.tmp")
        tmp.bufferedWriter().use { w ->
            for (p in profiles) {
                val note = p.note.replace('\t', ' ').replace('\n', ' ')
                w.write("${p.name}\t${p.status}\t$note\n")
            }
        }
        tmp.renameTo(f)
    }

    fun addAll(names: List<String>): Pair<Int, Int> {
        val seen = HashSet<String>()
        for (p in profiles) seen.add(p.name)
        var added = 0
        for (n in names) {
            if (seen.add(n)) {
                profiles.add(Profile(n))
                added++
            }
        }
        if (added > 0) save()
        version++
        return Pair(added, names.size - added)
    }

    fun setStatus(p: Profile, s: Int, note: String) {
        p.status = s
        p.note = note
        if (s == OK) bumpDaily()
        last = p.name
        version++
        save()
    }

    fun clear() {
        profiles.clear()
        last = ""
        save()
        version++
    }

    fun retryFailed(): Int {
        var n = 0
        for (p in profiles) if (p.status == FAIL) { p.status = PENDING; p.note = ""; n++ }
        if (n > 0) save()
        version++
        return n
    }

    fun nextPending(): Int {
        for (i in maxOf(0, startFrom - 1) until profiles.size) {
            if (profiles[i].status == PENDING) return i
        }
        return -1
    }

    val total get() = profiles.size
    val left get() = profiles.count { it.status == PENDING }
    val processed get() = profiles.size - left
    val okCount get() = profiles.count { it.status == OK }
    val failCount get() = profiles.count { it.status == FAIL }

    // ---- parametrlər ----
    private fun gi(k: String, d: Int) = prefs?.getInt(k, d) ?: d
    private fun si(k: String, v: Int) { prefs?.edit()?.putInt(k, v)?.apply() }

    var limitCount: Int
        get() = gi("limitCount", 50)
        set(v) = si("limitCount", v)
    var startFrom: Int
        get() = gi("startFrom", 1)
        set(v) = si("startFrom", v)
    var startDelayMin: Int
        get() = gi("startDelayMin", 0)
        set(v) = si("startDelayMin", v)
    var endHour: Int
        get() = gi("endHour", -1)
        set(v) = si("endHour", v)
    var minDelay: Int
        get() = gi("minDelay", 30)
        set(v) = si("minDelay", v)
    var maxDelay: Int
        get() = gi("maxDelay", 90)
        set(v) = si("maxDelay", v)
    var breakEvery: Int
        get() = gi("breakEvery", 20)
        set(v) = si("breakEvery", v)
    var breakMin: Int
        get() = gi("breakMin", 5)
        set(v) = si("breakMin", v)
    var dailyLimit: Int
        get() = gi("dailyLimit", 100)
        set(v) = si("dailyLimit", v)
    var auto: Boolean
        get() = prefs?.getBoolean("auto", true) ?: true
        set(v) { prefs?.edit()?.putBoolean("auto", v)?.apply() }
    var nameMode: String
        get() = prefs?.getString("nameMode", "all") ?: "all"
        set(v) { prefs?.edit()?.putString("nameMode", v)?.apply() }
    var gender: String
        get() = prefs?.getString("gender", "all") ?: "all"
        set(v) { prefs?.edit()?.putString("gender", v)?.apply() }
    var allowOpen: Boolean
        get() = prefs?.getBoolean("allowOpen", true) ?: true
        set(v) { prefs?.edit()?.putBoolean("allowOpen", v)?.apply() }
    var allowPrivate: Boolean
        get() = prefs?.getBoolean("allowPrivate", true) ?: true
        set(v) { prefs?.edit()?.putBoolean("allowPrivate", v)?.apply() }
    var postSource: String
        get() = prefs?.getString("postSource", "likers") ?: "likers"
        set(v) { prefs?.edit()?.putString("postSource", v)?.apply() }
    var lastLink: String
        get() = prefs?.getString("lastLink", "") ?: ""
        set(v) { prefs?.edit()?.putString("lastLink", v)?.apply() }
    var useSearch: Boolean
        get() = prefs?.getBoolean("useSearch", true) ?: true
        set(v) { prefs?.edit()?.putBoolean("useSearch", v)?.apply() }
    var last: String
        get() = prefs?.getString("last", "") ?: ""
        set(v) { prefs?.edit()?.putString("last", v)?.apply() }

    private fun today(): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())

    fun dailyCount(): Int =
        if (prefs?.getString("day", "") == today()) gi("dayCount", 0) else 0

    private fun bumpDaily() {
        val c = dailyCount() + 1
        prefs?.edit()?.putString("day", today())?.putInt("dayCount", c)?.apply()
    }
}
