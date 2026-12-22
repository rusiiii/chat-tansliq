package az.audit.manager

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Etkileşim modulu üçün "mənbə" yığıcı: öz storilərimə baxanların siyahısı və mesaj göndərdiyim adamlar.
 * Yalnız istifadəçi adlarını toplayır (EngageBot sonra onları adamlar növbəsinə qoyur).
 *
 * Stori baxanlar: Home → öz stori halqası (tray-dəki 1-ci, "0 of N") → baxanlar siyahısı → skroll ilə adlar.
 * Mesaj göndərilənlər: proqramın MESAJ bölməsində yazdığı adlar + istifadəçinin əl ilə yazdığı adlar
 * (DM gələnlər qutusu oxunmur: Instagram orada yalnız görünən adları verir və söhbəti açmaq "oxundu" işarəsi qoyur).
 */
class HarvestBot(private val svc: FollowService) {

    class Result {
        val viewers = ArrayList<String>()
        val dm = ArrayList<String>()
        var note = ""
    }

    private val sec = "act"
    private val userRe = Regex("^[a-z0-9._]{2,30}$")
    private val idxRe = Regex("(\\d+)\\s+of\\s+(\\d+)")
    private val thumbRe = Regex("story thumbnail,\\s*(\\d+)\\s+of\\s+(\\d+)")
    private val viewersRe = Regex("(\\d+)\\s+viewers?")
    private val skipWords = setOf("follow", "following", "message", "viewers", "profile", "more", "settings", "cancel", "delete", "share", "send", "seen", "like", "liked")

    private fun running() = Store.state == "running" && Store.mode == "act"
    private fun log(m: String) = DiagLog.log(sec, m)
    private fun hh() = svc.resources.displayMetrics.heightPixels
    private fun ww() = svc.resources.displayMetrics.widthPixels
    private fun rnd(lo: Int, hi: Int): Int { val a = lo.coerceAtLeast(0); return (a..maxOf(a, hi)).random() }
    private fun status(s: String) { Store.statusText = s; Store.version++ }
    private fun later(ms: Long, r: () -> Unit) {
        svc.schedule(ms) {
            try { if (running()) r() } catch (e: Exception) { log("XƏTA harvest: ${e.javaClass.simpleName}: ${e.message}") }
        }
    }

    private var own: String? = null

    fun run(wantViewers: Boolean, wantDm: Boolean, max: Int, done: (Result) -> Unit) {
        val res = Result()
        val cap = max.coerceIn(5, 300)
        fun dmPart() {
            if (wantDm) {
                val l = ArrayList<String>()
                l.addAll(StoryStore.smAll())
                for (x in EngageStore.hvDmManual.split('\n', ' ', ',', ';', '\t')) {
                    val n = x.trim().removePrefix("@").lowercase()
                    if (userRe.matches(n)) l.add(n)
                }
                val ok = l.filter { !Rules.hasBlockedScript(it) }.distinct().shuffled().take(cap)
                res.dm.addAll(ok)
                log("mesaj göndərilənlər: ${ok.size} ad (proqramın siyahısı + əl ilə yazılan)")
            }
            if (res.viewers.isEmpty() && res.dm.isEmpty() && res.note.isEmpty()) res.note = "mənbələrdən ad alınmadı"
            done(res)
        }
        if (!wantViewers) { dmPart(); return }
        status("Mənbə: stori baxanlar axtarılır")
        viewersPart(cap, res) {
            exitToHome(0) { later(1500) { dmPart() } }
        }
    }

    // ---------- ana səhifə ----------
    private fun onFeed(root: AccessibilityNodeInfo) = Screen.ordered(root).any {
        val d = Screen.norm(it.contentDescription)
        d == "instagram home feed" || d == "reels tray container"
    }

    private fun exitToHome(tries: Int, then: () -> Unit) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null && onFeed(root)) { then(); return }
        if (tries >= 7) { then(); return }
        if (root != null) {
            val tab = svc.storyBot.homeTab(root)
            if (tab != null && tries >= 2 && tries % 2 == 0) svc.tapAt(tab)
            else svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        } else svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        later(1700) { exitToHome(tries + 1, then) }
    }

    private fun toHome(tries: Int, then: () -> Unit, fail: () -> Unit) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null) {
            if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
            if (onFeed(root)) { then(); return }
        }
        if (tries >= 8) { fail(); return }
        if (root != null) {
            val tab = svc.storyBot.homeTab(root)
            if (tab != null && tries % 3 != 2) { if (tries % 2 == 0) svc.tapAt(tab) else svc.clickNode(tab) }
            else svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }
        later(1800) { toHome(tries + 1, then, fail) }
    }

    // ---------- öz storimə baxanlar ----------
    /** Ən yuxarıdakı tray-də öz stori düyməsi: "<ad>'s story, 0 of N" (və ya "Your story"). */
    private fun ownRing(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bestLeft = Int.MAX_VALUE
        for (n in Screen.ordered(root)) {
            if (!n.isClickable) continue
            val d = Screen.norm(n.contentDescription)
            if (d.isEmpty() || !(d.contains("story") || d.contains("hekayə") || d.contains("hikaye"))) continue
            val m = idxRe.find(d)
            val mine = (m != null && m.groupValues[1] == "0") || d.startsWith("your story") || d.startsWith("hikayen")
            if (!mine || d.contains("add to story")) continue
            n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.top > hh() * 0.32 || r.bottom <= 0) continue
            if (r.left < bestLeft) { bestLeft = r.left; best = n }
        }
        return best
    }

    private fun rowNames(root: AccessibilityNodeInfo, out: LinkedHashSet<String>, cap: Int): Int {
        var added = 0
        for (n in Screen.ordered(root)) {
            val t = n.text?.toString()?.trim() ?: continue
            if (!userRe.matches(t) || t in skipWords) continue
            val p = n.parent ?: continue
            val pd = p.contentDescription?.toString()?.trim() ?: ""
            if (!p.isClickable || pd.lowercase() != t.lowercase()) continue
            if (t == own) continue
            val b = Rect(); p.getBoundsInScreen(b)
            if (b.height() <= 0 || b.height() > hh() * 0.2) continue
            if (rowBlocked(p)) { log("baxan keçildi (qadağa qaydası)"); continue }
            if (out.size < cap && out.add(t)) added++
        }
        return added
    }

    private fun rowBlocked(row: AccessibilityNodeInfo): Boolean {
        fun walk(n: AccessibilityNodeInfo, depth: Int): Boolean {
            if (depth > 4) return false
            val t = n.text?.toString(); val d = n.contentDescription?.toString()
            if (Rules.hasBlockedScript(t) || Rules.hasBlockedScript(d) || Rules.isVerifiedLabel(t) || Rules.isVerifiedLabel(d)) return true
            for (i in 0 until n.childCount) { val c = n.getChild(i) ?: continue; if (walk(c, depth + 1)) return true }
            return false
        }
        return walk(row, 0)
    }

    /** Siyahı konteyneri: baxan sətrinin skroll olunan valideyni. */
    private fun listNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (n in Screen.ordered(root)) {
            val t = n.text?.toString()?.trim() ?: continue
            if (!userRe.matches(t)) continue
            var p = n.parent
            var k = 0
            while (p != null && k < 6) { if (p.isScrollable) return p; p = p.parent; k++ }
        }
        return null
    }

    private fun scrollList(root: AccessibilityNodeInfo) {
        val ln = listNode(root)
        if (ln != null && ln.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return
        svc.swipeFrac(0.82f, 0.38f, 450)
    }

    private fun viewersPart(cap: Int, res: Result, finish: () -> Unit) {
        toHome(0, {
            later(1500) {
                val root = svc.rootInActiveWindow
                val ring = root?.let { ownRing(it) }
                if (ring == null) {
                    if (root != null) DiagLog.setNamed(sec, "mənbə-öz-stori-yox", Screen.dump(root))
                    res.note = "öz stori halqası tapılmadı (aktiv storiniz olmalıdır)"
                    log(res.note); finish(); return@later
                }
                own = Regex("^([a-z0-9._]+)['’]s story").find(Screen.norm(ring.contentDescription))?.groupValues?.get(1)
                log("öz stori açılır")
                svc.tapAt(ring)
                later(3500) { openViewers(0, cap, res, finish) }
            }
        }, { res.note = "ana səhifə açılmadı"; finish() })
    }

    private fun viewersButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        for (n in Screen.ordered(root)) {
            val d = Screen.norm(n.contentDescription); val t = Screen.norm(n.text)
            val hit = viewersRe.containsMatchIn(d) || viewersRe.containsMatchIn(t) ||
                d.startsWith("seen by") || t.startsWith("seen by") || d == "activity" || d == "story insights" ||
                d.contains("izləyici") || d.contains("görüntüleyen")
            if (!hit || d.startsWith("story thumbnail")) continue
            if (n.isClickable) return n
            if (best == null) best = n
        }
        return best
    }

    private fun openViewers(tries: Int, cap: Int, res: Result, finish: () -> Unit) {
        val root = svc.rootInActiveWindow
        if (root == null) { if (tries < 4) later(1500) { openViewers(tries + 1, cap, res, finish) } else { res.note = "ekran oxunmur"; finish() }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        val probe = LinkedHashSet<String>()
        if (rowNames(root, probe, 1000) > 0) {
            log("baxanlar siyahısı açıldı")
            DiagLog.setNamed(sec, "mənbə-baxanlar", Screen.dump(root))
            readViewers(root, cap, res, finish)
            return
        }
        if (tries >= 6) {
            DiagLog.setNamed(sec, "mənbə-baxanlar-yox", Screen.dump(root))
            res.note = "baxanlar siyahısı açılmadı"
            log(res.note); finish(); return
        }
        val b = viewersButton(root)
        when {
            b != null && tries % 2 == 0 -> { log("baxanlar düyməsi basılır"); svc.tapAt(b) }
            b != null -> svc.clickNode(b)
            else -> svc.swipeFrac(0.88f, 0.35f, 450)
        }
        later(2600) { openViewers(tries + 1, cap, res, finish) }
    }

    private fun readViewers(first: AccessibilityNodeInfo, cap: Int, res: Result, finish: () -> Unit) {
        val seen = LinkedHashSet<String>()
        val visitedStories = HashSet<Int>()
        var storiesRead = 0
        fun nextStory() {
            val root = svc.rootInActiveWindow
            if (root == null || seen.size >= cap || storiesRead >= 3) { finishViewers(seen, res, finish); return }
            // başqa stori miniatürü
            var curK = -1; var maxW = 0
            val thumbs = ArrayList<Pair<Int, AccessibilityNodeInfo>>()
            val r = Rect()
            for (n in Screen.ordered(root)) {
                val m = thumbRe.find(Screen.norm(n.contentDescription)) ?: continue
                val k = m.groupValues[1].toInt()
                n.getBoundsInScreen(r)
                if (r.width() > maxW) { maxW = r.width(); curK = k }
                thumbs.add(Pair(k, n))
            }
            if (curK > 0) visitedStories.add(curK)
            val nxt = thumbs.filter { it.first !in visitedStories }.minByOrNull { it.first }
            if (nxt == null) { finishViewers(seen, res, finish); return }
            visitedStories.add(nxt.first)
            log("başqa stori baxanları: ${nxt.first}-ci")
            svc.clickNode(nxt.second)
            later(2800) {
                val rt = svc.rootInActiveWindow
                if (rt == null) { finishViewers(seen, res, finish); return@later }
                storiesRead++
                scrollRead(0, 0, rt, seen, cap, ::nextStory)
            }
        }
        storiesRead = 1
        scrollRead(0, 0, first, seen, cap, ::nextStory)
    }

    private fun scrollRead(scrolls: Int, stale: Int, root0: AccessibilityNodeInfo?, seen: LinkedHashSet<String>, cap: Int, after: () -> Unit) {
        val root = root0 ?: svc.rootInActiveWindow
        if (root == null) { later(1500) { scrollRead(scrolls, stale, null, seen, cap, after) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        val added = rowNames(root, seen, cap)
        StoryStore.version++
        status("Mənbə: baxanlar ${seen.size}/$cap")
        val st = if (added == 0) stale + 1 else 0
        if (seen.size >= cap || st >= 2 || scrolls >= 25) { log("baxanlar oxundu: ${seen.size} ad (skroll $scrolls)"); after(); return }
        scrollList(root)
        later(rnd(1500, 2400).toLong()) { scrollRead(scrolls + 1, st, null, seen, cap, after) }
    }

    private fun finishViewers(seen: LinkedHashSet<String>, res: Result, finish: () -> Unit) {
        res.viewers.addAll(seen)
        if (seen.isEmpty()) res.note = "baxan adı oxunmadı"
        finish()
    }
}
