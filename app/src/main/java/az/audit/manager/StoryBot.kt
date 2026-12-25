package az.audit.manager

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import java.util.Locale
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Stori bölməsinin mühərriki (Follow bölməsindən ayrıdır, eyni Giriş xidmətindən istifadə edir).
 *
 * Mənbələr:
 *  - "following"  : ana səhifədəki stori halqasından başlayıb izlədiklərinizin storilərinə ardıcıl baxır
 *  - "competitor" : rəqibin izləyici siyahısını skan edib storisi olanlara baxır
 *  - "post"       : postu bəyənənləri skan edib storisi olanlara baxır
 */
class StoryBot(private val svc: FollowService) {

    private val sec = "story"

    private val navWords = setOf(
        "home", "search and explore", "reels", "profile",
        "ana səhifə", "axtarış və kəşf", "главная", "ana sayfa"
    )
    private val listTitles = setOf("likes", "followers", "bəyənmələr", "bəyənənlər", "izləyicilər")
    private val likeWords = setOf("like", "bəyən", "bəyənmək", "beğen", "нравится")
    private val likedWords = setOf("unlike", "liked", "bəyənilib", "beğenildi")
    private val sendWords = setOf("send", "göndər", "отправить", "gönder")
    private val followersWords = setOf("followers", "izləyicilər", "подписчики", "takipçi")
    private val adWords = setOf("sponsored", "sponsorlu", "реклама")
    private val skipOwner = setOf(
        "sponsored", "live", "close", "more", "mute", "unmute", "now", "just now",
        "paused", "edited", "story", "your story", "follow", "following"
    )
    private val timeRe = Regex("^\\d+\\s?(s|m|h|d|w|sec|min|hr|san|dəq|saat|gün)?$")
    private val headerRe = Regex("[a-z0-9._]+['’]s\\s+story")
    private var confirmTries = 0
    private val tabRe = Regex("^[\\d.,]+\\s?[km]?\\s+(followers|following|mutual|izləyici.*|izlədiyi.*)$")
    private val privWords = listOf("this account is private", "bu hesab gizlidir", "hesab gizlidir", "this account is private.")
    private val postsRe = Regex("^[\\d.,]+\\s?[km]?\\s?posts$")

    /** Profil səhifəsi (stori bitib/yoxdur, Instagram profilə qayıdıb). */
    private fun isProfileScreen(root: AccessibilityNodeInfo): Boolean {
        var posts = false; var foll = false
        for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
            if (t == "posts" || postsRe.matches(d)) posts = true
            if (t == "followers" || t == "following") foll = true
        }
        return posts && foll
    }

    /** Daimi qayda: Ərəb/Fars, Kiril (Rus) və Erməni yazısı. [topFrac] — yalnız ekranın yuxarı hissəsi (profil başlığı). */
    private fun blockedScreen(root: AccessibilityNodeInfo, topFrac: Double = 1.0): Boolean {
        val hh = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        for (n in Screen.ordered(root)) {
            val t = n.text?.toString(); val d = n.contentDescription?.toString()
            if (!Rules.hasBlockedScript(t) && !Rules.hasBlockedScript(d)) continue
            n.getBoundsInScreen(r)
            if (r.top < hh * topFrac) return true
        }
        return false
    }

    private fun isPrivateScreen(root: AccessibilityNodeInfo): Boolean =
        Screen.ordered(root).any { n -> val t = Screen.norm(n.text); privWords.any { t.startsWith(it) } }

    private fun isUnlike(s: String) =
        s.startsWith("unlike") || s.startsWith("liked") || s == "bəyənilib" || s == "beğenildi" ||
            s.startsWith("bəyənmə") && s.contains("ləğv")

    private fun isLike(s: String) =
        !isUnlike(s) && (s == "like" || s.startsWith("like story") || s == "bəyən" || s == "bəyənmək" ||
            s.startsWith("bəyən ") || s == "beğen" || s == "нравится")

    private fun dumpAs(root: AccessibilityNodeInfo?, name: String) {
        if (root != null) DiagLog.setNamed(sec, name, Screen.dump(root))
    }

    private var single = false
    private var queue = ArrayList<String>()
    private val inQueue = HashSet<String>()
    private val seenAll = HashSet<String>()
    private var skipName: String? = null
    private var qIndex = 0
    private var current: String? = null
    private var likedUser = 0
    private var commentedUser = 0
    private var framesUser = 0
    private var framesRun = 0
    private var started = 0
    private var usersDone = 0
    private var commentsRun = 0
    private var mismatch = 0
    private var emptyFrames = 0
    private var likeFails = 0
    private var likeOff = false
    private var lastPhrase = ""
    private var frameStart = 0L
    private var resumer: () -> Unit = {}

    // ---------- ümumi ----------
    private var likeBoth = false
    private var likeCommentsPhase = false
    private var likePostPath = ""
    private var postNote = ""
    private var followCb: ((List<String>) -> Unit)? = null
    private fun running() = Store.state == "running" && (Store.mode == "story" || (Store.mode == "follow" && followCb != null))

    fun resetFollow() { followCb = null }

    /** FOLLOW bölməsi üçün: postun şərhlərini açıb yazanların adlarını toplayır, sonda [cb] çağırır. */
    fun collectCommentersForFollow(path: String, cb: (List<String>) -> Unit): Boolean {
        queue = ArrayList(); inQueue.clear(); seenAll.clear(); qIndex = 0
        expansions = 0; likedKeys.clear(); expandIgnore.clear(); lastExpandKey = ""; expandRepeat = 0
        followCb = cb
        Store.statusText = "Post açılır (şərh yazanlar)"
        Store.version++
        if (!svc.viewUri("https://www.instagram.com/$path/")) { followCb = null; return false }
        later(7000) { openComments(0) }
        return true
    }
    private fun log(m: String) = DiagLog.log(sec, m)
    private fun dump(root: AccessibilityNodeInfo) = DiagLog.setDump(sec, Screen.dump(root))

    private fun later(ms: Long, r: () -> Unit) {
        resumer = r
        svc.schedule(ms) { guard(r) }
    }

    private fun guard(r: () -> Unit) {
        try {
            r()
        } catch (e: Exception) {
            log("XƏTA: ${e.javaClass.simpleName}: ${e.message}")
            svc.finish("Xəta: ${e.javaClass.simpleName}. Diaqnostika düyməsinə basıb faylı göndərin.")
        }
    }

    private fun actionFail(msg: String, root: AccessibilityNodeInfo?, name: String = "problem") {
        StoryStore.actionFails++
        StoryStore.version++
        log("PROBLEM: $msg")
        if (root != null) { dump(root); dumpAs(root, name) }
    }

    private fun finishRun(msg: String) {
        StoryStore.save()
        log("BİTDİ: $msg")
        svc.finish(msg)
    }

    // ---------- başlatma ----------
    fun start(): String? {
        val src = StoryStore.source
        var compName: String? = null
        var postPath: String? = null
        if (src == "competitor") {
            compName = FileParser.normalize(StoryStore.competitor)
                ?: return "Rəqib istifadəçi adını düzgün yazın (məs: nike)"
        } else if (src == "post" || src == "comments") {
            postPath = svc.parsePostPath(StoryStore.postLink)
                ?: return "Post linki tanınmadı. Nümunə: instagram.com/p/XXXXXXX/"
        }
        if (StoryStore.doComment && StoryStore.phrases().isEmpty()) {
            return "Şərh yazmaq üçün ən azı bir söz və ya cümlə daxil edin"
        }

        likeBoth = StoryStore.likeMode && StoryStore.lkSrc == "both"
        likeCommentsPhase = StoryStore.likeMode && StoryStore.lkSrc == "comments"
        likePostPath = postPath ?: ""
        postNote = ""
        single = src != "following"
        queue = ArrayList()
        inQueue.clear()
        seenAll.clear()
        qIndex = 0
        current = null
        likedUser = 0; commentedUser = 0; framesUser = 0
        framesRun = 0; started = 0; usersDone = 0; commentsRun = 0
        mismatch = 0; emptyFrames = 0; likeFails = 0; likeOff = false; ringTaps = 0; confirmTries = 0
        seeMoreTaps = 0; suggestedOnly = 0; moreFail = 0; lastMoreSeen = 0; afterTapDump = false
        expansions = 0; likedKeys.clear(); StoryStore.commentLikesTried = 0; StoryStore.commentLikesOk = 0; expandIgnore.clear(); lastExpandKey = ""; expandRepeat = 0
        lastPhrase = ""
        followCb = null
        engageCb = null
        StoryStore.actionFails = 0
        skipName = compName

        Store.mode = "story"
        Store.state = "running"
        Store.statusText = "Başlayır"
        Store.version++
        log(
            "START mənbə=$src maxUsers=${StoryStore.maxUsers} like=${StoryStore.doLike}/${StoryStore.likesPer} " +
                "şərh=${StoryStore.doComment}/${StoryStore.commentsPer} baxış=${StoryStore.watchSec}s"
        )

        if (src == "following") {
            if (!openHome()) { svc.finish("Instagram tətbiqi quraşdırılmayıb"); return null }
            Store.statusText = "Instagram açılır"
            later(5000) { trayStep(0) }
        } else if (src == "competitor") {
            if (!svc.viewUri("https://www.instagram.com/_u/$compName")) {
                svc.finish("Instagram tətbiqi quraşdırılmayıb"); return null
            }
            Store.statusText = "Rəqib profili açılır"
            later(7000) { openFollowers(0) }
        } else if (src == "feed") {
            feedKeys.clear(); feedLiked = 0
            if (!openHome()) { svc.finish("Instagram tətbiqi quraşdırılmayıb"); return null }
            Store.statusText = "Ana lent açılır"
            later(5000) { feedStep(0) }
        } else if (src == "comments") {
            Store.statusText = "Post açılır"
            if (!svc.viewUri("https://www.instagram.com/$postPath/")) {
                svc.finish("Instagram tətbiqi quraşdırılmayıb"); return null
            }
            later(7000) { openComments(0) }
        } else {
            Store.statusText = "Post açılır"
            val ok = svc.beginLikersList(postPath!!) { guard { collectStories(0, 0) } }
            if (!ok) svc.finish("Instagram tətbiqi quraşdırılmayıb")
        }
        return null
    }

    fun resume() {
        log("DAVAM edildi")
        val r = resumer
        svc.schedule(600) { guard(r) }
    }

    private fun openHome(): Boolean {
        val li = svc.packageManager.getLaunchIntentForPackage("com.instagram.android") ?: return false
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        svc.startActivity(li)
        return true
    }

    // ---------- mənbə 1: izlədiklərim (ana səhifə stori halqası) ----------
    private fun trayStep(tries: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null && svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (root != null) {
            if (inViewer(root) || hasViewStoryBtn(root)) { log("stori artıq açıqdır"); act(); return }
            val ring = trayRing(root)
            if (ring != null) {
                log("halqa basıldı (cəhd ${tries + 1}): ${Screen.norm(ring.contentDescription)}")
                dumpAs(root, "tray")
                if (tries % 2 == 0) svc.tapAt(ring) else svc.clickNode(ring)
                later(3500) { afterRing(0, ring) }
                return
            }
            if (tries == 1) homeTab(root)?.let { svc.clickNode(it) }
            if (tries == 3) svc.swipeDown()
        }
        if (tries >= 6) {
            if (root != null) dump(root)
            svc.finish("Ana səhifədə yeni stori halqası tapılmadı (və ya hamısına baxılıb). Diaqnostika düyməsinə basıb faylı göndərin.")
            return
        }
        Store.statusText = "Stori halqası axtarılır (${tries + 1}/6)"
        Store.version++
        later(2500) { trayStep(tries + 1) }
    }

    private var ringTaps = 0

    private fun afterRing(tries: Int, ring: AccessibilityNodeInfo? = null) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null && inViewer(root)) { act(); return }
        if (root != null && hasViewStoryBtn(root)) { act(); return }
        if (tries < 2) { later(1800) { afterRing(tries + 1, ring) }; return }
        ringTaps++
        if (ringTaps < 3) {
            // ikinci cəhd: başqa üsulla (klik əmri) və ya yenidən axtar
            if (root != null) {
                val again = trayRing(root)
                if (again != null) {
                    if (ringTaps % 2 == 0) svc.clickNode(again) else svc.tapAt(again)
                    log("halqa təkrar basıldı ($ringTaps)")
                    later(3500) { afterRing(0, again) }
                    return
                }
            }
        }
        if (root != null) { dump(root); dumpAs(root, "tray-fail") }
        svc.finish("Stori açılmadı. Diaqnostika düyməsinə basıb faylı göndərin.")
    }

    internal fun homeTab(root: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        Screen.ordered(root).firstOrNull {
            val d = Screen.norm(it.contentDescription)
            d == "home" || d == "ana səhifə" || d == "главная"
        }

    private val ringIdxRe = Regex("(\\d+)\\s+of\\s+(\\d+)")

    /**
     * Ana səhifə stori sırası: 1-ci halqa sizin öz storinizdir (indeks 0), ondan sonrakılar izlədiklərinizdir.
     * Birinci baxılmamış (unseen) başqa halqa seçilir.
     */
    internal fun trayRing(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val h = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        class C(val n: AccessibilityNodeInfo, val idx: Int, val left: Int, val unseen: Boolean)
        val cs = ArrayList<C>()
        val seenNames = HashSet<String>()
        for (n in Screen.ordered(root)) {
            val d = Screen.norm(n.contentDescription)
            if (d.isEmpty() || !(d.contains("story") || d.contains("hekayə"))) continue
            if (d.startsWith("your story") || d.contains("add to story") || d.contains("create story")) continue
            n.getBoundsInScreen(r)
            if (r.top > h * 0.30 || r.width() <= 0 || r.bottom <= 0) continue
            if (!n.isClickable) continue
            val m = ringIdxRe.find(d)
            val idx = m?.groupValues?.get(1)?.toIntOrNull() ?: -1
            val unseen = d.contains("unseen") || d.contains("not seen") || d.contains("new story")
            if (!seenNames.add(d)) continue
            cs.add(C(n, idx, r.left, unseen))
        }
        if (cs.isEmpty()) return null
        cs.sortBy { it.left }
        val withIdx = cs.filter { it.idx >= 0 }
        if (withIdx.isNotEmpty()) {
            // idx 0 = öz storiniz, atlanır
            return withIdx.filter { it.idx >= 1 && it.unseen }.minByOrNull { it.idx }?.n
        }
        // indeks oxunmursa: soldan 2-ci halqa (1-ci öz storiniz)
        return cs.drop(1).firstOrNull { it.unseen }?.n
    }

    // ---------- mənbə 2: rəqibin izləyiciləri ----------
    private fun isListScreen(root: AccessibilityNodeInfo): Boolean {
        val u = Screen.users(root, svc.resources.displayMetrics.heightPixels)
        if (u.all.size < 3) return false
        if (!u.textOnly) return Screen.findEditText(root) != null || u.withStory.isNotEmpty()
        // yalnız mətn əsasında: profil səhifəsi olmamalıdır
        val ns = Screen.ordered(root)
        val profile = ns.any { Screen.norm(it.text) in setOf("posts", "paylaşımlar") }
        return !profile && (Screen.findEditText(root) != null ||
            ns.any { Screen.norm(it.text) in listTitles || tabRe.matches(Screen.norm(it.text)) })
    }

    private fun openFollowers(tries: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null && svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (root != null) {
            if (isListScreen(root)) { collectStories(0, 0); return }
            val n = followersNode(root)
            if (n != null) {
                log("izləyicilər düyməsi basıldı (cəhd ${tries + 1})")
                dumpAs(root, "profil")
                if (tries % 2 == 0) svc.tapAt(n) else svc.clickNode(n)
                later(3500) { afterFollowers(0) }
                return
            }
        }
        if (tries >= 5) {
            if (root != null) { dump(root); dumpAs(root, "profil-fail") }
            svc.finish("Rəqibin izləyici siyahısı açılmadı. Diaqnostika düyməsinə basıb faylı göndərin.")
            return
        }
        Store.statusText = "İzləyici siyahısı axtarılır (${tries + 1}/5)"
        Store.version++
        later(2500) { openFollowers(tries + 1) }
    }

    private fun afterFollowers(tries: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null && isListScreen(root)) { collectStories(0, 0); return }
        if (tries < 2) { later(2000) { afterFollowers(tries + 1) }; return }
        if (root != null) {
            // siyahı açıla bilər, amma tanınmaya bilər: ekranı yaz və yenə də toplamağa cəhd et
            dumpAs(root, "followers")
            val u = Screen.users(root, svc.resources.displayMetrics.heightPixels)
            if (u.all.size >= 2) { log("siyahı zəif tanındı (${u.all.size}), toplama davam edir"); collectStories(0, 0); return }
        }
        later(1500) { openFollowers(2) }
    }

    internal fun followersNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text)
            val d = Screen.norm(n.contentDescription)
            if (t in followersWords) return n
            if (d.isNotEmpty() && followersWords.any { d.endsWith(it) } && d.any { it.isDigit() }) return n
        }
        return null
    }

    // ---------- mənbə 4: postun şərh yazanları ----------
    private val commentWords = listOf("comment", "şərh")
    private val expandWords = listOf(
        "view replies", "view all replies", "more replies", "more reply", "view more comments",
        "load more comments", "cavablara bax", "cavabları göstər", "daha çox şərh"
    )

    private fun isCommentsScreen(root: AccessibilityNodeInfo): Boolean {
        val h = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        var replyBtn = false
        var addC = false
        var likeBtns = 0
        for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text); val hint = Screen.norm(n.hintText); val d = Screen.norm(n.contentDescription)
            if (t == "comments" || t == "şərhlər") {
                n.getBoundsInScreen(r)
                if (r.top < h * 0.45) return true
            }
            if (t == "no comments yet" || d == "no comments yet" || t.startsWith("start the conversation") ||
                hint.startsWith("start the conversation") || t == "hələ şərh yoxdur") return true
            if (t == "reply" || d == "reply" || d.contains("double tap to like comment")) replyBtn = true
            if (d.contains("tap to like comment") || d.contains("tap to unlike comment")) likeBtns++
            if (hint.startsWith("what do you think") || t.startsWith("what do you think")) addC = true
            if (hint.startsWith("add a comment") || t.startsWith("add a comment") || d.startsWith("add a comment")) addC = true
        }
        return (replyBtn && addC) || likeBtns >= 2
    }

    private fun commentsEmpty(root: AccessibilityNodeInfo): Boolean = Screen.ordered(root).any {
        val t = Screen.norm(it.text); val d = Screen.norm(it.contentDescription)
        t == "no comments yet" || d == "no comments yet" || t == "hələ şərh yoxdur"
    }

    private fun openComments(tries: Int) {
        if (!running()) return
        if (tries == 0) svc.sheetTries = 0
        val root = svc.rootInActiveWindow
        if (root != null && svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (root != null) {
            if (isCommentsScreen(root)) {
                log("şərh siyahısı açıq")
                if (svc.imeVisible()) closeKeyboard()
                later(1200) { collectComments(0, 0) }
                return
            }
            if (tries % 3 == 0) dumpAs(root, "post-open-$tries")
            if (tries == 0 || tries == 4) {
                val c = Screen.ordered(root).filter {
                    Screen.norm(it.text).contains("comment") || Screen.norm(it.contentDescription).contains("comment")
                }.take(6).joinToString(" | ") { "${Screen.norm(it.text)}/${Screen.norm(it.contentDescription)}" }
                log("post ekranında şərhlə bağlı elementlər: ${if (c.isEmpty()) "yoxdur" else c}")
            }
            val btn = commentButton(root)
            if (btn != null) {
                log("şərh düyməsi basılır (cəhd ${tries + 1})")
                if (tries % 2 == 0) svc.tapAt(btn) else svc.clickNode(btn)
                later(3000) { openComments(tries + 1) }
                return
            }
            if (tries == 2 || tries == 4) svc.swipeFrac(0.70f, 0.45f, 400)
        }
        if (tries >= 8) {
            if (root != null) { dump(root); dumpAs(root, "comments-fail") }
            val fcb = followCb
            if (fcb != null) { followCb = null; log("şərh siyahısı açılmadı, keçilir"); fcb(emptyList()); return }
            if (StoryStore.likeMode && queue.isNotEmpty() && root != null) {
                log("şərh siyahısı açılmadı, yalnız bəyənənlərlə davam edilir")
                beginUsers(root); return
            }
            svc.finish("Şərh siyahısı açılmadı. Diaqnostika düyməsinə basıb faylı göndərin. Şərhləri özünüz açıb da START basa bilərsiniz.")
            return
        }
        Store.statusText = "Şərh siyahısı açılır (${tries + 1}/9)"
        Store.version++
        later(2500) { openComments(tries + 1) }
    }

    private fun commentButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val h = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bestScore = -1
        for (n in Screen.ordered(root)) {
            val d = Screen.norm(n.contentDescription); val t = Screen.norm(n.text)
            val hit = (d.contains("comment") && !d.contains("like") && !d.startsWith("add a comment") && !d.startsWith("hide")) ||
                d == "şərh" || d.startsWith("şərh") ||
                (t.startsWith("view all ") && t.contains("comment")) || (t.startsWith("view ") && t.endsWith(" comments")) ||
                (t.startsWith("bütün ") && t.contains("şərh")) ||
                (t.startsWith("add a comment") && !n.isEditable) || (d.startsWith("add a comment") && !n.isEditable)
            if (!hit) continue
            n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0 || r.top < h * 0.10 || r.bottom > h) continue
            val score = (if (d == "comment") 4 else if (d.contains("comment")) 3 else if (t.startsWith("view")) 2 else 1) + (if (n.isClickable) 1 else 0)
            if (score > bestScore) { bestScore = score; best = n }
        }
        return best
    }

    private var expansions = 0
    private val likedKeys = HashSet<String>()

    private fun randomDelayMs(): Long {
        val lo = StoryStore.minDelay.coerceAtLeast(2)
        val hi = StoryStore.maxDelay.coerceAtLeast(lo)
        return (lo + Math.random() * (hi - lo)).toLong() * 1000L
    }
    private val expandIgnore = HashSet<String>()
    private var lastExpandKey = ""
    private var expandRepeat = 0

    private fun collectComments(scrolls: Int, noNew: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root == null) { later(2000) { collectComments(scrolls, noNew) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (scrolls == 0 && svc.expandSheet(root)) { later(1600) { collectComments(0, noNew) }; return }
        val hh = svc.resources.displayMetrics.heightPixels
        val u = Screen.commentUsers(root, hh)
        if (scrolls == 0 || scrolls == 3) dumpAs(root, "comments-$scrolls")
        if (scrolls == 0) { dump(root); log("şərhdə istifadəçi: ${u.all.size}, storisi olan: ${u.withStory.size}") }

        var freshAll = 0
        for (n in u.all) if (seenAll.add(n)) freshAll++
        for (n in (if (StoryStore.likeMode) u.all else u.withStory)) {
            if (n in inQueue || StoryStore.isDone(n)) continue
            inQueue.add(n); queue.add(n)
        }
        val target = if (StoryStore.maxUsers > 0) StoryStore.maxUsers + 5 else 300
        val fTarget = if (Store.limitCount > 0) Store.limitCount * (if (Store.gender != "all") 5 else if (!Store.allowOpen || !Store.allowPrivate) 3 else 2) + 10 else 500
        Store.statusText = "Şərh yazanlar: ${seenAll.size}, storisi olan: ${queue.size} (sürüşmə: $scrolls)"
        Store.version++

        // cavabları / əlavə şərhləri açırıq
        if (expansions < 80) {
            val r = Rect()
            for (n in Screen.ordered(root)) {
                val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
                val w = expandWords.firstOrNull { t.startsWith(it) || d.startsWith(it) || (t.startsWith("view ") && t.contains("repl")) }
                if (w == null && !(t.startsWith("view ") && t.contains("repl"))) continue
                n.getBoundsInScreen(r)
                if (r.width() <= 0 || r.height() < 20 || r.centerY() < hh * 0.22 || r.centerY() > hh * 0.88) continue
                val key = "$t@${r.top / 50}"
                if (key in expandIgnore) continue
                if (key == lastExpandKey) { expandRepeat++; if (expandRepeat >= 2) { expandIgnore.add(key); continue } }
                else { lastExpandKey = key; expandRepeat = 0 }
                expansions++
                log("açılır: $t")
                if (expansions == 1) dumpAs(root, "comments-more")
                svc.tapAt(n)
                later(2000) { collectComments(scrolls + 1, 0) }
                return
            }
        }

        // şərhlərin ürəyinə basırıq (görünən, hələ bəyənilməmiş)
        val canLike = followCb == null && StoryStore.likeComments && StoryStore.commentLikesTried < StoryStore.commentLikesMax
        if (canLike) {
            val avs = Screen.commentAvatars(root, hh)
            val r = Rect()
            for (n in Screen.ordered(root)) {
                val d = Screen.norm(n.contentDescription)
                if (!d.contains("tap to like comment") || d.contains("unlike")) continue
                n.getBoundsInScreen(r)
                if (r.width() <= 0 || r.height() < 30 || r.centerY() < hh * 0.18 || r.centerY() > hh * 0.80) continue
                val near = avs.minByOrNull { Math.abs(it.second - r.centerY()) }
                val who = if (near != null && Math.abs(near.second - r.centerY()) < hh * 0.08) near.first else "?"
                val key = who + "|" + d
                if (key in likedKeys) continue
                likedKeys.add(key)
                val rowBlocked = Screen.ordered(root).any { x ->
                    if (x == n) return@any false
                    val b = Rect(); x.getBoundsInScreen(b)
                    Math.abs(b.centerY() - r.centerY()) < 230 &&
                        (Rules.hasBlockedScript(x.text?.toString()) || Rules.hasBlockedScript(x.contentDescription?.toString()) ||
                            Rules.isVerifiedLabel(x.text?.toString()) || Rules.isVerifiedLabel(x.contentDescription?.toString()))
                }
                if (rowBlocked) { log("qadağan olunmuş yazı, şərh keçildi: @$who"); continue }
                StoryStore.commentLikesTried++
                val y = r.centerY()
                svc.tapAt(n)
                log("şərh bəyənilir: @$who (${StoryStore.commentLikesTried}/${StoryStore.commentLikesMax})")
                Store.statusText = "Şərhlər bəyənilir: ${StoryStore.commentLikesOk}/${StoryStore.commentLikesMax}"
                Store.version++
                val gap = randomDelayMs()
                val before = d
                fun rowLike(rt: AccessibilityNodeInfo): AccessibilityNodeInfo? = Screen.ordered(rt).firstOrNull {
                    val dd = Screen.norm(it.contentDescription)
                    if (!(dd.contains("like comment") || dd.contains("unlike comment") || dd.startsWith("liked"))) false
                    else { val b = Rect(); it.getBoundsInScreen(b); Math.abs(b.centerY() - y) < 200 }
                }
                fun liked(): Boolean {
                    val rt = svc.rootInActiveWindow ?: return false
                    val dd = Screen.norm(rowLike(rt)?.contentDescription)
                    if (dd.contains("unlike comment") || dd.startsWith("liked")) return true
                    // Yeni Instagram: bəyənmədən sonra "N likes. Double tap to like comment…" və ya "Tap to like comment" itir
                    return dd.isNotEmpty() && dd != before
                }
                later(2200) {
                    if (liked()) {
                        StoryStore.commentLikesOk++; Limits.hit("cmlike"); StoryStore.version++; cmLikeFails = 0
                        later(gap) { collectComments(scrolls, 0) }
                    } else later(2200) {
                        if (liked()) { StoryStore.commentLikesOk++; Limits.hit("cmlike"); StoryStore.version++; cmLikeFails = 0 }
                        else {
                            actionFail("Şərh bəyənməsi təsdiqlənmədi (@$who)", svc.rootInActiveWindow, "comment-like-fail")
                            cmLikeFails++
                            if (cmLikeFails >= 4) {
                                // Instagram bəyənmələri qəbul etmir (limit): əbəs yerə davam etmirik
                                log("ardıcıl 4 şərh bəyənməsi alınmadı, şərh bəyənməsi dayandırıldı (Instagram limiti ola bilər)")
                                StoryStore.commentLikesTried = StoryStore.commentLikesMax
                            }
                        }
                        later(gap) { collectComments(scrolls, 0) }
                    }
                }
                return
            }
        }
        if (followCb == null && StoryStore.likeComments && !StoryStore.storiesAfter &&
            StoryStore.commentLikesTried >= StoryStore.commentLikesMax) {
            svc.finish("Bitdi: ${StoryStore.commentLikesOk}/${StoryStore.commentLikesTried} şərh bəyənildi")
            return
        }

        val emptyNow = commentsEmpty(root) && seenAll.isEmpty()
        if (emptyNow && scrolls == 0) log("postda şərh yoxdur")
        val stall = if (emptyNow) 99 else if (freshAll == 0) noNew + 1 else 0
        val fcb = followCb
        if (fcb != null) {
            if (seenAll.size >= fTarget || stall >= 4 || scrolls >= 250) {
                log("şərh toplama bitdi (follow): yazan=${seenAll.size}")
                followCb = null
                fcb(seenAll.toList())
                return
            }
        } else if (queue.size >= target || stall >= 4 || scrolls >= 250) {
            log("şərh toplama bitdi: yazan=${seenAll.size}, storisi olan=${queue.size}, bəyənilən şərh=${StoryStore.commentLikesOk}")
            if (StoryStore.likeComments && !StoryStore.storiesAfter) {
                svc.finish("Bitdi: ${StoryStore.commentLikesOk}/${StoryStore.commentLikesTried} şərh bəyənildi")
                return
            }
            beginUsers(root)
            return
        }
        svc.swipeFrac(0.75f, 0.42f, 450)
        later(2200) { collectComments(scrolls + 1, stall) }
    }

    // ---------- mənbə 2 və 3: siyahıdan storisi olanları topla ----------
    private fun collectStories(scrolls: Int, noNew: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root == null) { later(2000) { collectStories(scrolls, noNew) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (scrolls == 0 && svc.expandSheet(root)) { later(1600) { collectStories(0, noNew) }; return }
        // "Suggested for you" başlığından aşağısı izləyici deyil, təklif siyahısıdır: ora sayılmır
        val sugg = findByText(root, suggestedWords)
        val more = findByText(root, seeMoreWords)
        val limitY = if (sugg != null) { val b = Rect(); sugg.getBoundsInScreen(b); b.top } else Int.MAX_VALUE
        val u = Screen.users(root, svc.resources.displayMetrics.heightPixels, limitY)
        if (scrolls == 0) { dump(root); dumpAs(root, "list") }
        if (u.textOnly && scrolls == 0) log("siyahı mətn üzrə oxundu: yalnız stori halqası olanlar götürülür (halqalı: ${u.withStory.size})")


        var freshAll = 0
        for (n in u.all) if (seenAll.add(n)) freshAll++
        for (n in (if (StoryStore.likeMode) u.all else u.withStory)) {
            if (n == skipName || n in inQueue) continue
            if (StoryStore.isDone(n)) continue
            inQueue.add(n)
            queue.add(n)
        }
        var target = if (StoryStore.maxUsers > 0) StoryStore.maxUsers + 5 else 300
        if (StoryStore.likeMode && likeBoth && StoryStore.maxUsers > 0) target = StoryStore.maxUsers / 2 + 3
        Store.statusText = "Stori sahibləri toplanır: ${queue.size} (siyahıda: ${seenAll.size}, sürüşmə: $scrolls)"
        Store.version++

        val hh = svc.resources.displayMetrics.heightPixels
        if (more != null) {
            // "See more" görünən kimi dayanırıq: yaxşı görünən yerə gətirib basırıq, sonra davam edirik
            suggestedOnly = 0
            if (seenAll.size > lastMoreSeen) { moreFail = 0; lastMoreSeen = seenAll.size } else moreFail++
            if (moreFail >= 6) {
                log("\"See more\" basılır, amma siyahı artmır, bitdi sayılır")
                dumpAs(root, "see-more-fail")
                beginUsers(root)
                return
            }
            val b = Rect(); more.getBoundsInScreen(b)
            val cy = if (b.height() > 0) b.centerY() else b.top
            if (b.height() < 30 || cy < hh * 0.30f) {
                log("\"See more\" yuxarıda gizlidir, aşağı çəkilir")
                svc.swipeFrac(0.40f, 0.62f, 350)
                later(1500) { collectStories(scrolls + 1, 0) }
                return
            }
            if (cy > hh * 0.88f) {
                log("\"See more\" aşağıdadır, yuxarı çəkilir")
                svc.swipeFrac(0.70f, 0.55f, 350)
                later(1500) { collectStories(scrolls + 1, 0) }
                return
            }
            seeMoreTaps++
            log("\"See more\" basılır ($seeMoreTaps)")
            dumpAs(root, "see-more")
            var anc: AccessibilityNodeInfo? = more
            var k = 0
            while (anc != null && !anc.isClickable && k < 3) { anc = anc.parent; k++ }
            if (seeMoreTaps % 2 == 1) svc.tapAt(more) else svc.clickNode(anc ?: more)
            afterTapDump = true
            later(3200) { collectStories(scrolls + 1, 0) }
            return
        }
        if (afterTapDump) { afterTapDump = false; dumpAs(root, "see-more-sonra") }
        if (freshAll > 0) suggestedOnly = 0
        if (sugg != null || suggestedOnly > 0) {
            // Siyahının sonundayıq ("Suggested for you"). "See more" keçilmiş ola bilər:
            // başlığın ətrafında yuxarı-aşağı gəzib axtarırıq, tapmasaq bitirik.
            suggestedOnly++
            if (suggestedOnly == 1) dumpAs(root, "suggested-1")
            if (suggestedOnly > 8) {
                log("\"Suggested for you\" ətrafı axtarıldı, \"See more\" yoxdur: siyahı bitdi")
                dumpAs(root, "suggested")
                beginUsers(root)
                return
            }
            when {
                sugg == null -> { log("başlıq görünmür, geri qayıdılır ($suggestedOnly/8)"); svc.swipeFrac(0.68f, 0.42f, 350) }
                suggestedOnly % 3 == 0 -> { log("\"See more\" axtarılır: aşağı ($suggestedOnly/8)"); svc.swipeFrac(0.66f, 0.46f, 350) }
                else -> { log("\"See more\" axtarılır: yuxarı ($suggestedOnly/8)"); svc.swipeFrac(0.38f, 0.58f, 350) }
            }
            later(1600) { collectStories(scrolls + 1, 0) }
            return
        }

        val stall = if (freshAll == 0) noNew + 1 else 0
        if (queue.size >= target || stall >= 3 || scrolls >= 400) {
            log("toplama bitdi: storisi olan=${queue.size}, siyahıda=${seenAll.size}")
            if (StoryStore.likeMode && likeBoth && !likeCommentsPhase && likePostPath.isNotEmpty()) {
                likeCommentsPhase = true
                log("bəyənənlər toplandı (${queue.size}), şərh yazanlara keçilir")
                Store.statusText = "Şərh yazanlar toplanır"
                Store.version++
                if (svc.viewUri("https://www.instagram.com/$likePostPath/")) { later(7000) { openComments(0) }; return }
            }
            beginUsers(root)
            return
        }
        svc.swipeUp()
        later(2800) { collectStories(scrolls + 1, stall) }
    }

    private val suggestedWords = listOf("suggested for you", "sizin üçün təklif", "рекомендации для вас", "sana önerilenler")
    private val seeMoreWords = listOf("see more", "daha çox", "показать ещё", "daha fazla")
    private var seeMoreTaps = 0
    private var moreFail = 0
    private var afterTapDump = false
    private var lastMoreSeen = 0
    private var suggestedOnly = 0

    private fun findByText(root: AccessibilityNodeInfo, words: List<String>): AccessibilityNodeInfo? {
        val h = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
            if (words.any { t == it || d == it || (t.startsWith(it) && t.length <= it.length + 3) }) {
                n.getBoundsInScreen(r)
                if (r.width() > 0 && r.top >= h * 0.10 && r.top < h * 0.97) return n
            }
        }
        return null
    }

    private fun beginUsers(root: AccessibilityNodeInfo) {
        if (queue.isEmpty()) {
            dump(root)
            if (StoryStore.likeMode && commentsEmpty(root)) { svc.finish("Postda şərh yoxdur, bəyənən də toplanmadı"); return }
            svc.finish("Storisi olan istifadəçi tapılmadı. Diaqnostika düyməsinə basıb faylı göndərin.")
            return
        }
        StoryStore.addAll(queue)
        Store.statusText = "${queue.size} stori sahibi tapıldı, baxış başlayır"
        Store.version++
        later(2000) { nextUser() }
    }

    private fun nextUser() {
        if (!running()) return
        if (StoryStore.maxUsers > 0 && usersDone >= StoryStore.maxUsers) {
            finishRun("Seçilmiş say tamamlandı"); return
        }
        if (limitStop()) { finishRun(Limits.msg(limitKey())); return }
        if (qIndex >= queue.size) { finishRun("Siyahı bitdi"); return }
        val name = queue[qIndex++]
        beginUser(name)
        emptyFrames = 0
        mismatch = 0
        confirmTries = 0
        postNote = ""
        if (StoryStore.likeMode && !StoryStore.lkStories) {
            if (!svc.viewUri("https://www.instagram.com/_u/$name")) {
                svc.finish("Instagram tətbiqi quraşdırılmayıb"); return
            }
            later(5500) { likePostStep(0) }
            return
        }
        if (!svc.viewUri("https://www.instagram.com/stories/$name/")) {
            svc.finish("Instagram tətbiqi quraşdırılmayıb"); return
        }
        later(5000) { firstFrame(0) }
    }

    private fun firstFrame(tries: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null && svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (root != null && (inViewer(root) || hasViewStoryBtn(root))) {
            if (blockedScreen(root)) {
                log("@$current: qadağan olunmuş yazı, keçilir")
                svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                if (current != null) finalizeUser(StoryStore.SKIP, "Qadağan olunmuş yazı")
                later(1200) { afterUser() }
                return
            }
            if (Rules.verifiedAbove(root, (svc.resources.displayMetrics.heightPixels * 0.22).toInt())) {
                log("@$current: təsdiqlənmiş hesab, keçilir")
                svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                if (current != null) finalizeUser(StoryStore.SKIP, "Təsdiqlənmiş hesab")
                later(1200) { afterUser() }
                return
            }
            act(); return
        }
        if (root != null && isProfileScreen(root)) {
            if (blockedScreen(root, 0.40)) {
                log("@$current: qadağan olunmuş yazı, keçilir")
                if (current != null) finalizeUser(StoryStore.SKIP, "Qadağan olunmuş yazı")
                afterUser(); return
            }
            if (Rules.verifiedAbove(root, (svc.resources.displayMetrics.heightPixels * 0.45).toInt())) {
                log("@$current: təsdiqlənmiş hesab, keçilir")
                if (current != null) finalizeUser(StoryStore.SKIP, "Təsdiqlənmiş hesab")
                afterUser(); return
            }
            val priv = isPrivateScreen(root)
            log("@$current: ${if (priv) "gizli hesab" else "aktiv stori yoxdur"}, keçilir")
            dumpAs(root, if (priv) "gizli-hesab" else "stori-yoxdur")
            if (StoryStore.likeMode && !priv) { postNote = "stori yoxdur"; likePostStep(0); return }
            if (current != null) finalizeUser(StoryStore.SKIP, if (priv) "Gizli hesab" else "Stori yoxdur")
            afterUser()
            return
        }
        if (tries < 3) { later(2200) { firstFrame(tries + 1) }; return }
        if (root != null) { dump(root); dumpAs(root, "stori-acilmadi") }
        log("@$current üçün stori açılmadı")
        endSingleUser()
    }

    // ---------- stori izləmə dövrü ----------
    private fun beginUser(name: String) {
        current = name
        likedUser = 0
        commentedUser = 0
        framesUser = 0
        started++
        StoryStore.ensure(name)
        if (!StoryStore.eng) FollowGate.offer(name)
        Store.statusText = "Stori: @$name ($started)"
        Store.version++
        log("istifadəçi başladı: @$name")
    }

    private fun finalizeUser(status: Int, note: String? = null) {
        val name = current ?: return
        val t = StoryStore.ensure(name)
        val text = note ?: "baxılan ${t.seen}, bəyənmə ${t.liked}, şərh ${t.commented}"
        StoryStore.finish(name, status, text)
        if (status == StoryStore.DONE) usersDone++
        if (status == StoryStore.DONE && single && !StoryStore.eng && !StoryStore.likeMode && StoryStore.stpOn) postChainName = name
        log("istifadəçi bitdi: @$name — $text")
        current = null
    }

    private fun endSingleUser() {
        if (StoryStore.likeMode && current != null) {
            postNote = if (framesUser == 0) "stori yoxdur" else "stori: baxılan $framesUser, bəyənmə $likedUser"
            likePostStep(0)
            return
        }
        if (current != null) {
            if (framesUser == 0) finalizeUser(StoryStore.SKIP, "Stori açılmadı / yoxdur")
            else finalizeUser(StoryStore.DONE)
        }
        afterUser()
    }

    // ---------- LIKE tabı: ana lentdəki postları (foto, video, reels) bəyənmək ----------
    private val feedKeys = HashSet<String>()
    private var feedLiked = 0
    private val mediaRe = Regex("(photo|video|reel|carousel|post)")
    internal val feedAdWords = listOf("sponsored", "sponsorlu", "реклама", "reklam")

    private fun feedStep(tries: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null && svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        val onFeed = root != null && Screen.ordered(root).any {
            val d = Screen.norm(it.contentDescription)
            d == "instagram home feed" || d == "reels tray container"
        }
        if (!onFeed) {
            if (tries >= 6) {
                if (root != null) dumpAs(root, "lent-acilmadi")
                svc.finish("Ana lent açılmadı. Diaqnostika düyməsinə basıb faylı göndərin."); return
            }
            if (root != null) homeTab(root)?.let { if (tries % 2 == 0) svc.tapAt(it) else svc.clickNode(it) }
            if (tries == 3) openHome()
            later(2500) { feedStep(tries + 1) }
            return
        }
        log("ana lent açıq")
        feedLoop(0, 0)
    }

    internal fun feedMedia(root: AccessibilityNodeInfo, heart: AccessibilityNodeInfo): String? {
        val hr = Rect(); heart.getBoundsInScreen(hr)
        val r = Rect()
        var best: String? = null
        var bestGap = Int.MAX_VALUE
        for (n in Screen.ordered(root)) {
            val d = n.contentDescription?.toString() ?: continue
            val dl = d.lowercase(Locale.ROOT)
            if (!dl.contains(" by ") || !mediaRe.containsMatchIn(dl)) continue
            if (!(dl.contains(" likes") || dl.contains(" like,") || dl.contains(" comment"))) continue
            n.getBoundsInScreen(r)
            val gap = hr.centerY() - r.bottom
            if (gap < -60 || gap > 320) continue
            if (gap < bestGap) { bestGap = gap; best = d }
        }
        return best
    }

    /** Postun sahibi/şəkli/açıqlaması Ərəb-Fars, Kiril və ya Erməni yazısıdırmı. */
    internal fun feedBlocked(root: AccessibilityNodeInfo, heart: AccessibilityNodeInfo, media: String): Boolean {
        if (Rules.hasBlockedScript(media)) return true
        val hr = Rect(); heart.getBoundsInScreen(hr)
        val r = Rect()
        var headerGap = Int.MAX_VALUE
        var header: String? = null
        var headerTop = Int.MIN_VALUE
        for (n in Screen.ordered(root)) {
            val d = n.contentDescription?.toString() ?: continue
            val t = n.text?.toString()
            n.getBoundsInScreen(r)
            if (d.contains(" posted ") && r.bottom <= hr.top) {
                val gap = hr.top - r.bottom
                if (gap < headerGap) { headerGap = gap; header = d; headerTop = r.top }
            }
            if (n.className?.toString()?.endsWith("IgTextLayoutView") == true && r.top >= hr.bottom - 20 && r.top <= hr.bottom + 450) {
                if (Rules.hasBlockedScript(t) || Rules.hasBlockedScript(d)) return true
            }
        }
        if (Rules.hasBlockedScript(header)) return true
        // daimi qayda: təsdiqlənmiş (mavi qalıq) hesab və sponsorlu/reklam post
        for (n in Screen.ordered(root)) {
            val t = n.text?.toString(); val d = n.contentDescription?.toString()
            n.getBoundsInScreen(r)
            if (r.width() <= 0) continue
            if (headerTop != Int.MIN_VALUE && Math.abs(r.top - headerTop) < 220 &&
                (Rules.isVerifiedLabel(t) || Rules.isVerifiedLabel(d))) { log("təsdiqlənmiş hesab, post keçildi"); return true }
            if ((Rules.isSponsoredLabel(t) || Rules.isSponsoredLabel(d)) && r.top >= hr.top - 1700 && r.top <= hr.bottom + 250) {
                log("sponsorlu post keçildi"); return true
            }
        }
        return false
    }

    private fun feedLoop(scrolls: Int, stall: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root == null) { later(2000) { feedLoop(scrolls, stall) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (scrolls == 0) { dump(root); dumpAs(root, "lent-0") }
        if (StoryStore.maxUsers > 0 && feedLiked >= StoryStore.maxUsers) {
            finishRun("Seçilmiş say tamamlandı: $feedLiked post bəyənildi"); return
        }
        val hh = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        var added = 0
        val hearts = Screen.ordered(root).filter {
            val d = Screen.norm(it.contentDescription)
            (d == "like" || d == "liked") && it.isVisibleToUser
        }.sortedBy { val b = Rect(); it.getBoundsInScreen(b); b.top }
        for (n in hearts) {
            n.getBoundsInScreen(r)
            if (r.width() < 30 || r.height() < 30 || r.centerY() < hh * 0.16 || r.centerY() > hh * 0.88) continue
            val media = feedMedia(root, n)
            if (media == null) continue
            val key = media.substringBefore(",").trim()
            if (key in feedKeys) continue
            feedKeys.add(key); added++
            val dl = media.lowercase(Locale.ROOT)
            if (feedAdWords.any { dl.contains(it) }) { log("reklam post keçildi"); continue }
            if (feedBlocked(root, n, media)) { log("qadağan olunmuş yazı, post keçildi: $key"); continue }
            if (!typeAllowed(typeOf(media))) { log("növ seçilməyib, keçildi: $key"); continue }
            if (Screen.norm(n.contentDescription) == "liked") { log("artıq bəyənilib: $key"); continue }
            val y = r.centerY()
            svc.tapAt(n)
            log("post bəyənilir: $key")
            Store.statusText = "Lent: $feedLiked bəyənmə"
            Store.version++
            later(2000) { feedVerify(y, key, 0, false, scrolls) }
            return
        }
        if (added == 0) {
            if (stall >= 8 || scrolls >= 400) {
                finishRun("Lent bitdi: $feedLiked post bəyənildi"); return
            }
        }
        svc.swipeFrac(0.80f, 0.32f, 550)
        later(2200) { feedLoop(scrolls + 1, if (added == 0) stall + 1 else 0) }
    }

    private fun feedVerify(y: Int, key: String, n: Int, retried: Boolean, scrolls: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        val r = Rect()
        val liked = root != null && Screen.ordered(root).any {
            val d = Screen.norm(it.contentDescription)
            if (d != "liked") false else { it.getBoundsInScreen(r); Math.abs(r.centerY() - y) < 220 }
        }
        if (liked) {
            feedLiked++
            Limits.hit("plike")
            StoryStore.lkPostLiked++; StoryStore.lkUsers++
            StoryStore.version++
            log("post bəyənildi ($feedLiked): $key")
            commentOnOpenPost(y) { later(randomDelayMs()) { feedLoop(scrolls, 0) } }
            return
        }
        if (n < 2) { later(1500) { feedVerify(y, key, n + 1, retried, scrolls) }; return }
        if (!retried && root != null) {
            val h = Screen.ordered(root).firstOrNull {
                val d = Screen.norm(it.contentDescription)
                if (d != "like") false else { it.getBoundsInScreen(r); Math.abs(r.centerY() - y) < 220 }
            }
            if (h != null) { log("lent like toxunuşu çatmayıb, bir dəfə təkrar"); svc.tapAt(h); later(2500) { feedVerify(y, key, 0, true, scrolls) }; return }
        }
        actionFail("Lent like təsdiqlənmədi: $key", root, "lent-like-fail")
        StoryStore.lkFails++
        later(randomDelayMs()) { feedLoop(scrolls, 0) }
    }

    // ---------- LIKE tabı: profilin ən yeni postunu bəyənmək ----------
    private val tileRe = Regex("row (\\d+), column (\\d+)")

    /** "photo" | "video" | "reel" */
    private fun typeOf(desc: String): String {
        val dl = desc.lowercase(Locale.ROOT)
        return when {
            dl.contains("reel by") || dl.startsWith("reel") -> "reel"
            dl.contains("video by") || dl.startsWith("video") -> "video"
            else -> "photo"
        }
    }

    private fun typeAllowed(t: String): Boolean = when (t) {
        "reel" -> StoryStore.lkReel
        "video" -> StoryStore.lkVideo
        else -> StoryStore.lkPhoto
    }

    private fun finishLikeUser(status: Int, note: String) {
        if (current == null) { afterUser(); return }
        StoryStore.lkUsers++
        if (status == StoryStore.FAIL) StoryStore.lkFails++
        finalizeUser(status, note)
        afterUser()
    }

    private fun likePostStep(tries: Int) {
        if (!running()) return
        if (!StoryStore.lkPosts) { finishLikeUser(StoryStore.DONE, postNote); return }
        val root = svc.rootInActiveWindow
        if (root != null && svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (root == null) { if (tries < 4) later(1500) { likePostStep(tries + 1) } else finishLikeUser(StoryStore.SKIP, "$postNote; profil açılmadı"); return }
        if (confirmView(root) == 1) { later(2000) { likePostStep(tries) }; return }
        if (!isProfileScreen(root)) {
            if (tries >= 6) {
                dumpAs(root, "profil-acilmadi")
                finishLikeUser(StoryStore.SKIP, "$postNote; profil açılmadı"); return
            }
            if (tries < 2) { svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); later(1800) { likePostStep(tries + 1) } }
            else if (tries == 2) {
                if (current != null) svc.viewUri("https://www.instagram.com/_u/$current")
                later(5000) { likePostStep(tries + 1) }
            } else later(2000) { likePostStep(tries + 1) }
            return
        }
        if (blockedScreen(root, 0.40)) {
            log("@$current: qadağan olunmuş yazı, keçilir")
            finishLikeUser(StoryStore.SKIP, "Qadağan olunmuş yazı"); return
        }
        if (Rules.verifiedAbove(root, (svc.resources.displayMetrics.heightPixels * 0.45).toInt())) {
            log("@$current: təsdiqlənmiş hesab, keçilir")
            finishLikeUser(StoryStore.SKIP, "Təsdiqlənmiş hesab"); return
        }
        if (isPrivateScreen(root)) {
            finishLikeUser(StoryStore.SKIP, "Gizli hesab"); return
        }
        val rb0 = Rect(); root.getBoundsInScreen(rb0)
        val tiles = Screen.ordered(root).mapNotNull { n ->
            val d = Screen.norm(n.contentDescription)
            val m = tileRe.find(d) ?: return@mapNotNull null
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.width() <= 50 || r.height() <= 50) return@mapNotNull null
            Triple(m.groupValues[1].toInt() * 10 + m.groupValues[2].toInt(), n, d)
        }.sortedBy { it.first }
        val tile = tiles.firstOrNull { typeAllowed(typeOf(it.third)) }?.second
        if (tile == null && tiles.isNotEmpty() && tries >= 1) {
            log("@$current: görünən postlar seçilmiş növdə deyil")
            finishLikeUser(StoryStore.SKIP, "$postNote; seçilmiş növdə post yoxdur"); return
        }
        if (tile == null) {
            if (tries < 10) {
                if (tries == 2 || tries == 5) dumpAs(root, "profil-grid-yox")
                if (tries % 2 == 1) svc.swipeFrac(0.72f, 0.45f, 400)
                later(1800) { likePostStep(tries + 1) }
            } else finishLikeUser(StoryStore.SKIP, "$postNote; post yoxdur")
            return
        }
        if (tries == 0) dumpAs(root, "post-grid")
        log("@$current: ilk post açılır")
        val r = Rect(); tile.getBoundsInScreen(r)
        val hh = svc.resources.displayMetrics.heightPixels
        if (r.centerY() > hh * 0.93f) { svc.swipeFrac(0.72f, 0.5f, 400); later(1500) { likePostStep(tries + 1) }; return }
        if (tries % 2 == 0) svc.tapAt(tile) else svc.clickNode(tile)
        later(3500) { postLikeFind(0) }
    }

    /** Bəyənilmiş postun altına (seçilibsə) şərh yazır; [y] verilərsə lentdəki həmin sətir. */
    private fun commentOnOpenPost(y: Int = -1, next: () -> Unit) {
        commentOnOpenPost0(y) {
            if (!running() || !StoryStore.likeMode || StoryStore.eng || !StoryStore.lkCmLike || Feat.locked("cmlike") || Limits.full("cmlike")) next()
            else svc.tagBot.likeCommentsHere(StoryStore.lkCmLikes, y) { later(900) { next() } }
        }
    }

    private fun commentOnOpenPost0(y: Int = -1, next: () -> Unit) {
        if (!running() || !StoryStore.commentPosts || StoryStore.cmList().isEmpty() || Feat.locked("comment") || Limits.full("comment")) { next(); return }
        val root = svc.rootInActiveWindow
        if (root == null) { next(); return }
        val r = Rect()
        val anchor = Screen.ordered(root).firstOrNull {
            val d = Screen.norm(it.contentDescription)
            if (d != "unlike" && d != "liked") false
            else { it.getBoundsInScreen(r); y < 0 || Math.abs(r.centerY() - y) < 260 }
        }
        val btn = svc.commentWriter.commentButtonNear(root, anchor)
        svc.commentWriter.write(btn) { ok -> log(if (ok) "şərh yazıldı" else "şərh yazılmadı"); later(900) { next() } }
    }

    private fun postHeart(root: AccessibilityNodeInfo): Pair<AccessibilityNodeInfo?, Boolean> {
        val rb = Rect(); root.getBoundsInScreen(rb)
        val hh = maxOf(rb.bottom, svc.resources.displayMetrics.heightPixels)
        val r = Rect()
        var liked = false
        var heart: AccessibilityNodeInfo? = null
        for (n in Screen.ordered(root)) {
            val d = Screen.norm(n.contentDescription)
            if (d == "unlike" || d == "liked") { liked = true; continue }
            if (d != "like") continue
            n.getBoundsInScreen(r)
            if (r.width() < 30 || r.height() < 30 || r.centerY() < hh * 0.08 || r.centerY() > hh * 0.995) continue
            if (heart == null) heart = n
        }
        return Pair(heart, liked)
    }

    private fun postLikeFind(tries: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root == null) { if (tries < 4) later(1500) { postLikeFind(tries + 1) } else finishLikeUser(StoryStore.FAIL, "$postNote; post açılmadı"); return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (tries == 0) dumpAs(root, "post-acildi")
        if (Feat.locked("like") || Limits.full("plike")) { finishLikeUser(StoryStore.SKIP, "$postNote; bəyənmə funksiyası kilidlidir və ya limiti doludur"); return }
        val (heart, liked) = postHeart(root)
        if (liked) {
            log("@$current: ilk post artıq bəyənilib")
            finishLikeUser(StoryStore.DONE, "$postNote; post: artıq bəyənilib"); return
        }
        if (heart == null) {
            if (tries < 4) { later(1500) { postLikeFind(tries + 1) }; return }
            actionFail("Post like düyməsi tapılmadı", root, "post-like-yox")
            finishLikeUser(StoryStore.FAIL, "$postNote; post like düyməsi tapılmadı"); return
        }
        svc.tapAt(heart)
        later(2200) { postLikeVerify(0, false) }
    }

    private fun postLikeVerify(n: Int, retried: Boolean) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        val liked = root != null && postHeart(root).second
        if (liked) {
            StoryStore.lkPostLiked++
            Limits.hit("plike")
            StoryStore.version++
            log("@$current: post bəyənildi")
            commentOnOpenPost { finishLikeUser(StoryStore.DONE, "$postNote; post bəyənildi") }; return
        }
        if (n < 2) { later(1500) { postLikeVerify(n + 1, retried) }; return }
        if (!retried) {
            log("post like toxunuşu çatmayıb, bir dəfə təkrar")
            val h = if (root != null) postHeart(root).first else null
            if (h != null) svc.tapAt(h)
            later(2500) { postLikeVerify(0, true) }
            return
        }
        actionFail("Post like təsdiqlənmədi (@$current)", root, "post-like-fail")
        finishLikeUser(StoryStore.FAIL, "$postNote; post like təsdiqlənmədi")
    }

    // ---------- MESAJ tabı: mesaj göndərilən şəxsin storisinə baxıb / postunu bəyənmək ----------
    private var engageCb: (() -> Unit)? = null
    private var engPrevMode = "send"

    /** Tək istifadəçi üçün stori baxışı + post bəyənməsi (LIKE tabının mexanizmi, seçimlər müvəqqəti). */
    fun engageUser(
        name: String, stories: Boolean, photo: Boolean, video: Boolean, reel: Boolean,
        likeStory: Boolean = true, watch: Int = 0, comment: Boolean = false, storyComment: Boolean = false, cb: () -> Unit
    ) {
        engageCb = cb
        engPrevMode = Store.mode
        StoryStore.engStories = stories; StoryStore.engPhoto = photo; StoryStore.engVideo = video; StoryStore.engReel = reel
        StoryStore.engLikeStory = likeStory; StoryStore.engWatch = watch; StoryStore.engComment = comment; StoryStore.engStoryCmt = storyComment
        StoryStore.eng = true
        StoryStore.likeMode = true
        queue = arrayListOf(name)
        inQueue.clear(); inQueue.add(name); seenAll.clear()
        qIndex = 0; current = null; single = true
        likeBoth = false; likeCommentsPhase = false; likePostPath = ""; postNote = ""
        likedUser = 0; commentedUser = 0; framesUser = 0
        framesRun = 0; started = 0; usersDone = 0; commentsRun = 0
        mismatch = 0; emptyFrames = 0; likeFails = 0; likeOff = false; ringTaps = 0; confirmTries = 0
        lastPhrase = ""; followCb = null; skipName = null
        StoryStore.actionFails = 0
        Store.mode = "story"
        log("mesaj sonrası: @$name üçün stori=$stories foto=$photo video=$video reels=$reel")
        later(800) { nextUser() }
    }

    private fun endEngage() {
        val cb = engageCb ?: return
        engageCb = null
        StoryStore.eng = false
        StoryStore.likeMode = false
        StoryStore.engLikeStory = true; StoryStore.engWatch = 0; StoryStore.engComment = false; StoryStore.engStoryCmt = false
        Store.mode = engPrevMode
        cb()
    }

    private var postChainName: String? = null

    /** Story tabı: stori bitən istifadəçinin 1-ci postunu bəyən / şərh yaz (əsas dövrün vəziyyəti saxlanılıb bərpa olunur). */
    private fun runPostChain(name: String, cb: () -> Unit) {
        val sQueue = ArrayList(queue); val sIn = HashSet(inQueue); val sSeen = HashSet(seenAll)
        val sIdx = qIndex; val sSkip = skipName; val sSingle = single
        val sLiked = likedUser; val sCom = commentedUser; val sFr = framesUser; val sFrRun = framesRun
        val sStarted = started; val sDone = usersDone; val sCmRun = commentsRun
        val sMis = mismatch; val sEmpty = emptyFrames; val sLF = likeFails; val sLO = likeOff
        val sPhrase = lastPhrase; val sRes = resumer; val sFails = StoryStore.actionFails
        val sConf = confirmTries; val sRing = ringTaps
        val cmOk = StoryStore.stpComment && StoryStore.cmList().isNotEmpty() && !Feat.locked("comment") && !Limits.full("comment")
        log("1-ci post: @$name (foto=${StoryStore.stpPhoto} video=${StoryStore.stpVideo} reels=${StoryStore.stpReel} şərh=$cmOk)")
        engageUser(name, false, StoryStore.stpPhoto, StoryStore.stpVideo, StoryStore.stpReel, false, 0, comment = cmOk) {
            queue = sQueue; inQueue.clear(); inQueue.addAll(sIn); seenAll.clear(); seenAll.addAll(sSeen)
            qIndex = sIdx; skipName = sSkip; single = sSingle; current = null
            likedUser = sLiked; commentedUser = sCom; framesUser = sFr; framesRun = sFrRun
            started = sStarted; usersDone = sDone; commentsRun = sCmRun
            mismatch = sMis; emptyFrames = sEmpty; likeFails = sLF; likeOff = sLO
            lastPhrase = sPhrase; resumer = sRes; StoryStore.actionFails = sFails
            confirmTries = sConf; ringTaps = sRing
            likeBoth = false; likeCommentsPhase = false; likePostPath = ""; postNote = ""; followCb = null
            Store.mode = "story"
            cb()
        }
    }

    private fun afterUser() {
        if (!running()) return
        if (engageCb != null) { endEngage(); return }
        val pn = postChainName
        if (pn != null) {
            postChainName = null
            if (StoryStore.stpOn && !Feat.locked("like") && !Limits.full("plike")) { runPostChain(pn) { afterUser() }; return }
        }
        val lo = StoryStore.minDelay.coerceAtLeast(2)
        val hi = maxOf(lo, StoryStore.maxDelay)
        val d = (lo..hi).random()
        Store.statusText = "Növbəti istifadəçi: $d san"
        Store.version++
        later(d * 1000L) { svc.followGate(if (StoryStore.likeMode) "like" else "story") { _ -> svc.browseGate("story") { nextUser() } } }
    }

    private fun act() {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root == null) { later(1500) { act() }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }

        val cv = confirmView(root)
        if (cv == 1) { later(2200) { act() }; return }
        if (cv == 2) {
            log("\"View story\" təsdiqi alınmadı, @$current keçilir")
            dumpAs(root, "interstitial")
            if (single) { endSingleUser() } else { exitViewer(); later(1500) { act() } }
            return
        }
        if (!inViewer(root) && single && isProfileScreen(root)) {
            log("stori bitdi, profilə qayıdıldı")
            endSingleUser()
            return
        }
        if (!inViewer(root)) {
            emptyFrames++
            val loading = loadingViewer(root)
            val limit = if (loading) 6 else 4
            log("stori ekranı görünmür ($emptyFrames/$limit)")
            if (emptyFrames == 1) dumpAs(root, "viewer-yox")
            if (emptyFrames >= limit) { viewerClosed(root); return }
            later(1800) { act() }
            return
        }
        emptyFrames = 0
        confirmTries = 0
        frameStart = System.currentTimeMillis()
        framesRun++
        if (framesRun <= 3) { dump(root); if (framesRun == 1) dumpAs(root, "viewer") }

        val cap = if (StoryStore.maxUsers > 0) StoryStore.maxUsers * 15 else 800
        if (framesRun > cap) {
            exitViewer()
            finalizeUser(StoryStore.DONE)
            finishRun("Təhlükəsizlik üçün çərçivə limiti doldu")
            return
        }

        val owner = currentOwner(root)
        if (single) {
            if (owner != null && owner != current) {
                mismatch++
                if (mismatch >= 2) {
                    log("başqa istifadəçinin storisi ($owner), çıxılır")
                    exitViewer()
                    endSingleUser()
                    return
                }
            } else {
                mismatch = 0
            }
        } else if (current == null || (owner != null && owner != current)) {
            if (current != null) finalizeUser(StoryStore.DONE)
            if (StoryStore.maxUsers > 0 && started >= StoryStore.maxUsers) {
                exitViewer()
                finishRun("Seçilmiş say tamamlandı")
                return
            }
            if (limitStop()) { exitViewer(); finishRun(Limits.msg(limitKey())); return }
            beginUser(owner ?: "(naməlum)")
        }

        framesUser++
        Limits.hit("swatch")
        StoryStore.bump(current, "seen")
        if (framesRun % 5 == 0) StoryStore.save()

        if (single && framesUser > 40) {
            log("çox stori ($framesUser), çıxılır")
            exitViewer()
            endSingleUser()
            return
        }
        if (isAd(root)) {
            log("reklam stori keçildi")
            advance()
            return
        }
        if (Rules.verifiedAbove(root, (svc.resources.displayMetrics.heightPixels * 0.22).toInt())) {
            log("təsdiqlənmiş hesab, stori keçildi")
            if (single) {
                exitViewer()
                if (current != null) finalizeUser(StoryStore.SKIP, "Təsdiqlənmiş hesab")
                later(1200) { afterUser() }
            } else advance()
            return
        }
        likeStep { commentStep { watchStep { advance() } } }
    }

    private fun viewerClosed(root: AccessibilityNodeInfo) {
        dump(root)
        if (single) {
            endSingleUser()
        } else {
            if (current != null) finalizeUser(StoryStore.DONE)
            finishRun(if (usersDone > 0) "Stori bitdi (baxılan istifadəçi: $usersDone)" else "Stori açılmadı. Diaqnostika düyməsinə basıb faylı göndərin.")
        }
    }

    private fun advance() {
        if (!running()) return
        svc.tapFraction(0.90f, 0.45f)
        later(2200) { act() }
    }

    private fun watchStep(next: () -> Unit) {
        if (!running()) return
        val base = StoryStore.watchSec.coerceAtLeast(1) * 1000L
        val elapsed = System.currentTimeMillis() - frameStart
        val ms = (base - elapsed + (0..1200).random()).coerceAtLeast(400L)
        later(ms) { next() }
    }

    private fun exitViewer() {
        closeKeyboard()
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    private fun closeKeyboard() {
        if (svc.imeVisible()) svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    // ---------- bəyənmə ----------
    internal fun findHeart(root: AccessibilityNodeInfo): Pair<AccessibilityNodeInfo?, Boolean> {
        val h = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        var heart: AccessibilityNodeInfo? = null
        var heartTop = -1
        var already = false
        for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text)
            val d = Screen.norm(n.contentDescription)
            n.getBoundsInScreen(r)
            if (r.top < h * 0.60 || r.width() <= 0) continue
            if (isUnlike(t) || isUnlike(d)) already = true
            if ((isLike(t) || isLike(d)) && r.top > heartTop) { heart = n; heartTop = r.top }
        }
        return Pair(heart, already)
    }

    private fun limitKey() = if (StoryStore.likeMode) "plike" else "swatch"
    /** Ana işin limiti dolubsa true (Story tabında stori izləmə, Like tabında post bəyənmə). */
    private fun limitStop(): Boolean {
        if (StoryStore.eng) return false
        val k = limitKey()
        if (!Limits.full(k)) return false
        Limits.report(k)
        return true
    }

    private var likeAttempt = 0
    private var cmLikeFails = 0

    private fun likeStep(next: () -> Unit) {
        if (!running()) return
        if (!StoryStore.doLike || likeOff || likedUser >= StoryStore.likesPer || Feat.locked("like") || Limits.full("slike")) { next(); return }
        val root = svc.rootInActiveWindow
        if (root == null) { next(); return }
        val (heart, already) = findHeart(root)
        if (already) {
            likedUser++
            log("stori artıq bəyənilib")
            next()
            return
        }
        if (heart == null && !inViewer(root)) { log("stori bitib, like yoxlanmadı"); next(); return }
        if (heart == null) {
            actionFail("Ürək (like) düyməsi tapılmadı", root, "like-fail")
            likedUser = StoryStore.likesPer
            likeFails++
            if (likeFails >= 3) { likeOff = true; log("like söndürüldü (3 dəfə tapılmadı)") }
            next()
            return
        }
        likeAttempt = 0
        svc.tapAt(heart)
        later(1300) { verifyLike(next) }
    }

    private fun verifyLike(next: () -> Unit) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        var ok = false
        var heartNow: AccessibilityNodeInfo? = null
        if (root != null) {
            val (h, already) = findHeart(root)
            ok = already
            heartNow = h
        }
        if (!ok && likeAttempt < 2) {
            // gözləyib yenidən yoxlayırıq (tez təkrar basma bəyənməni geri çəkir)
            likeAttempt++
            later(1200) { verifyLike(next) }
            return
        }
        if (!ok && likeAttempt == 2 && heartNow != null) {
            // 3.7 san sonra da "Like Story" dəyişməyibsə, toxunuş çatmayıb: bir dəfə təkrar
            likeAttempt++
            log("like toxunuşu çatmayıb, bir dəfə təkrar")
            svc.tapAt(heartNow)
            later(1800) { verifyLike(next) }
            return
        }
        likedUser++
        if (!ok && root != null && !inViewer(root)) { log("stori bitib, like yoxlanmadı"); next(); return }
        // Düymə adı dəyişməyibsə də (bəzi versiyalarda), ürək artıq yoxdursa say
        if (ok) {
            StoryStore.bump(current, "like")
            Limits.hit("slike")
            likeFails = 0
            log("stori bəyənildi")
        } else {
            actionFail("Like təsdiqlənmədi (düymənin adı dəyişmədi)", root, "like-fail")
            likeFails++
            if (likeFails >= 3) { likeOff = true; log("like söndürüldü (3 dəfə təsdiqlənmədi)") }
        }
        next()
    }

    // ---------- şərh (stori sahibinə cavab) ----------
    private fun commentStep(next: () -> Unit) {
        if (!running()) return
        val phrases = StoryStore.phrases()
        if (!StoryStore.doComment || phrases.isEmpty() || Feat.locked("comment") || Limits.full("comment") ||
            commentedUser >= StoryStore.commentsPer || commentsRun >= StoryStore.maxCommentsRun
        ) { next(); return }
        val root = svc.rootInActiveWindow
        if (root == null) { next(); return }
        val comp = findComposer(root)
        if (comp == null) {
            actionFail("Şərh (mesaj) sahəsi tapılmadı", root, "comment-fail")
            commentedUser = StoryStore.commentsPer
            next()
            return
        }
        var phrase = phrases.random()
        if (phrases.size > 1 && phrase == lastPhrase) phrase = phrases.filter { it != lastPhrase }.random()
        lastPhrase = phrase
        svc.tapAt(comp)
        later(1800) { typeComment(phrase, next, 0, comp) }
    }

    private fun findInput(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        Screen.findEditText(root)?.let { return it }
        try {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { if (it.isEditable) return it }
        } catch (e: Exception) { }
        for (n in Screen.ordered(root)) if (n.isEditable) return n
        return null
    }

    private fun typeComment(phrase: String, next: () -> Unit, tries: Int, comp: AccessibilityNodeInfo) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        val et = root?.let { findInput(it) }
        if (et == null) {
            if (tries == 0) {
                if (root != null) dumpAs(root, "comment-open")
                try { comp.refresh() } catch (e: Exception) { }
                svc.clickNode(comp)
                later(1600) { typeComment(phrase, next, 1, comp) }
                return
            }
            if (tries == 1) { later(1200) { typeComment(phrase, next, 2, comp) }; return }
            actionFail("Şərh yazı sahəsi açılmadı", root, "comment-fail")
            commentedUser = StoryStore.commentsPer
            bailComment(next)
            return
        }
        et.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, phrase)
        var ok = et.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!ok) {
            try {
                val cm = svc.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("c", phrase))
                ok = et.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            } catch (e: Exception) { }
        }
        if (!ok) {
            actionFail("Mətn yazıla bilmədi", root, "comment-fail")
            commentedUser = StoryStore.commentsPer
            bailComment(next)
            return
        }
        later(1100) { sendComment(phrase, next, 0) }
    }

    private fun sendComment(phrase: String, next: () -> Unit, attempt: Int = 0) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        val et = root?.let { findInput(it) }
        if (et == null) {
            // sahə yoxdur: göndərilib, ya da klaviatura bağlanıb (qaralama yoxlanır)
            later(300) { verifySend(phrase, next, attempt) }
            return
        }
        if (attempt == 0) dumpAs(root, "comment-typed")
        var did = false
        when (attempt) {
            0 -> {
                val send = findSend(root, et)
                if (send != null) { log("Göndər düyməsi tapıldı"); svc.tapAt(send); did = true }
            }
            1 -> {
                val rb = rowButton(root, et)
                if (rb != null) { log("sətirdəki sağ düymə basılır"); svc.tapAt(rb); did = true }
            }
            2 -> {
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    did = et.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    log("klaviatura Enter: $did")
                }
            }
            3 -> {
                val r = Rect(); et.getBoundsInScreen(r)
                val dm = svc.resources.displayMetrics
                svc.tapFraction((r.right - 60f) / dm.widthPixels, r.centerY().toFloat() / dm.heightPixels)
                log("sahənin sağ kənarına toxunuldu")
                did = true
            }
        }
        later(if (did) 1800L else 200L) { verifySend(phrase, next, attempt) }
    }

    /** Yazılan mətn hələ ekranda (sahədə və ya qaralama kimi) qalıbsa, göndərilməyib. */
    private fun draftLeft(root: AccessibilityNodeInfo?, phrase: String): Boolean {
        if (root == null) return false
        val p = Screen.norm(phrase)
        return Screen.ordered(root).any {
            val t = Screen.norm(it.text)
            t.isNotEmpty() && t == p
        }
    }

    private fun verifySend(phrase: String, next: () -> Unit, attempt: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        val et = root?.let { findInput(it) }
        if (!draftLeft(root, phrase)) { verifyComment(phrase, next); return }
        if (attempt < 3) {
            if (et == null && root != null) {
                // klaviatura bağlanıb, amma mətn göndərilməyib: sahəni yenidən açırıq
                log("mətn göndərilməyib (qaralama qalıb), sahə yenidən açılır")
                findComposer(root)?.let { svc.tapAt(it) }
                later(1800) { sendComment(phrase, next, attempt + 1) }
            } else {
                sendComment(phrase, next, attempt + 1)
            }
            return
        }
        actionFail("Göndər düyməsi tapılmadı / mesaj göndərilmədi", root, "comment-fail")
        clearInput(et)
        commentedUser = StoryStore.commentsPer
        bailComment(next)
    }

    private fun verifyComment(phrase: String, next: () -> Unit) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        commentedUser++
        commentsRun++
        Limits.hit("comment")
        StoryStore.bump(current, "comment")
        log("şərh göndərildi: $phrase")
        if (root != null && svc.imeVisible()) closeKeyboard()
        later(1200) { next() }
    }

    /** Şərh alınmayanda: klaviatura/pəncərə açıq qalıbsa bağla, stori ekranına qayıt, sonra davam et. */
    private fun bailComment(next: () -> Unit) {
        closeKeyboard()
        later(900) {
            val r = svc.rootInActiveWindow
            if (r != null && !inViewer(r) && !isProfileScreen(r) &&
                (findInput(r) != null || isCommentsScreen(r))
            ) {
                svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                log("şərh pəncərəsi bağlandı")
            }
            later(900) { next() }
        }
    }

    private fun clearInput(et: AccessibilityNodeInfo?) {
        if (et == null) return
        val a = Bundle()
        a.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
        et.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a)
    }

    /** Yazı sahəsi ilə eyni sətirdə, ondan sağda olan ən sağ kiçik klik edilən element. */
    private fun rowButton(root: AccessibilityNodeInfo, et: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val er = Rect(); et.getBoundsInScreen(er)
        val w = svc.resources.displayMetrics.widthPixels
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bx = -1
        for (n in Screen.ordered(root)) {
            if (!n.isClickable || n == et) continue
            n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.width() > w * 0.3) continue
            if (Math.abs(r.centerY() - er.centerY()) > 160) continue
            if (r.centerX() < er.centerX()) continue
            if (r.centerX() > bx) { bx = r.centerX(); best = n }
        }
        return best
    }

    /** Stori altındakı "Send message" düyməsi (EditText deyil, tıklanan Button). */
    private fun findComposer(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val h = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        val ns = Screen.ordered(root)
        for (n in ns) if ((n.className?.toString() ?: "").contains("EditText")) return n
        var best: AccessibilityNodeInfo? = null
        var bestScore = -1
        for (n in ns) {
            n.getBoundsInScreen(r)
            if (r.top < h * 0.6 || r.width() <= 0) continue
            val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription); val hint = Screen.norm(n.hintText)
            if (!(isComposerText(t) || isComposerText(d) || isComposerText(hint))) continue
            val score = r.width() + (if (n.isClickable) 100000 else 0)
            if (score > bestScore) { bestScore = score; best = n }
        }
        if (best == null) {
            // "Send message" yoxdur, amma "Comment" ikonu var (bəzi storilərdə)
            for (n in ns) {
                n.getBoundsInScreen(r)
                if (r.top < h * 0.8 || r.width() <= 0) continue
                if (Screen.norm(n.contentDescription) == "comment" && n.isClickable) return n
            }
        }
        return best
    }

    /** "Göndər" düyməsi: yazı sahəsi ilə eyni sətirdə, sağ tərəfdə (mesaj/paylaş ikonu ilə qarışmasın). */
    private fun findSend(root: AccessibilityNodeInfo, et: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val er = Rect()
        et.getBoundsInScreen(er)
        val w = svc.resources.displayMetrics.widthPixels
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bestDy = Int.MAX_VALUE
        for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text)
            val d = Screen.norm(n.contentDescription)
            val sendish = !isComposerText(t) && !isComposerText(d) &&
                (t in sendWords || d in sendWords || d.startsWith("send") || d.startsWith("göndər") || t == "post" || t == "paylaş")
            if (!sendish) continue
            n.getBoundsInScreen(r)
            if (r.centerX() < w * 0.5 || r.width() <= 0) continue
            val dy = Math.abs(r.centerY() - er.centerY())
            if (dy > 300) continue
            val score = if (t in sendWords) dy else dy + 100
            if (score < bestDy) { bestDy = score; best = n }
        }
        return best
    }

    private fun isComposerText(s: String): Boolean =
        s.startsWith("send message") || s.startsWith("send a message") || s.startsWith("reply to") ||
            s.startsWith("message ") || s.startsWith("mesaj göndər") || s.startsWith("mesaj gönder") ||
            s.startsWith("отправить сообщение")

    // ---------- ekran təhlili ----------
    internal fun inViewer(root: AccessibilityNodeInfo): Boolean {
        val h = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        var nav = 0
        var viewer = false
        for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text)
            val d = Screen.norm(n.contentDescription)
            if (t in navWords || d in navWords) nav++
            if (t in listTitles) return false
            if (isComposerText(t) || isComposerText(d) || isComposerText(Screen.norm(n.hintText))) viewer = true
            if (!viewer && (isLike(t) || isLike(d) || isUnlike(t) || isUnlike(d))) {
                n.getBoundsInScreen(r)
                if (r.top > h * 0.6) viewer = true
            }
            if (!viewer && headerRe.containsMatchIn(d)) {
                n.getBoundsInScreen(r)
                if (r.top < h * 0.22) viewer = true
            }
        }
        return viewer && nav < 2
    }

    internal fun hasViewStoryBtn(root: AccessibilityNodeInfo): Boolean =
        Screen.ordered(root).any {
            val t = Screen.norm(it.text); val d = Screen.norm(it.contentDescription)
            t == "view story" || d == "view story" || t == "storiyə bax" || t == "посмотреть историю"
        }

    /** "View as X? [View story]" aralıq ekranı: 0 = yoxdur, 1 = basıldı, 2 = təsdiqlənmədi. */
    private fun confirmView(root: AccessibilityNodeInfo): Int {
        val btn = Screen.ordered(root).firstOrNull {
            val t = Screen.norm(it.text); val d = Screen.norm(it.contentDescription)
            t == "view story" || d == "view story" || t == "storiyə bax" || t == "посмотреть историю"
        } ?: return 0
        if (confirmTries >= 4) return 2
        confirmTries++
        log("\"View story\" təsdiq ekranı, basılır ($confirmTries)")
        if (confirmTries == 1) dumpAs(root, "interstitial")
        // mətn düyməsi tıklanmırsa, tıklanan ata elementi ya da jest
        if (confirmTries % 2 == 1) svc.tapAt(btn) else {
            var n: AccessibilityNodeInfo? = btn
            var k = 0
            while (n != null && !n.isClickable && k < 4) { n = n.parent; k++ }
            svc.clickNode(n ?: btn)
        }
        return 1
    }

    private fun loadingViewer(root: AccessibilityNodeInfo): Boolean {
        var pager = false
        var nav = 0
        for (n in Screen.ordered(root)) {
            if ((n.className?.toString() ?: "").contains("ViewPager")) pager = true
            val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
            if (t in navWords || d in navWords) nav++
        }
        return pager && nav < 2
    }

    private fun isAd(root: AccessibilityNodeInfo): Boolean {
        for (n in Screen.ordered(root)) {
            if (Screen.norm(n.text) in adWords) return true
        }
        return false
    }

    /** Stori başlığından sahibin adı (ekranın yuxarı hissəsi). */
    private fun currentOwner(root: AccessibilityNodeInfo): String? {
        val h = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        var best: String? = null
        var bestKey = Long.MAX_VALUE
        for (n in Screen.ordered(root)) {
            n.getBoundsInScreen(r)
            if (r.top > h * 0.22 || r.bottom <= 0) continue
            var cand: String? = null
            val d = n.contentDescription?.toString() ?: ""
            if (d.isNotEmpty()) cand = Screen.ownerFromDesc(d)
            if (cand == null) {
                val t = Screen.norm(n.text)
                if (t.length >= 3 && t !in skipOwner && !timeRe.matches(t)) {
                    val u = FileParser.normalize(t)
                    if (u != null && !u.all { it.isDigit() }) cand = u
                }
            }
            if (cand == null) continue
            val key = r.top.toLong() * 100000L + r.left
            if (key < bestKey) { bestKey = key; best = cand }
        }
        return best
    }
}
