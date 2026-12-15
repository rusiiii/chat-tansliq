package az.audit.manager

import android.accessibilityservice.AccessibilityService
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Calendar
import java.util.Locale

/**
 * Adi Instagram tətbiqini idarə edir: profili açır, Follow düyməsini tapır və toxunur.
 * Hesab məlumatları oxunmur. Instagram məhdudiyyət göstərərsə, proses avtomatik dayanır.
 */
class FollowService : AccessibilityService() {

    companion object {
        @Volatile var instance: FollowService? = null

        val FOLLOW = setOf(
            "follow", "follow back", "izlə", "izle", "geri izlə",
            "подписаться", "takip et", "seguir", "suivre", "folgen"
        )
        val FOLLOWING = setOf(
            "following", "requested", "izlənilir", "sorğu göndərildi",
            "takip ediliyor", "istek gönderildi", "siguiendo", "gefolgt"
        )
        val BLOCK = listOf(
            "try again later", "action blocked", "we limit how often",
            "temporarily blocked", "sonra yenidən cəhd", "əməliyyat bloklandı",
            "müvəqqəti bloklan"
        )
    }

    private val h = Handler(Looper.getMainLooper())
    private var sessionDone = 0
    private var batch = 0
    private var failStreak = 0
    private var queue: HashSet<String>? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        Store.init(this)
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        stopAll()
        instance = null
        return super.onUnbind(intent)
    }

    // ---------- idarəetmə ----------
    fun start() {
        if (Store.state == "running") return
        sessionDone = 0; batch = 0; failStreak = 0
        queue = null
        Store.state = "running"
        val d = Store.startDelayMin
        if (d > 0) {
            Store.statusText = "Başlama gözlənilir"
            schedule(d * 60_000L) { next() }
        } else {
            next()
        }
    }

    fun pause() {
        if (Store.state != "running") return
        h.removeCallbacksAndMessages(null)
        Store.state = "paused"
        Store.statusText = "Fasilədə"
        Store.nextAt = 0
        Store.version++
    }

    fun resume() {
        if (Store.state != "paused") return
        Store.state = "running"
        failStreak = 0
        next()
    }

    fun stopAll() {
        h.removeCallbacksAndMessages(null)
        Store.state = "idle"
        Store.statusText = "Dayandırıldı"
        queue = null
        Store.nextAt = 0
        Store.current = null
        Store.version++
    }

    private fun finish(msg: String) {
        h.removeCallbacksAndMessages(null)
        Store.state = "idle"
        Store.statusText = msg
        queue = null
        Store.nextAt = 0
        Store.current = null
        Store.version++
    }

    // ---------- post linki rejimi: bəyənənləri topla və follow et ----------
    private val postRe = Regex("instagram\\.com/(?:[A-Za-z0-9_.]+/)?(p|reel|reels|tv)/([A-Za-z0-9_-]+)")
    private val likesTitle = setOf("likes", "bəyənmələr", "bəyənənlər", "нравится", "beğenenler", "beğeniler")
    private val likePhrases = listOf("liked by", " likes", "bəyən", " others", "digər", " beğen")
    private val notNames = FOLLOW + FOLLOWING + setOf(
        "likes", "bəyənmələr", "bəyənənlər", "suggested", "message", "mesaj", "remove", "verified"
    )

    fun startFromPost(link: String): Boolean {
        if (Store.state != "idle") return false
        val m = postRe.find(link.trim()) ?: return false
        val kind = if (m.groupValues[1] == "reels") "reel" else m.groupValues[1]
        val path = "$kind/${m.groupValues[2]}"
        sessionDone = 0; batch = 0; failStreak = 0
        queue = HashSet()
        Store.state = "running"
        Store.statusText = "Post açılır"
        Store.version++
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/$path/"))
            i.setPackage("com.instagram.android")
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(i)
        } catch (e: ActivityNotFoundException) {
            finish("Instagram tətbiqi quraşdırılmayıb")
            return true
        }
        schedule(7000) { openLikers(0) }
        return true
    }

    private fun openLikers(tries: Int) {
        if (Store.state != "running") return
        val root = rootInActiveWindow
        if (root != null && containsAny(root, BLOCK)) { safetyStop(); return }
        if (root != null) {
            if (hasExact(root, likesTitle)) { collect(0, 0); return }
            val n = findContaining(root, likePhrases)
            if (n != null) {
                clickNode(n)
                schedule(3500) { afterOpen(0) }
                return
            }
        }
        if (tries < 4) {
            if (tries >= 1 && root != null) scrollOnce(root)
            schedule(2500) { openLikers(tries + 1) }
        } else {
            finish("Bəyənənlər siyahısı açılmadı: post səhifəsində bəyənmə sayı tapılmadı")
        }
    }

    private fun afterOpen(tries: Int) {
        if (Store.state != "running") return
        val root = rootInActiveWindow
        if (root != null && (hasExact(root, likesTitle) || likerRows(root).isNotEmpty())) {
            collect(0, 0); return
        }
        if (tries < 3) schedule(2000) { afterOpen(tries + 1) }
        else finish("Bəyənənlər siyahısı açılmadı")
    }

    private fun collect(scrolls: Int, noNew: Int) {
        if (Store.state != "running") return
        val q = queue ?: return
        val root = rootInActiveWindow ?: run { beginProcessing(); return }
        if (containsAny(root, BLOCK)) { safetyStop(); return }

        val rows = likerRows(root)
        val btns = countNodes(root, FOLLOW + FOLLOWING)
        if (scrolls == 0) dumpTree(root)
        var fresh = 0
        for (n in rows) if (q.add(n)) fresh++
        Store.addAll(q.toList())
        val pending = Store.profiles.count { it.status == Store.PENDING && it.name in q }
        val target = if (Store.limitCount > 0) Store.limitCount * 3 / 2 + 5 else 500
        Store.statusText = "Toplanır: $pending (düymə: $btns, ad: ${rows.size}, sürüşmə: $scrolls)"
        Store.version++

        val stall = if (fresh == 0) noNew + 1 else 0
        if (pending >= target || stall >= 3 || scrolls >= 80) {
            if (pending == 0) dumpTree(root)
            beginProcessing()
            return
        }
        swipeUp()
        schedule(3000) { collect(scrolls + 1, stall) }
    }

    private fun beginProcessing() {
        val q = queue ?: return
        val pending = Store.profiles.count { it.status == Store.PENDING && it.name in q }
        if (pending == 0) {
            finish("Siyahıdan ad oxunmadı. Diaqnostika faylı yazıldı (Təmizlə → Diaqnostika faylı)")
            return
        }
        Store.statusText = "$pending profil toplandı, follow başlayır"
        Store.version++
        schedule(3000) { next() }
    }

    private fun likerRows(root: AccessibilityNodeInfo): List<String> {
        val out = ArrayList<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            val t = norm(n.text)
            val d = norm(n.contentDescription)
            if (t in FOLLOW || d in FOLLOW) {
                var anc = n.parent
                var depth = 0
                while (anc != null && depth < 4) {
                    val u = firstName(anc, n)
                    if (u != null) { out.add(u); break }
                    anc = anc.parent
                    depth++
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return out
    }

    private fun firstName(n: AccessibilityNodeInfo, skip: AccessibilityNodeInfo): String? {
        if (n == skip) return null
        val t = norm(n.text)
        if (t.isNotEmpty() && t !in notNames) {
            val u = FileParser.normalize(t)
            if (u != null && !u.all { it.isDigit() }) return u
        }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            val r = firstName(c, skip)
            if (r != null) return r
        }
        return null
    }

    private fun hasExact(root: AccessibilityNodeInfo, words: Set<String>): Boolean {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            if (norm(n.text) in words || norm(n.contentDescription) in words) return true
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return false
    }

    private fun findContaining(root: AccessibilityNodeInfo, phrases: List<String>): AccessibilityNodeInfo? {
        val nodes = ArrayList<AccessibilityNodeInfo>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            nodes.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        for (ph in phrases) {
            for (n in nodes) {
                val t = norm(n.text)
                val d = norm(n.contentDescription)
                if ((t.length in 1..60 && t.contains(ph)) || (d.length in 1..60 && d.contains(ph))) return n
            }
        }
        return null
    }

    private fun countNodes(root: AccessibilityNodeInfo, words: Set<String>): Int {
        var c = 0
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            if (norm(n.text) in words || norm(n.contentDescription) in words) c++
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return c
    }

    /** Barmaqla yuxarı sürüşdürmə jesti (siyahını aşağı hərəkət etdirir). */
    private fun swipeUp() {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val path = android.graphics.Path()
        path.moveTo(x, dm.heightPixels * 0.78f)
        path.lineTo(x, dm.heightPixels * 0.30f)
        val g = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 450))
            .build()
        dispatchGesture(g, null, null)
    }

    /** Ekranın element ağacını fayla yazır (xəta axtarışı üçün). */
    private fun dumpTree(root: AccessibilityNodeInfo) {
        try {
            val sb = StringBuilder()
            var lines = 0
            fun walk(n: AccessibilityNodeInfo, depth: Int) {
                if (lines >= 700) return
                lines++
                val cn = (n.className?.toString() ?: "").substringAfterLast('.')
                val t = n.text?.toString()?.take(40)?.replace("\n", " ") ?: ""
                val d = n.contentDescription?.toString()?.take(40)?.replace("\n", " ") ?: ""
                sb.append("  ".repeat(depth)).append(cn)
                if (t.isNotEmpty()) sb.append(" t=\"").append(t).append('"')
                if (d.isNotEmpty()) sb.append(" d=\"").append(d).append('"')
                if (n.isClickable) sb.append(" [click]")
                if (n.isScrollable) sb.append(" [scroll]")
                sb.append('\n')
                for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
            }
            walk(root, 0)
            java.io.File(filesDir, "dump.txt").writeText(sb.toString())
        } catch (e: Exception) {
        }
    }

    private fun scrollOnce(root: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = null
        var any: AccessibilityNodeInfo? = null
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            if (n.isScrollable) {
                val cn = n.className?.toString() ?: ""
                if (cn.contains("RecyclerView") || cn.contains("ListView") || cn.contains("ScrollView")) {
                    if (target == null) target = n
                } else if (any == null) {
                    any = n
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        (target ?: any)?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    }

    private fun schedule(ms: Long, r: () -> Unit) {
        Store.nextAt = System.currentTimeMillis() + ms
        h.postDelayed({ Store.nextAt = 0; r() }, ms)
    }

    // ---------- əsas dövr ----------
    private fun next() {
        if (Store.state != "running") return
        val eh = Store.endHour
        if (eh in 0..23 && Calendar.getInstance().get(Calendar.HOUR_OF_DAY) >= eh) {
            finish("Bitiş saatı çatdı"); return
        }
        if (Store.limitCount > 0 && sessionDone >= Store.limitCount) {
            finish("Seçilmiş say tamamlandı"); return
        }
        if (Store.dailyLimit > 0 && Store.dailyCount() >= Store.dailyLimit) {
            finish("Gündəlik limit doldu"); return
        }
        val q = queue
        val idx = if (q != null) {
            Store.profiles.indexOfFirst { it.status == Store.PENDING && it.name in q }
        } else {
            Store.nextPending()
        }
        if (idx < 0) { finish("Siyahı bitdi"); return }
        open(Store.profiles[idx])
    }

    private fun open(p: Profile) {
        Store.current = p.name
        Store.statusText = "İşlənir: @${p.name}"
        Store.version++
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.instagram.com/_u/${p.name}"))
            i.setPackage("com.instagram.android")
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(i)
        } catch (e: ActivityNotFoundException) {
            finish("Instagram tətbiqi quraşdırılmayıb"); return
        }
        schedule(6000) { attempt(p, 0) }
    }

    private fun attempt(p: Profile, tries: Int) {
        if (Store.state != "running") return
        val root = rootInActiveWindow
        if (root != null && containsAny(root, BLOCK)) { safetyStop(); return }

        val onProfile = root != null && hasText(root, p.name)
        if (!onProfile) {
            if (tries < 3) schedule(2500) { attempt(p, tries + 1) }
            else record(p, Store.FAIL, "Profil açılmadı və ya mövcud deyil")
            return
        }
        if (findNode(root!!, FOLLOWING) != null) {
            record(p, Store.SKIP, "Artıq izlənilir / sorğu göndərilib"); return
        }
        val btn = findNode(root, FOLLOW)
        if (btn == null) {
            if (tries < 3) schedule(2500) { attempt(p, tries + 1) }
            else record(p, Store.FAIL, "Follow düyməsi tapılmadı")
            return
        }
        if (Store.auto) {
            clickNode(btn)
            schedule(3000) { verify(p) }
        } else {
            Store.statusText = "Instagram-da Follow-a basın: @${p.name}"
            Store.version++
            waitUser(p, 0)
        }
    }

    private fun waitUser(p: Profile, n: Int) {
        if (Store.state != "running") return
        val root = rootInActiveWindow
        if (root != null && findNode(root, FOLLOWING) != null) { record(p, Store.OK, ""); return }
        if (n < 30) schedule(2000) { waitUser(p, n + 1) }
        else record(p, Store.FAIL, "Təsdiq gözlənildi, Follow edilmədi")
    }

    private fun verify(p: Profile) {
        if (Store.state != "running") return
        val root = rootInActiveWindow
        if (root == null) { record(p, Store.FAIL, "Ekran oxunmadı"); return }
        if (containsAny(root, BLOCK)) { safetyStop(); return }
        when {
            findNode(root, FOLLOWING) != null -> record(p, Store.OK, "")
            findNode(root, FOLLOW) != null -> record(p, Store.FAIL, "Follow təsdiqlənmədi")
            else -> record(p, Store.FAIL, "Nəticə aydın deyil")
        }
    }

    private fun record(p: Profile, status: Int, note: String) {
        Store.setStatus(p, status, note)
        Store.current = null
        sessionDone++
        if (status == Store.FAIL) failStreak++ else failStreak = 0
        if (failStreak >= 5) {
            pause()
            Store.statusText = "5 ardıcıl uğursuzluq — təhlükəsizlik üçün fasilə"
            return
        }
        batch++
        var delaySec = (Store.minDelay..maxOf(Store.minDelay, Store.maxDelay)).random()
        var delayMs = delaySec * 1000L
        if (status == Store.SKIP) delayMs = 3000L
        if (Store.breakEvery > 0 && batch >= Store.breakEvery) {
            delayMs = Store.breakMin * 60_000L
            batch = 0
            Store.statusText = "Uzun fasilə"
        } else {
            Store.statusText = "Növbəti profil gözlənilir"
        }
        Store.version++
        schedule(delayMs) { next() }
    }

    private fun safetyStop() {
        pause()
        Store.statusText = "Instagram məhdudiyyət göstərdi — dayandırıldı. Bir neçə saat gözləyin."
        Store.version++
    }

    // ---------- ekran oxuma ----------
    private fun norm(s: CharSequence?): String = s?.toString()?.trim()?.lowercase(Locale.ROOT) ?: ""

    private fun findNode(root: AccessibilityNodeInfo, words: Set<String>): AccessibilityNodeInfo? {
        var fallback: AccessibilityNodeInfo? = null
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            val t = norm(n.text)
            val d = norm(n.contentDescription)
            if (t in words || d in words) {
                if ((n.className?.toString() ?: "").contains("Button")) return n
                if (fallback == null && n.isClickable) fallback = n
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return fallback
    }

    private fun hasText(root: AccessibilityNodeInfo, s: String): Boolean = containsAny(root, listOf(s))

    private fun containsAny(root: AccessibilityNodeInfo, phrases: List<String>): Boolean {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            val t = norm(n.text)
            val d = norm(n.contentDescription)
            for (ph in phrases) {
                if ((t.isNotEmpty() && t.contains(ph)) || (d.isNotEmpty() && d.contains(ph))) return true
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return false
    }

    private fun clickNode(node: AccessibilityNodeInfo) {
        var n: AccessibilityNodeInfo? = node
        while (n != null && !n.isClickable) n = n.parent
        n?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
}
