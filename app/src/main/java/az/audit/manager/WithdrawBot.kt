package az.audit.manager

import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Qapalı profillərə göndərilmiş izləmə sorğularını geri çəkir.
 * Hər profili açır: "Requested" görsə sorğunu ləğv edir, "Following" görsə (qəbul edilib) toxunmur və qeyd edir.
 */
class WithdrawBot(private val svc: FollowService) {
    private val sec = "withdraw"
    private var queue: List<String> = emptyList()
    private var idx = 0
    private var resumer: () -> Unit = {}

    private val requestedWords = setOf("requested", "sorğu göndərildi", "istek gönderildi", "запрос отправлен", "solicitado", "angefragt", "demandé")
    private val followingWords = setOf("following", "izlənilir", "takip ediliyor", "siguiendo", "gefolgt", "подписки", "abonné")
    private val cancelWords = listOf(
        "unfollow", "cancel request", "cancel follow request", "withdraw request", "remove request",
        "sorğunu ləğv et", "sorğunu geri çək", "izləməni dayandır", "takibi bırak", "isteği geri al", "isteği iptal et",
        "отменить запрос", "отписаться", "cancelar solicitud", "anfrage zurückziehen"
    )

    private fun running() = Store.state == "running" && Store.mode == "withdraw"
    private fun log(m: String) = DiagLog.log(sec, m)
    private fun status(s: String) { Store.statusText = s; Store.version++ }

    private fun later(ms: Long, r: () -> Unit) {
        resumer = r
        svc.schedule(ms) {
            try { r() } catch (e: Exception) {
                log("XƏTA: ${e.javaClass.simpleName}: ${e.message}")
                svc.finish("Xəta: ${e.javaClass.simpleName}. Diaqnostika düyməsinə basıb faylı göndərin.")
            }
        }
    }

    private fun delayMs(): Long {
        val lo = Requests.dMin.coerceAtLeast(3)
        val hi = maxOf(lo, Requests.dMax)
        return (lo + Math.random() * (hi - lo)).toLong() * 1000L
    }

    private fun allRoots(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        svc.rootInActiveWindow?.let { out.add(it) }
        try { for (w in svc.windows) { val r = w.root ?: continue; if (out.none { it == r }) out.add(r) } } catch (e: Exception) { }
        return out
    }

    private fun dump(roots: List<AccessibilityNodeInfo>, name: String) {
        if (roots.isEmpty()) return
        val t = roots.joinToString("--- pəncərə ---\n") { Screen.dump(it, 500) }
        DiagLog.setNamed(sec, name, t); DiagLog.setDump(sec, t)
    }

    fun start(names: List<String>): String? {
        if (names.isEmpty()) return "Geri çəkiləcək sorğu yoxdur"
        queue = names; idx = 0
        Requests.wdDone = 0; Requests.wdAccepted = 0; Requests.wdFail = 0
        Store.mode = "withdraw"
        Store.state = "running"
        status("Instagram açılır")
        log("START say=${names.size} gecikmə=${Requests.dMin}-${Requests.dMax}s")
        val li = svc.packageManager.getLaunchIntentForPackage("com.instagram.android")
        if (li == null) { svc.finish("Instagram tətbiqi quraşdırılmayıb"); return null }
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        svc.startActivity(li)
        later(4000) { nextProfile() }
        return null
    }

    private fun nextProfile() {
        if (!running()) return
        if (idx >= queue.size) {
            svc.finish("Bitdi: ${Requests.wdDone} sorğu geri çəkildi, ${Requests.wdAccepted} nəfər qəbul edib, ${Requests.wdFail} problem")
            return
        }
        val name = queue[idx++]
        status("Sorğu geri çəkilir: ${idx}/${queue.size}")
        log("profil: @$name")
        if (!svc.viewUri("https://www.instagram.com/_u/$name")) { svc.finish("Instagram tətbiqi quraşdırılmayıb"); return }
        later(6000) { profileStep(name, 0) }
    }

    private enum class St { REQUESTED, FOLLOWING, FOLLOW, NONE }

    /** Profilin ən yuxarıdakı geniş düyməsinin vəziyyəti. */
    private fun mainState(roots: List<AccessibilityNodeInfo>): Pair<St, AccessibilityNodeInfo?> {
        val minW = svc.resources.displayMetrics.widthPixels * 0.30
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bestTop = Int.MAX_VALUE
        var st = St.NONE
        for (root in roots) for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
            val s = when {
                t in requestedWords || d in requestedWords -> St.REQUESTED
                t in followingWords || d in followingWords -> St.FOLLOWING
                t in FollowService.FOLLOW || d in FollowService.FOLLOW -> St.FOLLOW
                else -> continue
            }
            var c: AccessibilityNodeInfo = n
            var up = 0
            while (!c.isClickable && up < 3) { c = c.parent ?: break; up++ }
            c.getBoundsInScreen(r)
            if (r.width() >= minW && r.height() > 0 && r.top < bestTop) { best = c; bestTop = r.top; st = s }
        }
        return Pair(st, best)
    }

    private fun profileStep(name: String, tries: Int) {
        if (!running()) return
        val roots = allRoots()
        if (roots.any { svc.containsAny(it, FollowService.BLOCK) }) { svc.safetyStop(); return }
        val (st, btn) = mainState(roots)
        val onProfile = roots.any { svc.containsAny(it, listOf(name.lowercase())) }
        if (!onProfile || st == St.NONE || btn == null) {
            if (tries < 3) { later(2500) { profileStep(name, tries + 1) }; return }
            Requests.wdFail++; Store.version++
            log("PROBLEM: profil/düymə tapılmadı (@$name)")
            dump(roots, "wd-yox")
            later(delayMs()) { nextProfile() }
            return
        }
        when (st) {
            St.FOLLOWING -> {
                Requests.setState(name, 'A'); Requests.wdAccepted++; Store.version++
                log("@$name qəbul edib, toxunulmur")
                later(3000) { nextProfile() }
            }
            St.FOLLOW -> {
                Requests.setState(name, 'W'); Requests.wdDone++; Store.version++
                log("@$name: sorğu artıq yoxdur")
                later(3000) { nextProfile() }
            }
            else -> {
                if (Requests.wdDone + Requests.wdFail == 0 && tries == 0) dump(roots, "wd-profil")
                svc.tapAt(btn)
                later(1800) { cancelStep(name, 0) }
            }
        }
    }

    private fun cancelStep(name: String, tries: Int) {
        if (!running()) return
        val roots = allRoots()
        val (st, _) = mainState(roots)
        if (st == St.FOLLOW) {
            Requests.setState(name, 'W'); Requests.wdDone++; Store.version++
            log("sorğu geri çəkildi: @$name (${Requests.wdDone})")
            if (Requests.wdDone == 1) dump(roots, "wd-sonra")
            later(delayMs()) { nextProfile() }
            return
        }
        // menyu / təsdiq pəncərəsində ləğv düyməsi
        val r = Rect()
        var opt: AccessibilityNodeInfo? = null
        for (root in roots) {
            for (n in Screen.ordered(root)) {
                val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
                if (cancelWords.none { t == it || d == it || (t.startsWith(it) && t.length <= it.length + 30) }) continue
                var c: AccessibilityNodeInfo = n
                var up = 0
                while (!c.isClickable && up < 3) { c = c.parent ?: break; up++ }
                if (!c.isClickable) continue
                c.getBoundsInScreen(r)
                if (r.width() > 30 && r.height() > 30) { opt = c; break }
            }
            if (opt != null) break
        }
        if (opt != null && tries < 3) {
            if (tries == 0 && Requests.wdDone == 0) dump(roots, "wd-menyu")
            log("ləğv düyməsi basılır")
            svc.tapAt(opt)
            later(2000) { cancelStep(name, tries + 1) }
            return
        }
        if (tries < 3) { later(1500) { cancelStep(name, tries + 1) }; return }
        Requests.wdFail++; Store.version++
        log("PROBLEM: sorğu geri çəkilmədi (@$name)")
        dump(roots, "wd-fail")
        svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        if (Requests.wdFail >= 5 && Requests.wdFail > Requests.wdDone) { svc.finish("Çox xəta: sorğu geri çəkilmir. Diaqnostika faylını göndərin."); return }
        later(delayMs()) { nextProfile() }
    }

    fun resume() { val r = resumer; svc.schedule(600) { r() } }
}
