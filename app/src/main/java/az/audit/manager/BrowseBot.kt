package az.audit.manager

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale

/**
 * "Təbii gəzinti": əsas iş (follow / unfollow / mesaj / like / stori) hər N əməliyyatdan sonra saxlanılır,
 * proqram ana səhifəyə keçib insan kimi gəzir (stori izləmə, lentdə sürüşdürmə, bəyənmə,
 * izləyicilərin storilərinə baxış), sonra əsas işə qayıdır.
 * Bütün say və müddətlər Ayarlar-dan tənzimlənir.
 */
/** Bir gəzinti seansının ayarları (Ayarlar-dakı "Təbii gəzinti" və ya Etkileşim modulu verir). */
class BrCfg(
    var stories: Boolean, var feed: Boolean, var followers: Boolean, var like: Boolean, var comment: Boolean,
    var durMin: Int, var durMax: Int, var frameMin: Int, var frameMax: Int, var stMin: Int, var stMax: Int,
    var lkMin: Int, var lkMax: Int, var prob: Int, var folMin: Int, var folMax: Int
)

class BrowseBot(private val svc: FollowService) {

    private fun storeCfg() = BrCfg(
        Store.brStories, Store.brFeed, Store.brFollowers, Store.brLike, Store.brComment,
        Store.brDurMin, Store.brDurMax, Store.brFrameMin, Store.brFrameMax, Store.brStMin, Store.brStMax,
        Store.brLkMin, Store.brLkMax, Store.brProb, Store.brFolMin, Store.brFolMax
    )
    private var cfg: BrCfg = storeCfg()
    @Volatile var lastLiked = 0
    @Volatile var lastStories = 0
    @Volatile var lastFollowers = 0

    private val st get() = svc.storyBot
    private var count = 0
    private var target = roll()
    private var done: () -> Unit = {}
    private var origin = ""
    private var deadline = 0L
    private var phases = ArrayList<Int>()
    private var likedTotal = 0
    private var storiesTotal = 0
    private var followersTotal = 0
    private val seen = HashSet<String>()

    private val P_STORIES = 1
    private val P_FEED = 2
    private val P_FOLLOWERS = 3

    private fun roll(): Int {
        val lo = Store.brEveryMin.coerceAtLeast(1)
        val hi = maxOf(lo, Store.brEveryMax)
        return (lo..hi).random()
    }

    fun reset() { count = 0; target = roll(); done = {} }

    /** Əməliyyat sayğacı: gəzinti vaxtı çatıbsa true. */
    fun due(): Boolean {
        count++
        if (count >= target) { count = 0; target = roll(); return true }
        return false
    }

    private fun log(m: String) = DiagLog.log(svc.secName(), "[gəzinti] $m")
    private fun status(s: String) { Store.statusText = s; Store.version++ }
    private fun running() = Store.state == "running"
    private fun rnd(lo: Int, hi: Int): Int { val a = lo.coerceAtLeast(0); return (a..maxOf(a, hi)).random() }
    private fun now() = System.currentTimeMillis()
    private fun hh() = svc.resources.displayMetrics.heightPixels

    private fun later(ms: Long, r: () -> Unit) {
        svc.schedule(ms) {
            try { if (running()) r() } catch (e: Exception) {
                log("XƏTA: ${e.javaClass.simpleName}: ${e.message}")
                finishBrowse()
            }
        }
    }

    // ---------- başlatma / bitirmə ----------
    fun run(origin: String, done: () -> Unit) { cfg = storeCfg(); runCfg(origin, cfg, done) }

    fun runCfg(origin: String, c: BrCfg, done: () -> Unit) {
        cfg = c
        this.origin = origin
        this.done = done
        likedTotal = 0; storiesTotal = 0; followersTotal = 0
        seen.clear()
        val lo = cfg.durMin.coerceAtLeast(10)
        val hi = maxOf(lo, cfg.durMax)
        val sec = rnd(lo, hi)
        deadline = now() + sec * 1000L
        phases = ArrayList()
        if (cfg.stories) phases.add(P_STORIES)
        if (cfg.feed) phases.add(P_FEED)
        if (cfg.followers && origin != "story") phases.add(P_FOLLOWERS)
        phases.shuffle()
        log("başladı ($origin): ~$sec san, mərhələ=${phases.size}")
        if (phases.isEmpty()) { finishBrowse(); return }
        status("Təbii gəzinti başlayır (~$sec san)")
        later(800) { goHome(0) { nextPhase() } }
    }

    private fun finishBrowse() {
        val d = done
        done = {}
        lastLiked = likedTotal; lastStories = storiesTotal; lastFollowers = followersTotal
        log("bitdi: stori=$storiesTotal bəyənmə=$likedTotal izləyici storisi=$followersTotal")
        status("Gəzinti bitdi, işə qayıdılır")
        later(1200) { d() }
    }

    private fun nextPhase() {
        if (!running()) return
        if (phases.isEmpty() || now() > deadline + 20000L) { finishBrowse(); return }
        when (phases.removeAt(0)) {
            P_STORIES -> storiesPhase()
            P_FEED -> feedPhase()
            else -> followersPhase()
        }
    }

    // ---------- ana səhifəyə keç ----------
    private fun onFeed(root: AccessibilityNodeInfo): Boolean = Screen.ordered(root).any {
        val d = Screen.norm(it.contentDescription)
        d == "instagram home feed" || d == "reels tray container"
    }

    private fun goHome(tries: Int, then: () -> Unit) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null) {
            if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
            if (onFeed(root)) { then(); return }
        }
        if (tries >= 8) {
            if (root != null) DiagLog.setNamed(svc.secName(), "gezinti-ana-yox", Screen.dump(root))
            log("ana səhifə açılmadı, gəzinti atlandı")
            finishBrowse()
            return
        }
        if (root != null) {
            val tab = st.homeTab(root)
            if (tab != null && tries % 3 != 2) { if (tries % 2 == 0) svc.tapAt(tab) else svc.clickNode(tab) }
            else svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }
        if (tries == 6) {
            val li = svc.packageManager.getLaunchIntentForPackage("com.instagram.android")
            if (li != null) { li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); svc.startActivity(li) }
        }
        later(1800) { goHome(tries + 1, then) }
    }

    private fun blockedTop(root: AccessibilityNodeInfo): Boolean {
        val r = Rect()
        for (n in Screen.ordered(root)) {
            val t = n.text?.toString(); val d = n.contentDescription?.toString()
            if (!Rules.hasBlockedScript(t) && !Rules.hasBlockedScript(d)) continue
            n.getBoundsInScreen(r)
            if (r.top < hh() * 0.22) return true
        }
        return false
    }

    // ---------- 1) ana səhifə stori halqasından storilərə baxış ----------
    private var framesLeft = 0

    private fun storiesPhase() {
        framesLeft = rnd(cfg.stMin, cfg.stMax)
        status("Gəzinti: storilərə baxılır")
        ringFind(0)
    }

    /** Stori halqası görünmürsə (lent aşağı sürüşüb) əvvəlcə lentin başına qayıdıb yenidən axtarır. */
    private fun ringFind(tries: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        val ring = if (root != null) st.trayRing(root) else null
        if (ring != null) {
            if (tries > 0) log("stori halqası tapıldı (cəhd ${tries + 1})")
            svc.tapAt(ring)
            later(3500) { storyOpen(0) }
            return
        }
        if (tries >= 3) {
            if (root != null) DiagLog.setNamed(svc.secName(), "stori-halqa-yox", Screen.dump(root))
            log("yeni stori halqası yoxdur"); nextPhase(); return
        }
        svc.swipeFrac(0.30f, 0.85f, 350)
        later(1400) { svc.swipeFrac(0.30f, 0.85f, 350); later(1600) { ringFind(tries + 1) } }
    }

    private fun storyOpen(tries: Int) {
        val root = svc.rootInActiveWindow
        if (root != null && svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (root != null && st.hasViewStoryBtn(root)) {
            Screen.ordered(root).firstOrNull {
                val t = Screen.norm(it.text); val d = Screen.norm(it.contentDescription)
                t == "view story" || d == "view story" || t == "storiyə bax"
            }?.let { svc.tapAt(it) }
            later(2200) { storyOpen(tries + 1) }
            return
        }
        if (root != null && st.inViewer(root)) { storyFrame(0); return }
        if (tries < 2) { later(1800) { storyOpen(tries + 1) }; return }
        log("stori açılmadı")
        if (root != null) DiagLog.setNamed(svc.secName(), "gezinti-stori-yox", Screen.dump(root))
        exitStories(0)
    }

    private fun storyFrame(viewed: Int) {
        val root = svc.rootInActiveWindow
        if (root == null || !st.inViewer(root)) { exitStories(0); return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        storiesTotal++
        Limits.hit("swatch")
        val blocked = blockedTop(root)
        val wait = rnd(cfg.frameMin.coerceAtLeast(1), cfg.frameMax.coerceAtLeast(1)) * 1000L
        val wantLike = cfg.like && !blocked && !Limits.full("slike") && Math.random() * 100 < cfg.prob
        status("Gəzinti: stori ${viewed + 1}/$framesLeft")
        later(wait / 2) {
            if (wantLike) {
                val r2 = svc.rootInActiveWindow
                if (r2 != null) {
                    val (heart, already) = st.findHeart(r2)
                    if (heart != null && !already) { svc.tapAt(heart); likedTotal++; Limits.hit("slike"); log("stori bəyənildi") }
                }
            }
            later(wait - wait / 2) {
                if (viewed + 1 >= framesLeft || now() > deadline + 20000L) exitStories(0)
                else { svc.tapFraction(0.90f, 0.45f); later(2000) { storyFrame(viewed + 1) } }
            }
        }
    }

    private fun exitStories(n: Int) {
        val root = svc.rootInActiveWindow
        if (root != null && st.inViewer(root) && n < 4) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            later(1500) { exitStories(n + 1) }
            return
        }
        later(800) { nextPhase() }
    }

    // ---------- 2) lentdə sürüşdürmə + post/video/reels bəyənmə ----------
    private var likesLeft = 0

    private fun feedPhase() {
        likesLeft = if (cfg.like) rnd(cfg.lkMin, cfg.lkMax) else 0
        status("Gəzinti: lent")
        feedStep(0)
    }

    private fun feedHeart(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val r = Rect()
        val hearts = Screen.ordered(root).filter {
            Screen.norm(it.contentDescription) == "like" && it.isVisibleToUser
        }.sortedBy { val b = Rect(); it.getBoundsInScreen(b); b.top }
        for (n in hearts) {
            n.getBoundsInScreen(r)
            if (r.width() < 30 || r.height() < 30 || r.centerY() < hh() * 0.16 || r.centerY() > hh() * 0.88) continue
            val media = st.feedMedia(root, n) ?: continue
            val key = media.substringBefore(",").trim()
            if (!seen.add(key)) continue
            val dl = media.lowercase(Locale.ROOT)
            if (st.feedAdWords.any { dl.contains(it) }) continue
            if (st.feedBlocked(root, n, media)) { log("qadağan yazı, post keçildi"); continue }
            log("post bəyənilir: $key")
            return n
        }
        return null
    }

    private fun feedStep(scrolls: Int) {
        val root = svc.rootInActiveWindow
        if (root == null) { later(1500) { feedStep(scrolls) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        val more = phases.isNotEmpty()
        val timeUp = now() >= deadline
        if (scrolls >= 40 || (timeUp && (more || likesLeft <= 0)) ||
            (likesLeft <= 0 && scrolls >= 3 && more) || (more && scrolls >= 14)) {
            nextPhase(); return
        }
        if (timeUp && !more && scrolls >= 3 && likesLeft <= 0) { nextPhase(); return }
        if (likesLeft > 0 && !Limits.full("plike") && Math.random() * 100 < cfg.prob) {
            val heart = feedHeart(root)
            if (heart != null) {
                val hr = Rect(); heart.getBoundsInScreen(hr)
                val y = hr.centerY()
                svc.tapAt(heart)
                likesLeft--; likedTotal++; Limits.hit("plike")
                status("Gəzinti: lentdə bəyənmə")
                later(1800L + rnd(0, 1200)) { feedComment(y) { feedScroll(scrolls) } }
                return
            }
        }
        feedScroll(scrolls)
    }

    private fun feedComment(y: Int, next: () -> Unit) {
        if (!cfg.comment || StoryStore.cmList().isEmpty()) { next(); return }
        val root = svc.rootInActiveWindow
        if (root == null) { next(); return }
        val r = Rect()
        val anchor = Screen.ordered(root).firstOrNull {
            val d = Screen.norm(it.contentDescription)
            if (d != "unlike" && d != "liked") false else { it.getBoundsInScreen(r); Math.abs(r.centerY() - y) < 260 }
        }
        val btn = svc.commentWriter.commentButtonNear(root, anchor)
        svc.commentWriter.write(btn) { ok -> log(if (ok) "şərh yazıldı" else "şərh yazılmadı"); later(900) { next() } }
    }

    private fun feedScroll(scrolls: Int) {
        svc.swipeFrac(0.78f, 0.30f, 450 + rnd(0, 250).toLong())
        later(rnd(2500, 5500).toLong()) { feedStep(scrolls + 1) }
    }

    // ---------- 3) izləyicilərimin storiləri ----------
    private var fCands: List<String> = emptyList()

    private fun followersPhase() {
        status("Gəzinti: izləyicilərin storiləri")
        val root = svc.rootInActiveWindow
        val tab = root?.let { r ->
            val r2 = Rect()
            Screen.ordered(r).firstOrNull {
                val d = Screen.norm(it.contentDescription)
                if (d != "profile" && d != "profil") false else { it.getBoundsInScreen(r2); r2.top > hh() * 0.85 }
            }
        }
        if (tab == null) { log("profil tabı tapılmadı"); nextPhase(); return }
        svc.tapAt(tab)
        later(3000) { followersOpen(0) }
    }

    private fun followersOpen(tries: Int) {
        val root = svc.rootInActiveWindow
        val n = root?.let { st.followersNode(it) }
        if (n == null) {
            if (tries < 2) { later(2000) { followersOpen(tries + 1) }; return }
            log("izləyicilər düyməsi tapılmadı")
            if (root != null) DiagLog.setNamed(svc.secName(), "gezinti-profil", Screen.dump(root))
            nextPhase(); return
        }
        svc.tapAt(n)
        later(3500) { followersRead(0) }
    }

    private fun followersRead(tries: Int) {
        val root = svc.rootInActiveWindow
        if (root == null) { later(1500) { followersRead(tries) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        val u = Screen.users(root, hh())
        val cands = u.withStory.filter { !Rules.hasBlockedScript(it) }.distinct()
        if (cands.isNotEmpty()) {
            val k = rnd(cfg.folMin.coerceAtLeast(1), cfg.folMax.coerceAtLeast(1))
            fCands = cands.shuffled().take(k)
            log("izləyici storisi: ${fCands.joinToString(",") { "@$it" }}")
            engageNext(0)
            return
        }
        if (tries < 3) {
            if (tries == 0) DiagLog.setNamed(svc.secName(), "gezinti-izleyiciler", Screen.dump(root))
            svc.swipeFrac(0.80f, 0.30f, 500)
            later(2200) { followersRead(tries + 1) }
            return
        }
        log("izləyicilər arasında stori tapılmadı")
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        later(1500) { nextPhase() }
    }

    private fun engageNext(i: Int) {
        if (!running()) return
        if (i >= fCands.size || now() > deadline + 60000L) { later(800) { nextPhase() }; return }
        val name = fCands[i]
        status("Gəzinti: @$name storisi")
        val w = rnd(cfg.frameMin.coerceAtLeast(1), cfg.frameMax.coerceAtLeast(1))
        st.engageUser(name, true, false, false, false, cfg.like, w) {
            followersTotal++
            later(1500) { engageNext(i + 1) }
        }
    }
}
