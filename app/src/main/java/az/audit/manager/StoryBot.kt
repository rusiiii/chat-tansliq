package az.audit.manager

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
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
    private fun running() = Store.state == "running" && Store.mode == "story"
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

    private fun actionFail(msg: String, root: AccessibilityNodeInfo?) {
        StoryStore.actionFails++
        StoryStore.version++
        log("PROBLEM: $msg")
        if (root != null) dump(root)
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
        } else if (src == "post") {
            postPath = svc.parsePostPath(StoryStore.postLink)
                ?: return "Post linki tanınmadı. Nümunə: instagram.com/p/XXXXXXX/"
        }
        if (StoryStore.doComment && StoryStore.phrases().isEmpty()) {
            return "Şərh yazmaq üçün ən azı bir söz və ya cümlə daxil edin"
        }

        single = src != "following"
        queue = ArrayList()
        inQueue.clear()
        seenAll.clear()
        qIndex = 0
        current = null
        likedUser = 0; commentedUser = 0; framesUser = 0
        framesRun = 0; started = 0; usersDone = 0; commentsRun = 0
        mismatch = 0; emptyFrames = 0; likeFails = 0; likeOff = false
        lastPhrase = ""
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
            if (inViewer(root)) { log("stori artıq açıqdır"); act(); return }
            val ring = trayRing(root)
            if (ring != null) {
                log("halqa basıldı: ${Screen.norm(ring.contentDescription)}")
                svc.clickNode(ring)
                later(3500) { afterRing(0) }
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

    private fun afterRing(tries: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null && inViewer(root)) { act(); return }
        if (tries < 3) { later(2000) { afterRing(tries + 1) }; return }
        if (root != null) dump(root)
        svc.finish("Stori açılmadı. Diaqnostika düyməsinə basıb faylı göndərin.")
    }

    private fun homeTab(root: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        Screen.ordered(root).firstOrNull {
            val d = Screen.norm(it.contentDescription)
            d == "home" || d == "ana səhifə" || d == "главная"
        }

    private fun trayRing(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val h = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        var fallback: AccessibilityNodeInfo? = null
        for (n in Screen.ordered(root)) {
            val d = Screen.norm(n.contentDescription)
            if (d.isEmpty() || !(d.contains("story") || d.contains("hekayə"))) continue
            n.getBoundsInScreen(r)
            if (r.top > h * 0.30 || r.width() <= 0) continue
            if (d.startsWith("your story") || d.contains("add to story") || d.contains("create story")) continue
            if (d.contains("unseen") || d.contains("not seen") || d.contains("new story")) return n
            if (fallback == null && !d.contains("seen") && !d.contains("viewed")) fallback = n
        }
        return fallback
    }

    // ---------- mənbə 2: rəqibin izləyiciləri ----------
    private fun isListScreen(root: AccessibilityNodeInfo): Boolean =
        Screen.users(root).all.size >= 3 && Screen.findEditText(root) != null

    private fun openFollowers(tries: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null && svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (root != null) {
            if (isListScreen(root)) { collectStories(0, 0); return }
            val n = followersNode(root)
            if (n != null) {
                log("izləyicilər düyməsi basıldı")
                svc.clickNode(n)
                later(3500) { afterFollowers(0) }
                return
            }
        }
        if (tries >= 4) {
            if (root != null) dump(root)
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
        if (tries < 3) { later(2000) { afterFollowers(tries + 1) }; return }
        if (root != null) dump(root)
        svc.finish("İzləyici siyahısı açılmadı. Diaqnostika düyməsinə basıb faylı göndərin.")
    }

    private fun followersNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text)
            val d = Screen.norm(n.contentDescription)
            if (t in followersWords) return n
            if (d.isNotEmpty() && followersWords.any { d.endsWith(it) } && d.any { it.isDigit() }) return n
        }
        return null
    }

    // ---------- mənbə 2 və 3: siyahıdan storisi olanları topla ----------
    private fun collectStories(scrolls: Int, noNew: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root == null) { later(2000) { collectStories(scrolls, noNew) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        val u = Screen.users(root)
        if (scrolls == 0) dump(root)

        var freshAll = 0
        for (n in u.all) if (seenAll.add(n)) freshAll++
        for (n in u.withStory) {
            if (n == skipName || n in inQueue) continue
            if (StoryStore.isDone(n)) continue
            inQueue.add(n)
            queue.add(n)
        }
        val target = if (StoryStore.maxUsers > 0) StoryStore.maxUsers + 5 else 300
        Store.statusText = "Stori sahibləri toplanır: ${queue.size} (siyahıda: ${seenAll.size}, sürüşmə: $scrolls)"
        Store.version++

        val stall = if (freshAll == 0) noNew + 1 else 0
        if (queue.size >= target || stall >= 3 || scrolls >= 120) {
            log("toplama bitdi: storisi olan=${queue.size}, siyahıda=${seenAll.size}")
            beginUsers(root)
            return
        }
        svc.swipeUp()
        later(2800) { collectStories(scrolls + 1, stall) }
    }

    private fun beginUsers(root: AccessibilityNodeInfo) {
        if (queue.isEmpty()) {
            dump(root)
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
        if (qIndex >= queue.size) { finishRun("Siyahı bitdi"); return }
        val name = queue[qIndex++]
        beginUser(name)
        emptyFrames = 0
        mismatch = 0
        if (!svc.viewUri("https://www.instagram.com/stories/$name/")) {
            svc.finish("Instagram tətbiqi quraşdırılmayıb"); return
        }
        later(6500) { firstFrame(0) }
    }

    private fun firstFrame(tries: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root != null && svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (root != null && inViewer(root)) { act(); return }
        if (tries < 2) { later(2500) { firstFrame(tries + 1) }; return }
        if (root != null) dump(root)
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
        log("istifadəçi bitdi: @$name — $text")
        current = null
    }

    private fun endSingleUser() {
        if (current != null) {
            if (framesUser == 0) finalizeUser(StoryStore.SKIP, "Stori açılmadı / yoxdur")
            else finalizeUser(StoryStore.DONE)
        }
        afterUser()
    }

    private fun afterUser() {
        if (!running()) return
        val lo = StoryStore.minDelay.coerceAtLeast(2)
        val hi = maxOf(lo, StoryStore.maxDelay)
        val d = (lo..hi).random()
        Store.statusText = "Növbəti istifadəçi: $d san"
        Store.version++
        later(d * 1000L) { nextUser() }
    }

    private fun act() {
        if (!running()) return
        val root = svc.rootInActiveWindow
        if (root == null) { later(1500) { act() }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }

        if (!inViewer(root)) {
            emptyFrames++
            log("stori ekranı görünmür ($emptyFrames)")
            if (emptyFrames >= 2) { viewerClosed(root); return }
            later(1500) { act() }
            return
        }
        emptyFrames = 0
        frameStart = System.currentTimeMillis()
        framesRun++
        if (framesRun <= 3) dump(root)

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
            beginUser(owner ?: "(naməlum)")
        }

        framesUser++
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
    private fun likeStep(next: () -> Unit) {
        if (!running()) return
        if (!StoryStore.doLike || likeOff || likedUser >= StoryStore.likesPer) { next(); return }
        val root = svc.rootInActiveWindow
        if (root == null) { next(); return }
        val h = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        var heart: AccessibilityNodeInfo? = null
        var heartTop = -1
        var already = false
        for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text)
            val d = Screen.norm(n.contentDescription)
            n.getBoundsInScreen(r)
            if (r.top < h * 0.45) continue
            if (t in likedWords || d in likedWords) already = true
            if ((t in likeWords || d in likeWords) && r.top > heartTop) {
                heart = n
                heartTop = r.top
            }
        }
        if (already) {
            likedUser++
            log("stori artıq bəyənilib")
            next()
            return
        }
        if (heart == null) {
            actionFail("Ürək (like) düyməsi tapılmadı", root)
            likedUser = StoryStore.likesPer
            likeFails++
            if (likeFails >= 3) { likeOff = true; log("like söndürüldü (3 dəfə tapılmadı)") }
            next()
            return
        }
        svc.clickNode(heart)
        later(1000) { verifyLike(next) }
    }

    private fun verifyLike(next: () -> Unit) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        var unlikeFound = false
        var likeFound = false
        if (root != null) {
            for (n in Screen.ordered(root)) {
                val t = Screen.norm(n.text)
                val d = Screen.norm(n.contentDescription)
                if (t in likedWords || d in likedWords) unlikeFound = true
                if (t in likeWords || d in likeWords) likeFound = true
            }
        }
        likedUser++
        if (unlikeFound || !likeFound) {
            StoryStore.bump(current, "like")
            likeFails = 0
            log("stori bəyənildi")
        } else {
            actionFail("Like təsdiqlənmədi (düymənin adı dəyişmədi)", root)
            likeFails++
            if (likeFails >= 3) { likeOff = true; log("like söndürüldü (3 dəfə təsdiqlənmədi)") }
        }
        next()
    }

    // ---------- şərh (stori sahibinə cavab) ----------
    private fun commentStep(next: () -> Unit) {
        if (!running()) return
        val phrases = StoryStore.phrases()
        if (!StoryStore.doComment || phrases.isEmpty() ||
            commentedUser >= StoryStore.commentsPer || commentsRun >= StoryStore.maxCommentsRun
        ) { next(); return }
        val root = svc.rootInActiveWindow
        if (root == null) { next(); return }
        val comp = findComposer(root)
        if (comp == null) {
            actionFail("Şərh (mesaj) sahəsi tapılmadı", root)
            commentedUser = StoryStore.commentsPer
            next()
            return
        }
        var phrase = phrases.random()
        if (phrases.size > 1 && phrase == lastPhrase) phrase = phrases.filter { it != lastPhrase }.random()
        lastPhrase = phrase
        svc.clickNode(comp)
        comp.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (!comp.isClickable) svc.tapAt(comp)
        later(1500) { typeComment(phrase, next, 0) }
    }

    private fun typeComment(phrase: String, next: () -> Unit, tries: Int) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        val et = root?.let { Screen.findEditText(it) }
        if (et == null) {
            if (tries < 2) { later(1000) { typeComment(phrase, next, tries + 1) }; return }
            actionFail("Şərh yazı sahəsi açılmadı", root)
            commentedUser = StoryStore.commentsPer
            closeKeyboard()
            later(900) { next() }
            return
        }
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, phrase)
        if (!et.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            actionFail("Mətn yazıla bilmədi", root)
            commentedUser = StoryStore.commentsPer
            closeKeyboard()
            later(900) { next() }
            return
        }
        later(1100) { sendComment(phrase, next) }
    }

    private fun sendComment(phrase: String, next: () -> Unit) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        val et = root?.let { Screen.findEditText(it) }
        val send = if (root != null && et != null) findSend(root, et) else null
        var sent = false
        if (send != null) {
            svc.clickNode(send)
            sent = true
        } else if (et != null && android.os.Build.VERSION.SDK_INT >= 30) {
            sent = et.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        if (!sent) {
            actionFail("Göndər düyməsi tapılmadı", root)
            commentedUser = StoryStore.commentsPer
            closeKeyboard()
            later(900) { next() }
            return
        }
        later(2000) { verifyComment(phrase, next) }
    }

    private fun verifyComment(phrase: String, next: () -> Unit) {
        if (!running()) return
        val root = svc.rootInActiveWindow
        val et = root?.let { Screen.findEditText(it) }
        val txt = et?.text?.toString()?.trim() ?: ""
        commentedUser++
        if (et == null || txt != phrase) {
            commentsRun++
            StoryStore.bump(current, "comment")
            log("şərh göndərildi: $phrase")
        } else {
            actionFail("Şərh göndərilmədi (yazı sahədə qaldı)", root)
        }
        closeKeyboard()
        later(1200) { next() }
    }

    private fun findComposer(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val ns = Screen.ordered(root)
        for (n in ns) if ((n.className?.toString() ?: "").contains("EditText")) return n
        for (n in ns) {
            if (isComposerText(Screen.norm(n.text)) || isComposerText(Screen.norm(n.contentDescription)) ||
                isComposerText(Screen.norm(n.hintText))
            ) return n
        }
        return null
    }

    /** "Göndər" düyməsi: yazı sahəsi ilə eyni sətirdə olan düymə (paylaş/send ikonu ilə qarışmasın). */
    private fun findSend(root: AccessibilityNodeInfo, et: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val er = Rect()
        et.getBoundsInScreen(er)
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bestDy = Int.MAX_VALUE
        for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text)
            val d = Screen.norm(n.contentDescription)
            if (t !in sendWords && d !in sendWords) continue
            n.getBoundsInScreen(r)
            val dy = Math.abs(r.centerY() - er.centerY())
            if (dy > 250) continue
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
    private fun inViewer(root: AccessibilityNodeInfo): Boolean {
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
            if (!viewer && (t in likeWords || d in likeWords || t in likedWords || d in likedWords)) {
                n.getBoundsInScreen(r)
                if (r.top > h * 0.6) viewer = true
            }
        }
        return viewer && nav < 2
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
