package az.audit.manager

/**
 * Story / Like / Hashtag işləri gedərkən təsadüfi vaxtlarda follow: saatda [min..max] dənə (özün təyin edirsən).
 * İş görülən adamlar növbəyə qoyulur ([offer]); vaxt gələndə növbədən biri follow edilir, sonra əsas iş davam edir.
 * Cins və açıq/qapalı filtri yalnız follow anında tətbiq olunur, sonra Follow tabının ayarları bərpa olunur.
 */
object FollowGate {
    private val pending = LinkedHashSet<String>()
    private val done = HashSet<String>()
    private val nextAt = HashMap<String, Long>()

    @Synchronized fun offer(name: String?) {
        val n = name?.trim()?.lowercase() ?: return
        if (n.isEmpty() || n in done || Rules.hasBlockedScript(n) || pending.size >= 500) return
        pending.add(n)
    }

    @Synchronized fun take(): String? {
        val n = pending.firstOrNull() ?: return null
        pending.remove(n); done.add(n)
        return n
    }

    @Synchronized fun size() = pending.size
    @Synchronized fun reset() { pending.clear(); nextAt.clear() }

    private fun interval(key: String): Long {
        val mn = StoryStore.fgMin(key).coerceAtLeast(1)
        val mx = maxOf(mn, StoryStore.fgMax(key))
        val t = (mn..mx).random()
        return (3600_000.0 / t * (0.6 + Math.random() * 0.8)).toLong()
    }

    /** Növbəti follow vaxtı gəlibmi (saatlıq üst hədd aşılmayıb). */
    @Synchronized fun due(key: String): Boolean {
        val now = System.currentTimeMillis()
        val mx = maxOf(StoryStore.fgMin(key), StoryStore.fgMax(key)).coerceAtLeast(1)
        if (EngageStore.tsCount("tsFolG_$key", 3600_000L) >= mx) return false
        val na = nextAt[key]
        if (na == null) { nextAt[key] = now + (interval(key) * Math.random()).toLong(); return false }
        return now >= na
    }

    @Synchronized fun followed(key: String) {
        EngageStore.tsAdd("tsFolG_$key")
        nextAt[key] = System.currentTimeMillis() + interval(key)
    }
}
