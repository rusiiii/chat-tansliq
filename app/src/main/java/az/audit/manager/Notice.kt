package az.audit.manager

import android.content.Context
import android.content.SharedPreferences

/**
 * Bildiriş qutusu: bütün bölmələrin problemləri, məhdudiyyətləri və funksiya kilidləri bir yerdə.
 * Yaddaşda saxlanılır (proqram bağlansa belə itmir). Ən çox 200 qeyd.
 */
object Notice {
    class Item(val ts: Long, val section: String, val level: String, val text: String, var read: Boolean)

    private var prefs: SharedPreferences? = null
    private var appCtx: Context? = null
    private val items = ArrayList<Item>()
    @Volatile var version = 0

    @Synchronized fun init(c: Context) {
        if (prefs != null) return
        appCtx = c.applicationContext
        prefs = c.applicationContext.getSharedPreferences("notices", Context.MODE_PRIVATE)
        val raw = prefs?.getString("items", "") ?: ""
        for (line in raw.split('\n')) {
            val p = line.split('\t', limit = 5)
            if (p.size < 5) continue
            val ts = p[0].toLongOrNull() ?: continue
            items.add(Item(ts, p[1], p[2], p[4], p[3] == "1"))
        }
    }

    private fun save() {
        val sb = StringBuilder()
        for (i in items) sb.append(i.ts).append('\t').append(i.section).append('\t').append(i.level).append('\t')
            .append(if (i.read) "1" else "0").append('\t').append(i.text.replace('\n', ' ').replace('\t', ' ')).append('\n')
        prefs?.edit()?.putString("items", sb.toString())?.apply()
    }

    /** Hazırda işləyən bölmənin adı (bildiriş qutusu üçün). */
    fun section(): String = when {
        StoryStore.smActive || Store.mode == "send" -> "Mesaj göndər"
        Store.mode == "tag" -> "Hashtag"
        Store.mode == "act" -> "Etkileşim"
        Store.mode == "story" -> if (StoryStore.likeMode && !StoryStore.eng) "Like" else "Story izlə"
        Store.mode == "unfollow" -> "Unfollow"
        Store.mode == "dm" -> "Mesaj sil"
        Store.mode == "withdraw" -> "Sorğu geri çək"
        Store.mode == "account" -> "Hesaba keçid"
        else -> "Follow"
    }

    /** level: "blok" (Instagram məhdudiyyəti), "limit" (öz limitimiz doldu), "xəta" (problem), "info". */
    @Synchronized fun add(level: String, text: String, sec: String = section()) {
        val now = System.currentTimeMillis()
        // eyni mətn 60 saniyə ərzində təkrar yazılmır
        if (items.any { it.section == sec && it.text == text && now - it.ts < 60_000L }) return
        items.add(0, Item(now, sec, level, text, false))
        while (items.size > 200) items.removeAt(items.size - 1)
        save()
        version++
        if (level == "blok") appCtx?.let { Notifier.alert(it, "$sec: $text", strong = true) }
        else if (level == "limit") appCtx?.let { Notifier.alert(it, "$sec: $text", strong = false) }
    }

    @Synchronized fun list(): List<Item> = ArrayList(items)
    @Synchronized fun unread(): Int = items.count { !it.read }
    @Synchronized fun markAllRead() { var ch = false; for (i in items) if (!i.read) { i.read = true; ch = true }; if (ch) { save(); version++ } }
    @Synchronized fun clear() { items.clear(); save(); version++ }
}

/**
 * Funksiya kilidləri: bir funksiyaya (follow, bəyənmə, şərh...) məhdudiyyət gəlsə yalnız o funksiya
 * müəyyən müddət dayandırılır; qalan funksiyalar işləməyə davam edir.
 */
object Feat {
    private var prefs: SharedPreferences? = null
    @Volatile var last = ""
    @Volatile private var lastAt = 0L

    fun init(c: Context) {
        if (prefs != null) return
        prefs = c.applicationContext.getSharedPreferences("feat_locks", Context.MODE_PRIVATE)
    }

    val all = listOf("follow", "like", "comment", "cmlike", "story", "dm")

    fun label(f: String) = when (f) {
        "follow" -> "Follow"; "like" -> "Bəyənmə"; "comment" -> "Şərh yazma"
        "cmlike" -> "Şərh bəyənmə"; "story" -> "Stori baxışı"; "dm" -> "Mesaj"; else -> "Naməlum"
    }

    private fun hours(f: String) = when (f) {
        "follow" -> 12; "dm" -> 12; "story" -> 3; "cmlike" -> 4; else -> 6
    }

    /** Son basılan düymənin növü (məhdudiyyət çıxanda hansı funksiyanın səbəb olduğunu bilmək üçün). */
    fun note(f: String) { last = f; lastAt = System.currentTimeMillis() }

    /** Son toxunuş təzədirsə (25 san) onun növü, əks halda boş. */
    fun recent(): String = if (System.currentTimeMillis() - lastAt < 25_000L) last else ""

    /** Toxunulan elementin təsvirinə görə funksiya növünü təxmin edir. */
    fun guess(desc: CharSequence?, text: CharSequence?) {
        val d = desc?.toString()?.trim()?.lowercase() ?: ""
        val t = text?.toString()?.trim()?.lowercase() ?: ""
        val f = when {
            d.contains("like comment") || d.contains("yorumu beğen") || d.contains("tap to like comment") -> "cmlike"
            d == "like" || d == "liked" || d == "unlike" || d == "beğen" || d == "beğenildi" || d.contains("double tap to like") -> "like"
            d == "follow" || t == "follow" || d.startsWith("follow ") || t == "takip et" -> "follow"
            d == "post" || t == "post" || d == "send" || d == "paylaş" || d == "comment" || d == "şərh" -> "comment"
            d.contains("message") || t == "message" -> "dm"
            else -> ""
        }
        if (f.isNotEmpty()) note(f)
    }

    fun lock(f: String, hoursOverride: Int = 0) {
        val h = if (hoursOverride > 0) hoursOverride else hours(f)
        prefs?.edit()?.putLong("until_$f", System.currentTimeMillis() + h * 3600_000L)?.apply()
    }

    fun locked(f: String): Boolean = leftMs(f) > 0
    fun leftMs(f: String): Long = ((prefs?.getLong("until_$f", 0L) ?: 0L) - System.currentTimeMillis()).coerceAtLeast(0L)
    fun unlock(f: String) { prefs?.edit()?.remove("until_$f")?.apply() }
    fun unlockAll() { for (f in all) unlock(f) }

    fun leftText(f: String): String {
        val m = leftMs(f) / 60000
        return if (m >= 60) "${m / 60} saat ${m % 60} dəq" else "$m dəq"
    }

    fun activeLocks(): List<String> = all.filter { locked(it) }
}
