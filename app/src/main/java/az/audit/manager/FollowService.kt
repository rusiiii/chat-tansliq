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
        Store.nextAt = 0
        Store.current = null
        Store.version++
    }

    private fun finish(msg: String) {
        h.removeCallbacksAndMessages(null)
        Store.state = "idle"
        Store.statusText = msg
        Store.nextAt = 0
        Store.current = null
        Store.version++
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
        val idx = Store.nextPending()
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
