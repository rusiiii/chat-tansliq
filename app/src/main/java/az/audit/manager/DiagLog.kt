package az.audit.manager

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Hər bölmə ("follow" / "story") üçün hadisə jurnalı və son ekran quruluşu.
 * Diaqnostika düyməsi bunu fayla yazır, proqramda problem olub-olmadığı buradan bilinir.
 */
object DiagLog {
    private val logs = HashMap<String, ArrayDeque<String>>()
    private val dumps = HashMap<String, String>()
    private val named = HashMap<String, LinkedHashMap<String, String>>()
    private val shortFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val longFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    @Synchronized
    fun log(section: String, msg: String) {
        val q = logs.getOrPut(section) { ArrayDeque() }
        q.addLast("${shortFmt.format(Date())} $msg")
        while (q.size > 150) q.removeFirst()
    }

    @Synchronized
    fun setDump(section: String, text: String) {
        dumps[section] = "(${shortFmt.format(Date())})\n$text"
    }

    /** Adlandırılmış ekran: üzərinə yazılmır (məs. "comment-open", "like-fail"), hər ad üçün sonuncu saxlanır. */
    @Synchronized
    fun setNamed(section: String, name: String, text: String) {
        named.getOrPut(section) { LinkedHashMap() }[name] = "(${shortFmt.format(Date())})\n$text"
    }

    @Synchronized
    fun report(section: String, status: String, summary: String): String {
        val sb = StringBuilder()
        sb.append("=== DİAQNOSTİKA: ").append(section.uppercase(Locale.ROOT)).append(" ===\n")
        sb.append("Vaxt: ").append(longFmt.format(Date())).append('\n')
        sb.append("Android: ").append(android.os.Build.VERSION.RELEASE)
            .append(", model: ").append(android.os.Build.MODEL).append('\n')
        sb.append("Status: ").append(status).append('\n')
        sb.append("Say: ").append(summary).append("\n\n")
        sb.append("--- Hadisə jurnalı (son hadisələr) ---\n")
        val q = logs[section]
        if (q == null || q.isEmpty()) sb.append("(boşdur)\n") else for (l in q) sb.append(l).append('\n')
        sb.append("\n--- Son oxunan ekran ---\n")
        sb.append(dumps[section] ?: "(hələ ekran oxunmayıb)").append('\n')
        val nm = named[section]
        if (nm != null) {
            for ((name, text) in nm) {
                sb.append("\n--- Ekran: ").append(name).append(" ---\n").append(text).append('\n')
            }
        }
        return sb.toString()
    }
}
