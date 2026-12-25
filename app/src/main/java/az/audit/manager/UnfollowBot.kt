package az.audit.manager

import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Takibdən çıxarma: öz profilindəki "following" siyahısını açır, seçilmiş sayda hesabı unfollow edir.
 * Sətirdə "Following" düyməsi varsa ona basır; yoxdursa "More options" → "Unfollow" yolu ilə gedir.
 */
class UnfollowBot(private val svc: FollowService) {
    private val sec = "unfollow"
    private val keys = HashSet<String>()
    private var resumer: () -> Unit = {}
    private var openTaps = 0

    private val followingStatRe = Regex("^[\\d.,]+\\s?[km]?\\s?(following|izlədiyi.*|izlənilən.*)$")
    private val tabRe = Regex("^[\\d.,]+\\s?[km]?\\s+(following|izlədiyi.*|izlənilən.*)$")

    private fun running() = Store.state == "running" && Store.mode == "unfollow"
    private fun log(m: String) = DiagLog.log(sec, m)
    private fun dumpAs(root: AccessibilityNodeInfo?, name: String) {
        if (root != null) { DiagLog.setNamed(sec, name, Screen.dump(root)); DiagLog.setDump(sec, Screen.dump(root)) }
    }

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
        val lo = StoryStore.ufMin.coerceAtLeast(3)
        val hi = maxOf(lo, StoryStore.ufMax)
        return (lo + Math.random() * (hi - lo)).toLong() * 1000L
    }

    private fun status(s: String) { Store.statusText = s; Store.version++ }

    fun start(): String? {
        keys.clear(); openTaps = 0
        StoryStore.ufDone = 0; StoryStore.ufFail = 0
        Store.mode = "unfollow"
        Store.state = "running"
        status("Instagram açılır")
        log("START say=${StoryStore.ufCount} gecikmə=${StoryStore.ufMin}-${StoryStore.ufMax}s")
        val li = svc.packageManager.getLaunchIntentForPackage("com.instagram.android")
        if (li == null) { svc.finish("Instagram tətbiqi quraşdırılmayıb"); return null }
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        svc.startActivity(li)
        later(5000) { openList(0) }
        return null
    }

    // ---------- siyahını aç ----------
    private fun isFollowingList(root: AccessibilityNodeInfo): Boolean =
        Screen.ordered(root).any { n ->
            val t = Screen.norm(n.text)
            n.isSelected && tabRe.matches(t)
        } || Screen.ordered(root).any { Screen.norm(it.contentDescription).startsWith("following ") && Screen.norm(it.text) == "following" }

    private fun openList(tries: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null && svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (root != null && isFollowingList(root)) {
            log("following siyahısı açıq")
            dumpAs(root, "unf-list")
            later(1200) { loop(0, 0) }
            return
        }
        if (tries >= 10) {
            if (root != null) dumpAs(root, "unf-acilmadi")
            svc.finish("Following siyahısı açılmadı. Diaqnostika düyməsinə basıb faylı göndərin. Siyahını özünüz açıb da START basa bilərsiniz.")
            return
        }
        status("Siyahı açılır (${tries + 1}/10)")
        if (root != null) {
            val stat = Screen.ordered(root).firstOrNull {
                val d = Screen.norm(it.contentDescription).replace(" ", "")
                val t = Screen.norm(it.text)
                followingStatRe.matches(d) || (t == "following" && it.parent != null && followingStatRe.matches(Screen.norm(it.parent.contentDescription).replace(" ", "")))
            }
            if (stat != null) {
                log("following düyməsi basılır")
                val target = if (followingStatRe.matches(Screen.norm(stat.contentDescription).replace(" ", ""))) stat else stat.parent
                if (openTaps % 2 == 0) svc.tapAt(target) else svc.clickNode(target)
                openTaps++
                later(3000) { openList(tries + 1) }
                return
            }
            val prof = Screen.ordered(root).firstOrNull {
                val d = Screen.norm(it.contentDescription)
                d == "profile" || d == "profil"
            }
            if (prof != null) {
                log("profil tabı basılır")
                if (tries % 2 == 0) svc.tapAt(prof) else svc.clickNode(prof)
                later(2500) { openList(tries + 1) }
                return
            }
            if (tries == 4) svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        }
        later(2500) { openList(tries + 1) }
    }

    // ---------- əsas dövr ----------
    private fun loop(scrolls: Int, stall: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root == null) { later(2000) { loop(scrolls, stall) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (Limits.full("unfollow")) {
            Limits.report("unfollow")
            svc.finish("Unfollow limiti doldu (${StoryStore.ufDone} çıxarıldı), ${Limits.leftText("unfollow")} sonra davam edə bilər"); return
        }
        if (StoryStore.ufCount > 0 && StoryStore.ufDone >= StoryStore.ufCount) {
            svc.finish("Bitdi: ${StoryStore.ufDone} hesab takibdən çıxarıldı"); return
        }
        if (!isFollowingList(root)) {
            // siyahıdan çıxıblarsa (məs. profilə düşüb) geri qayıdırıq
            if (stall >= 3) {
                dumpAs(root, "unf-siyahi-itdi")
                svc.finish("Siyahı itdi (${StoryStore.ufDone} çıxarıldı). Diaqnostika faylını göndərin."); return
            }
            svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            later(1800) { loop(scrolls, stall + 1) }
            return
        }
        val hh = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        val nodes = Screen.ordered(root)
        // A: sətirdəki "Following" düyməsi; B: "More options for <ad>"
        class Cand(val key: String, val node: AccessibilityNodeInfo, val viaMenu: Boolean, val y: Int)
        val cands = ArrayList<Cand>()
        for (n in nodes) {
            val d = Screen.norm(n.contentDescription)
            val t = Screen.norm(n.text)
            n.getBoundsInScreen(r)
            if (r.width() < 30 || r.height() < 30 || r.centerY() < hh * 0.22 || r.centerY() > hh * 0.88) continue
            if (t == "following" && d.startsWith("following ")) cands.add(Cand("a:" + d.removePrefix("following "), n, false, r.centerY()))
            else if (d.startsWith("more options for ")) cands.add(Cand("b:" + d.removePrefix("more options for "), n, true, r.centerY()))
        }
        // eyni sətirdə hər ikisi varsa Following düyməsi üstündür
        val rowsWithA = cands.filter { !it.viaMenu }.map { it.y }
        val ordered = cands.sortedBy { it.y }.filter { c -> !(c.viaMenu && rowsWithA.any { Math.abs(it - c.y) < 90 }) }
        val next = ordered.firstOrNull { it.key !in keys }
        if (next == null) {
            if (stall >= 6 || scrolls >= 250) {
                svc.finish("Siyahı bitdi: ${StoryStore.ufDone} hesab takibdən çıxarıldı"); return
            }
            svc.swipeFrac(0.80f, 0.34f, 550)
            later(2000) { loop(scrolls + 1, stall + 1) }
            return
        }
        keys.add(next.key)
        val who = next.key.substring(2)
        status("Takibdən çıxarılır: $who (${StoryStore.ufDone}/${StoryStore.ufCount})")
        log("unfollow cəhdi: $who (${if (next.viaMenu) "menyu" else "düymə"})")
        if (StoryStore.ufDone == 0 && keys.size == 1) dumpAs(root, "unf-before")
        svc.tapAt(next.node)
        if (next.viaMenu) later(1700) { menuStep(next.y, who, 0, scrolls) }
        else later(1700) { confirmStep(next.y, who, 0, scrolls, false) }
    }

    private fun unfollowButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val r = Rect()
        return Screen.ordered(root).firstOrNull {
            val d = Screen.norm(it.contentDescription); val t = Screen.norm(it.text)
            (d == "unfollow" || (t == "unfollow" && it.isClickable)) && run { it.getBoundsInScreen(r); r.width() > 30 && r.height() > 30 }
        }
    }

    // B yolu: "More options" açıldı, "Unfollow" seçilir
    private fun menuStep(y: Int, who: String, tries: Int, scrolls: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        val btn = root?.let { unfollowButton(it) }
        if (btn == null) {
            if (tries < 2) { later(1200) { menuStep(y, who, tries + 1, scrolls) }; return }
            fail("Menyuda Unfollow tapılmadı", who, root, "unf-menyu-yox", scrolls)
            return
        }
        if (tries == 0) dumpAs(root, "unf-menyu")
        svc.tapAt(btn)
        later(1700) { confirmStep(y, who, 0, scrolls, true) }
    }

    // təsdiq pəncərəsi varsa basılır, sonra nəticə yoxlanılır
    private fun confirmStep(y: Int, who: String, tries: Int, scrolls: Int, fromMenu: Boolean) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null && svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        val conf = root?.let { unfollowButton(it) }
        if (conf != null && tries < 2) {
            if (tries == 0) dumpAs(root, "unf-tesdiq")
            log("təsdiq pəncərəsi: Unfollow basılır")
            svc.tapAt(conf)
            later(1700) { confirmStep(y, who, tries + 1, scrolls, fromMenu) }
            return
        }
        val r = Rect()
        val changed = root != null && Screen.ordered(root).any {
            val d = Screen.norm(it.contentDescription)
            if (!(d.startsWith("follow ") || d == "follow")) false
            else { it.getBoundsInScreen(r); Math.abs(r.centerY() - y) < 160 }
        }
        val sheetGone = root != null && conf == null &&
            Screen.ordered(root).none { Screen.norm(it.contentDescription) == "see shared activity" }
        if (changed || (fromMenu && sheetGone)) {
            StoryStore.ufDone++
            Limits.hit("unfollow")
            StoryStore.version++
            log("unfollow oldu: $who (${StoryStore.ufDone})")
            if (StoryStore.ufDone == 1) dumpAs(root, "unf-after")
            later(delayMs()) { svc.browseGate("unfollow", { openList(0) }) { loop(scrolls, 0) } }
            return
        }
        fail("Unfollow təsdiqlənmədi", who, root, "unf-fail", scrolls)
    }

    private fun fail(msg: String, who: String, root: AccessibilityNodeInfo?, name: String, scrolls: Int) {
        StoryStore.ufFail++
        StoryStore.version++
        log("PROBLEM: $msg ($who)")
        dumpAs(root, name)
        // açıq qalan menyunu/pəncərəni bağlayırıq
        svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        if (StoryStore.ufFail >= 6 && StoryStore.ufFail > StoryStore.ufDone) {
            svc.finish("Çox xəta: unfollow alınmır. Diaqnostika faylını göndərin."); return
        }
        later(delayMs()) { loop(scrolls, 0) }
    }

    fun resume() {
        log("DAVAM edildi")
        val r = resumer
        svc.schedule(600) { r() }
    }
}
