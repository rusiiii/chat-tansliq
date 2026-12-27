package az.audit.manager

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Hashtag bölməsi.
 *  1) Hashtag səhifəsi açılır, ilk post açılır (Reels görünüşü və ya adi post görünüşü), postlar ardıcıl gəzilir.
 *  2) Hər post üçün (ayrı-ayrılıqda seçilir): bəyən, şərh yaz, bəyənənləri / şərh yazanları siyahıya al,
 *     şərh yazanların şərhlərini bəyən.
 *  3) Sonda siyahıdakı adamlarla: stori izlə+bəyən(+şərh), 1-ci postunu bəyən(+şərh), follow, mesaj.
 * Təsdiqlənmiş (mavi qalıq) hesablara, sponsorlu postlara və Ərəb/Fars/Rus/Erməni yazılı hesablara toxunulmur.
 */
class TagBot(private val svc: FollowService) {

    private var sec = "tag"
    private val st get() = svc.storyBot
    private var items: List<String> = emptyList()
    private var idx = 0
    private var postsDone = 0
    private var reopenIdx = 1
    private val keys = HashSet<String>()
    private val owners = LinkedHashSet<String>()
    private val people = LinkedHashSet<String>()
    private val tileRe = Regex("row (\\d+), column (\\d+)")
    private val picRe = Regex("profile picture of ([a-z0-9._]+)", RegexOption.IGNORE_CASE)
    private val countRe = Regex("^[\\d.,]+\\s?[kKmM]?$")
    private var cmLikeFails = 0
    /** true = siyahıdan yalnız storisi olan adamlar götürülür (yalnız hashtag axınında). */
    private var storyOnly = false
    /** true = şərh yalnız siyahıya alınan (qeydiyyata düşən) şərh yazanın şərhi üçün bəyənilir. */
    private var cmCol = false

    /** Bir postda nə ediləcək (Hashtag tabı və Etkileşim modulu eyni kodu işlədir). */
    class PostOpts(
        val like: Boolean, val comment: Boolean, val likers: Boolean, val commenters: Boolean,
        val cmLike: Boolean, val cmLikes: Int, val perPost: Int,
        val onlyStory: Boolean = false
    )

    class LinkResult {
        @Volatile var liked = false
        @Volatile var commented = false
        @Volatile var cmLiked = 0
        @Volatile var owner: String? = null
        @Volatile var note = ""
        val names = ArrayList<String>()
    }

    private var c: TagCfg = TagCfg.load("tag")
    private var origin = "tag"
    private fun tagOpts() = PostOpts(
        c.like, c.comment, c.flLikers, c.flComm,
        c.cmLike || c.cmLikeCol, c.cmLikes, c.perPost
    )
    private var o: PostOpts = tagOpts()
    private var sink: MutableSet<String> = people

    private class Cur(val heart: AccessibilityNodeInfo, val reels: Boolean, val owner: String?, val key: String, val media: String)

    private fun running() = Store.state == "running" && (Store.mode == "tag" || Store.mode == "act")
    private fun log(m: String) = DiagLog.log(sec, m)
    private fun status(s: String) { Store.statusText = s; Store.version++ }
    private fun hh() = svc.resources.displayMetrics.heightPixels
    private fun ww() = svc.resources.displayMetrics.widthPixels
    private fun rnd(lo: Int, hi: Int): Int { val a = lo.coerceAtLeast(0); return (a..maxOf(a, hi)).random() }

    private fun later(ms: Long, r: () -> Unit) {
        svc.schedule(ms) {
            try { if (running()) r() } catch (e: Exception) {
                log("XƏTA: ${e.javaClass.simpleName}: ${e.message}")
                svc.finish("Xəta: ${e.javaClass.simpleName}. Diaqnostika düyməsinə basıb faylı göndərin.")
            }
        }
    }

    private fun delayMs(): Long = rnd(c.dMin.coerceAtLeast(5), maxOf(c.dMin.coerceAtLeast(5), c.dMax)) * 1000L

    private fun dump(root: AccessibilityNodeInfo?, name: String) {
        if (root != null) { DiagLog.setNamed(sec, name, Screen.dump(root)); DiagLog.setDump(sec, Screen.dump(root)) }
    }

    private fun isHeartDesc(d: String) = d == "like" || d == "liked" || d == "unlike" || d == "beğen" || d == "beğenildi" || d == "beğenmekten vazgeç"
    private fun isUnliked(d: String) = d == "like" || d == "beğen"

    private fun personActions() = c.pFollow || c.pStory || c.pPost || c.pMsg

    // ---------- başlatma ----------
    fun start(originKey: String = "tag"): String? {
        origin = originKey
        c = TagCfg.load(originKey)
        items = c.text.split(',', '\n', ';').map { it.trim().removePrefix("#").trim() }.filter { it.isNotEmpty() }
        if (items.isEmpty()) return "Hashtag yazın (məs: baku)"
        val src = c.flLikers || c.flComm
        if (!(c.like || c.story || c.follow || c.comment || src || c.cmLike || c.cmLikeCol)) {
            return "Ən azı bir əməliyyat seçin"
        }
        if (personActions() && !src) return "Adamlarla iş üçün \"Siyahıya al\" bölməsində bəyənənləri və/və ya şərh yazanları seçin"
        if ((c.comment || c.pPostCmt || c.pStoryCmt) && StoryStore.cmList().isEmpty()) {
            return "Şərh üçün Ayarlar-da ən azı bir şablon yazın"
        }
        if (c.pMsg && StoryStore.smMessages().isEmpty()) return "Mesaj üçün MESAJ tabında mətn yazın"
        sec = if (originKey == "tag") "tag" else "story"; sink = people; o = tagOpts(); storyOnly = c.onlyStory; cmCol = c.cmLikeCol
        idx = 0; postsDone = 0; cmLikeFails = 0
        keys.clear(); owners.clear(); people.clear(); seenNoStory.clear()
        StoryStore.tgPosts = 0; StoryStore.tgLiked = 0; StoryStore.tgStories = 0; StoryStore.tgNames = 0
        StoryStore.tgCmLiked = 0; StoryStore.tgPeopleDone = 0; StoryStore.tgNoStory = 0
        StoryStore.cmDone = 0; StoryStore.cmFail = 0
        Recorder.stop()
        svc.keepAwake(true)
        Store.mode = "tag"
        Store.state = "running"
        status("Başlayır")
        log("START ${items.joinToString(",")} say=${c.count} like=${c.like} şərh=${c.comment} " +
            "sahib-stori=${c.story} sahib-follow=${c.follow} bəyənənlər=${c.flLikers} " +
            "şərhyazanlar=${c.flComm} şərhbəyən=${c.cmLike} adam: follow=${c.pFollow} " +
            "stori=${c.pStory}/${c.pStoryCmt} post=${c.pPost}/${c.pPostCmt} mesaj=${c.pMsg} " +
            "bütün-şərhləri-bəyən=${cmCol} siyahı=${if (storyOnly) "yalnız storisi olanlar" else "hamısı (stori fərq etməz)"} mənbə=$originKey")
        openItem()
        return null
    }

    fun resume() { svc.resume() }

    // ---------- hashtag səhifəsi ----------
    private fun openItem() {
        if (!running()) return
        if (idx >= items.size) { afterPosts(); return }
        postsDone = 0; reopenIdx = 1
        keys.clear()
        val item = items[idx]
        status("#$item açılır")
        val enc = Uri.encode(item.replace(" ", ""))
        if (!svc.viewUri("https://www.instagram.com/explore/tags/$enc/")) { svc.finish("Instagram tətbiqi quraşdırılmayıb"); return }
        later(7000) { gridStep(0) }
    }

    private var reentry = false

    /** Təsadüfi follow profil açdığı üçün hashtag səhifəsi yenidən açılır; baxılmış postlar atlanır. */
    private fun reopenGrid() {
        if (!running()) return
        val item = items.getOrNull(idx) ?: run { afterPosts(); return }
        reentry = true
        val enc = Uri.encode(item.replace(" ", ""))
        if (!svc.viewUri("https://www.instagram.com/explore/tags/$enc/")) { svc.finish("Instagram tətbiqi quraşdırılmayıb"); return }
        later(7000) { gridStep(0) }
    }

    private fun nextItem(why: String) {
        log("bölmə bitdi: ${items.getOrNull(idx)} — $why")
        idx++
        later(3000) { openItem() }
    }

    // ---------- şəbəkədən post ----------
    private fun tiles(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val r = Rect()
        return Screen.ordered(root).mapNotNull { n ->
            val d = Screen.norm(n.contentDescription)
            val m = tileRe.find(d) ?: return@mapNotNull null
            n.getBoundsInScreen(r)
            if (r.width() <= 50 || r.height() <= 50 || r.top < hh() * 0.12 || r.bottom > hh() * 0.97) return@mapNotNull null
            Pair(m.groupValues[1].toInt() * 10 + m.groupValues[2].toInt(), n)
        }.sortedBy { it.first }.map { it.second }
    }

    private fun gridStep(tries: Int) {
        val root = svc.rootInActiveWindow
        if (root == null) { later(2000) { gridStep(tries) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        val r = Rect()
        val w = ww()
        val tile = tiles(root).firstOrNull() ?: Screen.ordered(root).firstOrNull { n ->
            n.getBoundsInScreen(r)
            n.isClickable && r.width() in (w / 4)..(w / 2) && r.height() in (w / 4)..(w / 2) && r.top > hh() * 0.2 && r.bottom < hh() * 0.97
        }
        if (tile == null) {
            if (tries >= 8) { dump(root, "tag-grid-yox"); nextItem("şəbəkə tapılmadı"); return }
            if (tries == 2) dump(root, "tag-grid-yox")
            if (tries % 2 == 1) svc.swipeFrac(0.72f, 0.45f, 400)
            later(2000) { gridStep(tries + 1) }
            return
        }
        if (tries == 0) dump(root, "tag-grid")
        log("ilk post açılır")
        if (tries % 2 == 0) svc.tapAt(tile) else svc.clickNode(tile)
        later(4000) { postLoop(0, 0) }
    }

    // ---------- post tanıma (Reels görünüşü və ya adi post görünüşü) ----------
    private fun heartNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val r = Rect()
        return Screen.ordered(root).filter {
            val d = Screen.norm(it.contentDescription)
            isHeartDesc(d) && it.isVisibleToUser
        }.filter {
            it.getBoundsInScreen(r)
            r.width() >= 30 && r.height() >= 30 && r.centerY() > hh() * 0.16 && r.centerY() < hh() * 0.88
        }.sortedBy { val b = Rect(); it.getBoundsInScreen(b); b.top }
    }

    private fun ownerOf(root: AccessibilityNodeInfo, heart: AccessibilityNodeInfo): String? {
        val hr = Rect(); heart.getBoundsInScreen(hr)
        val r = Rect()
        var best: String? = null
        var bestGap = Int.MAX_VALUE
        val headerRe = Regex("^([a-z0-9._]+) posted ", RegexOption.IGNORE_CASE)
        for (n in Screen.ordered(root)) {
            val d = n.contentDescription?.toString() ?: continue
            val m = headerRe.find(d)?.groupValues?.get(1) ?: picRe.find(d)?.groupValues?.get(1) ?: continue
            n.getBoundsInScreen(r)
            if (r.bottom > hr.top) continue
            val gap = hr.top - r.bottom
            if (gap < bestGap) { bestGap = gap; best = m.lowercase() }
        }
        return best
    }

    private fun detect(root: AccessibilityNodeInfo): Cur? {
        val w = ww()
        val r = Rect()
        val all = Screen.ordered(root)
        // Reels görünüşü: ürək sağ sütundadır
        val rail = all.firstOrNull { n ->
            val d = Screen.norm(n.contentDescription)
            if (!isHeartDesc(d) || !n.isVisibleToUser) false
            else { n.getBoundsInScreen(r); r.width() >= 30 && r.height() >= 30 && r.centerX() > w * 0.78 && r.centerY() > hh() * 0.16 && r.centerY() < hh() * 0.9 }
        }
        if (rail != null) {
            var owner: String? = null
            var media = ""
            var cap = ""
            for (n in all) {
                val d = n.contentDescription?.toString() ?: continue
                n.getBoundsInScreen(r)
                if (r.width() <= 0) continue
                if (owner == null && r.top > hh() * 0.5) picRe.find(d)?.let { owner = it.groupValues[1].lowercase() }
                if (media.isEmpty() && d.lowercase().startsWith("reel by ")) media = d.take(70)
                if (cap.isEmpty() && n.isClickable && r.top > hh() * 0.6 && r.width() > w * 0.5 && d.length > 3) {
                    val dl = d.lowercase()
                    if (!dl.startsWith("followed by") && !picRe.containsMatchIn(d) && !dl.contains("verified") && !dl.startsWith("like") && !dl.startsWith("comment")) cap = d.take(40)
                }
            }
            return Cur(rail, true, owner, "r|${owner ?: "?"}|${if (cap.isNotEmpty()) cap else media}", media)
        }
        val heart = heartNodes(root).firstOrNull() ?: return null
        val media = st.feedMedia(root, heart) ?: fallbackMedia(root, heart) ?: return null
        return Cur(heart, false, ownerOf(root, heart), "f|" + media.substringBefore(",").trim(), media)
    }

    /** feedMedia tanımadıqda: ürəyin üstündəki ən yaxın "Photo/Video/Reel ... by X" elementi. */
    private fun fallbackMedia(root: AccessibilityNodeInfo, heart: AccessibilityNodeInfo): String? {
        val hr = Rect(); heart.getBoundsInScreen(hr)
        val r = Rect()
        var best: String? = null
        var gap = Int.MAX_VALUE
        for (n in Screen.ordered(root)) {
            val d = n.contentDescription?.toString() ?: continue
            val dl = d.lowercase()
            if (!dl.contains(" by ") || !(dl.startsWith("photo") || dl.startsWith("video") || dl.startsWith("reel") || dl.contains("carousel") || dl.startsWith("suggested"))) continue
            n.getBoundsInScreen(r)
            if (r.width() < ww() * 0.5 || r.height() < hh() * 0.15 || r.bottom > hr.top + 8) continue
            val g = hr.top - r.bottom
            if (g < gap) { gap = g; best = d.take(120) }
        }
        return best
    }

    private fun typeOk(cur: Cur): Boolean {
        val t = if (cur.reels) "reel" else if (cur.media.lowercase().startsWith("video")) "video" else "photo"
        return when (t) { "reel" -> c.reel; "video" -> c.video; else -> c.photo }
    }

    /** Daimi qadağalar: təsdiqlənmiş hesab, sponsorlu post, qadağan yazı. */
    private fun blocked(root: AccessibilityNodeInfo, c: Cur): Boolean {
        if (c.owner != null && Rules.hasBlockedScript(c.owner)) return true
        if (!c.reels) return st.feedBlocked(root, c.heart, c.media)
        val r = Rect()
        for (n in Screen.ordered(root)) {
            val t = n.text?.toString(); val d = n.contentDescription?.toString()
            n.getBoundsInScreen(r)
            if (r.width() <= 0) continue
            if (Rules.isSponsoredLabel(t) || Rules.isSponsoredLabel(d)) { log("sponsorlu reels keçildi"); return true }
            if (r.top > hh() * 0.5 && r.centerX() < ww() * 0.8) {
                if (Rules.isVerifiedLabel(t) || Rules.isVerifiedLabel(d)) { log("təsdiqlənmiş hesab, reels keçildi"); return true }
                if (Rules.hasBlockedScript(t) || Rules.hasBlockedScript(d)) return true
            }
        }
        return false
    }

    private fun swipeNext(n: Int, stall: Int, reels: Boolean) {
        if (reels) svc.swipeFrac(0.78f, 0.25f, 380 + rnd(0, 200).toLong())
        else svc.swipeFrac(0.82f, 0.22f, 500 + rnd(0, 250).toLong())
        later(2500L + rnd(0, 1500)) { postLoop(n + 1, stall) }
    }

    // ---------- postlar arasında gəzmə ----------
    private fun postLoop(n: Int, stall: Int) {
        val root = svc.rootInActiveWindow
        if (root == null) { later(2000) { postLoop(n, stall) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (c.count > 0 && postsDone >= c.count) { nextItem("say tamamlandı ($postsDone post)"); return }
        if (n > c.count.coerceAtLeast(5) * 4 + 20 || stall >= 5) { nextItem("postlar bitdi ($postsDone post)"); return }
        if (n == 0) dump(root, "tag-post-0")
        val cur = detect(root)
        if (cur == null) {
            // post ekranından çıxılıbsa, şəbəkədən növbəti postu aç
            val tl = tiles(root)
            if (tl.isNotEmpty() && stall >= 1) {
                if (reopenIdx < tl.size) { log("şəbəkəyə qayıdılıb, ${reopenIdx + 1}-ci post açılır"); svc.tapAt(tl[reopenIdx++]); later(3500) { postLoop(n + 1, 0) }; return }
                nextItem("şəbəkədə post qalmadı"); return
            }
            if (stall == 2) dump(root, "tag-post-yox")
            swipeNext(n, stall + 1, true)
            return
        }
        if (!keys.add(cur.key)) { swipeNext(n, if (reentry) stall else stall + 1, cur.reels); return }
        reentry = false
        if (blocked(root, cur)) { log("post keçildi (qadağa qaydası): ${cur.key}"); swipeNext(n, 0, cur.reels); return }
        val owner = cur.owner
        postsDone++
        StoryStore.tgPosts++
        StoryStore.version++
        status("#${items[idx]}: post $postsDone/${c.count}")
        log("post $postsDone: ${owner ?: "?"} — ${if (cur.reels) "reels" else "post"}")

        fun finishPost() {
            if (owner != null) {
                if (c.story) owners.add(owner)
                if (c.follow) owners.add(owner)
            }
            StoryStore.tgNames = people.size
            if (origin != "tag") {
                FollowGate.offer(owner)
                for (p in people) FollowGate.offer(p)
                later(delayMs()) {
                    svc.followGate(origin) { followed ->
                        if (followed) reopenGrid() else swipeNext(n, 0, cur.reels)
                    }
                }
            } else later(delayMs()) { swipeNext(n, 0, cur.reels) }
        }
        fun collect() {
            if (!o.likers && !o.commenters && !o.cmLike) { finishPost(); return }
            collectNames(cur, owner) { finishPost() }
        }
        fun comment() {
            if (!o.comment || !typeOk(cur)) { collect(); return }
            val rt = svc.rootInActiveWindow
            if (rt == null) { collect(); return }
            val btn = commentBtn(rt, cur.heart, cur.reels)
            svc.commentWriter.write(btn) { ok -> log(if (ok) "şərh yazıldı" else "şərh yazılmadı"); later(1000) { collect() } }
        }
        if (o.like && typeOk(cur) && !Feat.locked("like") && !Limits.full("plike") && isUnliked(Screen.norm(cur.heart.contentDescription))) {
            svc.tapAt(cur.heart)
            StoryStore.tgLiked++
            Limits.hit("plike")
            later(1900) { comment() }
        } else comment()
    }

    // ---------- düymələr ----------
    private fun commentBtn(root: AccessibilityNodeInfo, heart: AccessibilityNodeInfo, reels: Boolean): AccessibilityNodeInfo? {
        val hr = Rect(); heart.getBoundsInScreen(hr)
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bestDy = Int.MAX_VALUE
        for (n in Screen.ordered(root)) {
            val d = Screen.norm(n.contentDescription)
            if (d != "comment" && d != "şərh" && d != "şərh yaz" && d != "yorum") continue
            n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) continue
            if (reels) {
                if (Math.abs(r.centerX() - hr.centerX()) > 100 || r.centerY() <= hr.centerY()) continue
                val dy = r.centerY() - hr.centerY()
                if (dy < bestDy) { bestDy = dy; best = n }
            } else {
                val dy = Math.abs(r.centerY() - hr.centerY())
                if (dy > 220) continue
                if (dy < bestDy) { bestDy = dy; best = n }
            }
        }
        return best
    }

    private fun likesBtn(root: AccessibilityNodeInfo, heart: AccessibilityNodeInfo, reels: Boolean): AccessibilityNodeInfo? {
        val hr = Rect(); heart.getBoundsInScreen(hr)
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bestD = Int.MAX_VALUE
        for (n in Screen.ordered(root)) {
            val t = (n.text?.toString() ?: "").trim()
            val d = (n.contentDescription?.toString() ?: "").trim()
            n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) continue
            if (reels) {
                if (!(t.lowercase().startsWith("like number is") || d.lowercase().startsWith("like number is"))) continue
                if (Math.abs(r.centerX() - hr.centerX()) > 100) continue
                val dy = Math.abs(r.centerY() - hr.centerY())
                if (dy < bestD) { bestD = dy; best = n }
            } else {
                if (!n.isClickable || !countRe.matches(t)) continue
                if (Math.abs(r.centerY() - hr.centerY()) > 110 || r.centerX() <= hr.centerX()) continue
                val dx = r.centerX() - hr.centerX()
                if (dx < bestD) { bestD = dx; best = n }
            }
        }
        return best
    }

    // ---------- bəyənənləri / şərh yazanları topla, şərhləri bəyən ----------
    private fun addPerson(nm: String, owner: String?): Boolean {
        if (nm == owner || Rules.hasBlockedScript(nm) || sink.size >= 5000) return false
        return sink.add(nm)
    }

    /** Ekrandakı adlardan götürüləcəklər: seçimə görə hamısı və ya yalnız storisi olanlar. */
    private fun pick(u: Screen.Users): List<String> {
        if (!storyOnly) return u.all
        val ws = u.withStory.toSet()
        val skipped = u.all.count { it !in ws && !seenNoStory.contains(it) }
        for (nm in u.all) if (nm !in ws) seenNoStory.add(nm)
        if (skipped > 0) { StoryStore.tgNoStory += skipped; StoryStore.version++ }
        return u.withStory
    }
    private val seenNoStory = HashSet<String>()

    private fun collectNames(cur: Cur, owner: String?, done: () -> Unit) {
        fun closeSheet(after: () -> Unit) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            later(1600) { after() }
        }
        fun readLikers(after: () -> Unit) {
            var scrolls = 0
            var added = 0
            val want = rnd(3, 4) + (if (storyOnly) 2 else 0)
            fun step() {
                val root = svc.rootInActiveWindow
                if (root == null) { later(1500) { step() }; return }
                if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
                val u = Screen.users(root, hh())
                for (nm in pick(u)) if (addPerson(nm, owner)) added++
                StoryStore.tgNames = people.size
                if (scrolls == 0) dump(root, "tag-beyenen-siyahi")
                if (added < o.perPost && scrolls < want && u.all.isNotEmpty()) {
                    scrolls++
                    scrollSheet(root)
                    later(rnd(1600, 2400).toLong()) { step() }
                    return
                }
                log("bəyənənlər: oxundu, skroll $scrolls, toplanan ad cəmi ${people.size} (bu postdan +$added)" + (if (storyOnly) ", storisiz keçilən cəmi ${StoryStore.tgNoStory}" else ""))
                closeSheet(after)
            }
            val rt = svc.rootInActiveWindow
            val lk = rt?.let { likesBtn(it, cur.heart, cur.reels) }
            if (lk == null) { log("bəyənənlər düyməsi tapılmadı"); after(); return }
            svc.tapAt(lk)
            later(2600) { fullSheet(0) { later(600) { step() } } }
        }
        fun readComments(after: () -> Unit) {
            var scrolls = 0
            var added = 0
            var liked = 0
            val likedKeys = HashSet<String>()
            val wantNames = o.commenters
            val maxScroll = if (cmCol) 80 else rnd(3, 4) + (if (o.cmLike) 2 else 0) + (if (storyOnly && wantNames) 2 else 0)
            val seenAll = HashSet<String>()
            var idle = 0
            var stepRef: () -> Unit = {}
            fun likeOne(root: AccessibilityNodeInfo): Boolean {
                if (!o.cmLike || (!cmCol && liked >= o.cmLikes) || cmLikeFails >= 4 || Feat.locked("cmlike") || Limits.full("cmlike")) return false
                val avs = Screen.commentAvatars(root, hh())
                val r = Rect()
                // siyahının real sərhədləri (yarımçıq/tam açıq pəncərədən asılı olmadan bütün görünən sətirlər bəyənilsin)
                val lr = Rect()
                val lst = sheetList(root)
                lst?.getBoundsInScreen(lr)
                val useList = lst != null && lr.height() > 300
                for (n in Screen.ordered(root)) {
                    val d = Screen.norm(n.contentDescription)
                    val isLikeBtn = (d.contains("like comment") && !d.contains("unlike")) || (d.contains("yorumu beğenmek için dokun") && !d.contains("vazgeç"))
                    if (!isLikeBtn) continue
                    n.getBoundsInScreen(r)
                    if (r.width() <= 0 || r.height() < 30) continue
                    if (useList) { if (r.centerY() < lr.top + 40 || r.centerY() > lr.bottom - 40) continue }
                    else if (r.centerY() < hh() * 0.16 || r.centerY() > hh() * 0.80) continue
                    val near = avs.minByOrNull { Math.abs(it.second - r.centerY()) }
                    val who = if (near != null && Math.abs(near.second - r.centerY()) < hh() * 0.09) near.first else "?"
                    val key = who + "|" + r.centerY() / 40
                    if (!likedKeys.add(key)) continue
                    val y = r.centerY()
                    val rowBlocked = Screen.ordered(root).any { x ->
                        if (x == n) return@any false
                        val b = Rect(); x.getBoundsInScreen(b)
                        b.centerY() >= r.top - 8 && b.centerY() < r.top + 245 &&
                            (Rules.hasBlockedScript(x.text?.toString()) || Rules.hasBlockedScript(x.contentDescription?.toString()) ||
                                Rules.isVerifiedLabel(x.text?.toString()) || Rules.isVerifiedLabel(x.contentDescription?.toString()))
                    }
                    if (rowBlocked || (who != "?" && Rules.hasBlockedScript(who))) { log("şərh keçildi (qadağa qaydası): @$who"); continue }
                    svc.tapAt(n)
                    liked++
                    log("şərh bəyənilir: @$who ($liked/${if (cmCol) "hamısı" else o.cmLikes.toString()})")
                    later(2000) {
                        val rt = svc.rootInActiveWindow
                        var ok = false
                        if (rt != null) for (x in Screen.ordered(rt)) {
                            val dd = Screen.norm(x.contentDescription)
                            if (!dd.contains("comment") && !dd.contains("yorum")) continue
                            val b = Rect(); x.getBoundsInScreen(b)
                            if (Math.abs(b.centerY() - y) < 200 && (dd.contains("unlike comment") || dd.startsWith("liked") || dd.contains("vazgeç"))) ok = true
                        }
                        if (ok) { StoryStore.tgCmLiked++; Limits.hit("cmlike"); StoryStore.version++; cmLikeFails = 0 }
                        else { cmLikeFails++; if (cmLikeFails >= 4) log("ardıcıl 4 şərh bəyənməsi təsdiqlənmədi, şərh bəyənməsi dayandırıldı (Instagram limiti ola bilər)") }
                        later(rnd(800, 1800).toLong()) { stepRef() }
                    }
                    return true
                }
                return false
            }
            fun step() {
                val root = svc.rootInActiveWindow
                if (root == null) { later(1500) { step() }; return }
                if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
                if (scrolls == 0) dump(root, "tag-serh-siyahi")
                val u = Screen.commentUsers(root, hh())
                if (wantNames) for (nm in pick(u)) if (addPerson(nm, owner)) added++
                StoryStore.tgNames = people.size
                if (likeOne(root)) { idle = 0; return }
                // siyahının sonu: yeni ad çıxmırsa (2 dəfə ardıcıl) skroll bitir
                if (u.all.any { seenAll.add(it) }) idle = 0 else idle++
                val needMore = (wantNames && added < o.perPost) ||
                    (o.cmLike && (cmCol || liked < o.cmLikes) && cmLikeFails < 4 && !Feat.locked("cmlike") && !Limits.full("cmlike"))
                if (needMore && scrolls < maxScroll && u.all.isNotEmpty() && idle < 2) {
                    scrolls++
                    scrollSheet(root)
                    later(rnd(1600, 2400).toLong()) { step() }
                    return
                }
                log("şərhlər: toplanan ad cəmi ${people.size} (bu postdan +$added), bəyənilən şərh $liked" + (if (storyOnly) ", storisiz keçilən cəmi ${StoryStore.tgNoStory}" else ""))
                closeSheet(after)
            }
            stepRef = { step() }
            sheetPulled = false
            val rt = svc.rootInActiveWindow
            val btn = rt?.let { commentBtn(it, cur.heart, cur.reels) }
            if (btn == null) { log("şərh düyməsi tapılmadı (siyahı üçün)"); after(); return }
            svc.tapAt(btn)
            later(2600) { fullSheet(0) { later(600) { step() } } }
        }
        val wantComments = o.commenters || o.cmLike
        val afterLikers = { if (wantComments) readComments { later(500) { done() } } else done() }
        if (o.likers) readLikers { later(500) { afterLikers() } } else afterLikers()
    }

    private var sheetPulled = false

    /** Alt pəncərənin (şərh / bəyənənlər) siyahısı: ən aşağıdan başlayan böyük skroll olunan element. */
    private fun sheetList(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val rb = Rect()
        var best: AccessibilityNodeInfo? = null
        var top = -1
        for (n in Screen.ordered(root)) {
            if (!n.isScrollable) continue
            n.getBoundsInScreen(rb)
            if (rb.width() < ww() * 0.8 || rb.height() < hh() * 0.12 || rb.top > hh() * 0.9) continue
            if (rb.top > top) { top = rb.top; best = n }
        }
        return best
    }

    private fun sheetTop(root: AccessibilityNodeInfo): Int {
        val n = sheetList(root) ?: return -1
        val r = Rect(); n.getBoundsInScreen(r); return r.top
    }

    /** Yarımçıq açılmış pəncərəni tam açır (ən çox 3 cəhd), sonra [then]. */
    private fun fullSheet(tries: Int, then: () -> Unit) {
        val root = svc.rootInActiveWindow
        if (root == null) { then(); return }
        val top = sheetTop(root)
        if (top < 0 || top <= hh() * 0.28 || tries >= 3) { then(); return }
        log("pəncərə yarımçıq açıqdır (yuxarı kənar ${top * 100 / hh()}%), tam açılır (cəhd ${tries + 1})")
        val y = (top / hh().toFloat()) + (if (tries == 1) -0.025f else 0.05f)
        svc.swipeFrac(y.coerceIn(0.2f, 0.9f), 0.05f, 550)
        later(1500) { fullSheet(tries + 1, then) }
    }

    /** Siyahını yalnız pəncərənin daxilində skroll edir (Reels-in növbətisinə keçməsin). */
    private fun scrollSheet(root: AccessibilityNodeInfo) {
        val ln = sheetList(root)
        if (ln != null && ln.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return
        if (ln != null) {
            val r = Rect(); ln.getBoundsInScreen(r)
            val h = hh().toFloat()
            svc.swipeFrac(((r.bottom - r.height() * 0.15f) / h).coerceIn(0.3f, 0.92f), ((r.top + r.height() * 0.3f) / h).coerceIn(0.1f, 0.8f), 500)
        } else svc.swipeFrac(0.78f, 0.38f, 500)
    }

    /** Açıq postda (link və ya hashtag) seçilmiş əməliyyatları edir. */
    private fun processOpen(res: LinkResult, firstDelay: Long, fin: () -> Unit) {
        fun tryOpen(tries: Int) {
            later(if (tries == 0) firstDelay else 2500L) {
                val root = svc.rootInActiveWindow
                if (root == null) { if (tries < 3) tryOpen(tries + 1) else { res.note = "ekran oxunmur"; fin() }; return@later }
                if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return@later }
                val cur = detect(root)
                if (cur == null) {
                    if (tries < 3) tryOpen(tries + 1) else { dump(root, "link-post-yox"); res.note = "post tapılmadı"; fin() }
                    return@later
                }
                res.owner = cur.owner
                if (blocked(root, cur)) { res.note = "qadağa qaydası (təsdiqlənmiş/sponsorlu/yazı)"; fin(); return@later }
                fun collect() {
                    if (!o.likers && !o.commenters && !o.cmLike) { fin(); return }
                    collectNames(cur, cur.owner) { fin() }
                }
                fun comment() {
                    if (!o.comment) { collect(); return }
                    val rt = svc.rootInActiveWindow
                    if (rt == null) { collect(); return }
                    svc.commentWriter.write(commentBtn(rt, cur.heart, cur.reels)) { ok -> res.commented = ok; later(1000) { collect() } }
                }
                if (o.like && !Feat.locked("like") && !Limits.full("plike") && isUnliked(Screen.norm(cur.heart.contentDescription))) {
                    svc.tapAt(cur.heart); res.liked = true; Limits.hit("plike")
                    later(1900) { comment() }
                } else comment()
            }
        }
        tryOpen(0)
    }

    /** Like tabı: hazırda açıq postun (profil postu və ya ana lent sətri [y]) altındakı şərhlərdən [n] dənəsini bəyənir. */
    fun likeCommentsHere(n: Int, y: Int, done: () -> Unit) {
        sec = svc.secName(); sink = LinkedHashSet(); cmLikeFails = 0; storyOnly = false; cmCol = false
        o = PostOpts(false, false, false, false, true, n.coerceIn(1, 30), 0)
        val root = svc.rootInActiveWindow
        if (root == null) { done(); return }
        var cur: Cur? = null
        if (y >= 0) {
            val r = Rect()
            val rail = detect(root)
            if (rail != null && rail.reels) cur = rail
            else {
                val heart = heartNodes(root).minByOrNull { h -> h.getBoundsInScreen(r); Math.abs(r.centerY() - y) }
                if (heart != null) {
                    val media = st.feedMedia(root, heart) ?: fallbackMedia(root, heart) ?: ""
                    cur = Cur(heart, false, ownerOf(root, heart), "f|" + media.substringBefore(",").trim(), media)
                }
            }
        } else cur = detect(root)
        if (cur == null) { log("şərh bəyənmə: post tapılmadı"); done(); return }
        val before = StoryStore.tgCmLiked
        collectNames(cur, cur.owner) {
            StoryStore.lkCmLiked += StoryStore.tgCmLiked - before
            StoryStore.version++
            done()
        }
    }

    /** Etkileşim modulu: bir post linkini açıb seçilmiş əməliyyatları edir. */
    fun actOnLink(url: String, opts: PostOpts, done: (LinkResult) -> Unit) {
        sec = "act"; o = opts; sink = LinkedHashSet(); cmLikeFails = 0; storyOnly = opts.onlyStory; cmCol = false
        val res = LinkResult()
        val cm0 = StoryStore.tgCmLiked
        fun fin() {
            res.names.addAll(sink)
            res.cmLiked = StoryStore.tgCmLiked - cm0
            done(res)
        }
        if (!svc.viewUri(url)) { res.note = "Instagram tətbiqi yoxdur"; fin(); return }
        processOpen(res, 7000L, ::fin)
    }

    /** Etkileşim modulu: hashtag səhifəsindən hələ işlənməmiş ilk postu/reels-i açıb əməliyyatları edir. */
    fun actOnTag(tag: String, opts: PostOpts, seen: (String) -> Boolean, mark: (String) -> Unit, done: (LinkResult) -> Unit) {
        sec = "act"; o = opts; sink = LinkedHashSet(); cmLikeFails = 0; storyOnly = opts.onlyStory; cmCol = false
        val res = LinkResult()
        val cm0 = StoryStore.tgCmLiked
        fun fin() {
            res.names.addAll(sink)
            res.cmLiked = StoryStore.tgCmLiked - cm0
            done(res)
        }
        val enc = Uri.encode(tag.replace(" ", ""))
        if (!svc.viewUri("https://www.instagram.com/explore/tags/$enc/")) { res.note = "Instagram tətbiqi yoxdur"; fin(); return }
        fun tileKey(n: AccessibilityNodeInfo): String {
            val d = n.contentDescription?.toString() ?: ""
            return d.substringBefore(" at row").trim().lowercase()
        }
        fun pick(tries: Int, scrolls: Int) {
            later(if (tries == 0) 7000L else 2500L) {
                val root = svc.rootInActiveWindow
                if (root == null) { if (tries < 4) pick(tries + 1, scrolls) else { res.note = "ekran oxunmur"; fin() }; return@later }
                if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return@later }
                val tl = tiles(root)
                if (tl.isEmpty()) {
                    if (tries >= 4) { dump(root, "tag-grid-yox"); res.note = "hashtag şəbəkəsi tapılmadı"; fin() } else pick(tries + 1, scrolls)
                    return@later
                }
                val tile = tl.firstOrNull { val k = tileKey(it); k.isNotEmpty() && !seen(k) }
                if (tile == null) {
                    if (scrolls >= 6) { res.note = "hashtagda yeni post qalmadı"; fin() }
                    else { svc.swipeFrac(0.78f, 0.35f, 500); pick(tries + 1, scrolls + 1) }
                    return@later
                }
                val key = tileKey(tile)
                mark(key)
                log("hashtag #$tag: $key açılır")
                svc.tapAt(tile)
                processOpen(res, 4000L, ::fin)
            }
        }
        pick(0, 0)
    }

    // ---------- postlardan sonra: sahib storiləri, adamlarla iş, follow, mesaj ----------
    private fun afterPosts() {
        val feed = when (origin) { "tag" -> ListStore.feedTag; "story" -> ListStore.feedStory; "like" -> ListStore.feedLike; else -> false }
        if (feed && people.isNotEmpty()) {
            val n = ListStore.add(people, "tab: " + (when (origin) { "tag" -> "hashtag"; "story" -> "stori-hashtag"; else -> "like-hashtag" }) + " (" + items.take(3).joinToString(",") + ")")
            log("siyahıya atıldı: +$n yeni ad (siyahı ${ListStore.size()})")
        }
        log("postlar bitdi: post=${StoryStore.tgPosts} bəyənmə=${StoryStore.tgLiked} şərh bəyənmə=${StoryStore.tgCmLiked} adam=${people.size} sahib=${owners.size}")
        ownerStories(0, if (c.story) owners.toList() else emptyList())
    }

    private fun ownerStories(i: Int, list: List<String>) {
        if (!running()) return
        if (i >= list.size) { peoplePass(0, capped()); return }
        val name = list[i]
        status("Sahib @$name storisi (${i + 1}/${list.size})")
        st.engageUser(name, true, false, false, false, c.pStoryLike, rnd(c.wMin, c.wMax)) {
            StoryStore.tgStories++
            later(delayMs()) { ownerStories(i + 1, list) }
        }
    }

    private fun capped(): List<String> {
        val l = people.toList()
        val mx = c.pplMax
        return if (mx > 0 && l.size > mx) l.take(mx) else l
    }

    private fun peoplePass(i: Int, list: List<String>) {
        if (!running()) return
        val doEngage = c.pStory || c.pPost
        if (!doEngage || i >= list.size) { followPass(); return }
        val name = list[i]
        status("@$name (${i + 1}/${list.size}): stori/post")
        val cmOk = StoryStore.cmList().isNotEmpty()
        val post = c.pPost
        st.engageUser(
            name, c.pStory, post, post, post, c.pStoryLike, rnd(c.wMin, c.wMax),
            comment = post && c.pPostCmt && cmOk,
            storyComment = c.pStory && c.pStoryCmt && cmOk
        ) {
            StoryStore.tgPeopleDone++
            StoryStore.version++
            later(delayMs()) { peoplePass(i + 1, list) }
        }
    }

    private fun followPass() {
        val fl = LinkedHashSet<String>()
        if (c.follow) fl.addAll(owners)
        if (c.pFollow) fl.addAll(people)
        val follow = fl.toList()
        val msg = if (c.pMsg) people.toList() else emptyList()
        val summary = "Bitdi: ${StoryStore.tgPosts} post, ${StoryStore.tgLiked} bəyənmə, ${StoryStore.cmDone} şərh, " +
            "${StoryStore.tgCmLiked} şərh bəyənmə, ${StoryStore.tgStories} sahib stori, ${StoryStore.tgPeopleDone} adamla iş" +
            (if (storyOnly) ", ${StoryStore.tgNoStory} storisiz keçildi" else "")
        DiagLog.log(sec, "$summary, follow: ${follow.size}, mesaj: ${msg.size}")
        if (follow.isEmpty() && msg.isEmpty()) { svc.finish(summary); return }
        if (msg.isNotEmpty()) {
            svc.afterFinish = {
                svc.keepAwake(true)
                val err = svc.sendBot.start(msg)
                if (err != null) { Store.statusText = err; Store.version++ }
            }
        }
        if (follow.isNotEmpty()) {
            log("follow mərhələsi: ${follow.size} ad")
            svc.startFollowNames(follow)
        } else {
            svc.finish("$summary. Mesaj mərhələsi başlayır (${msg.size} nəfər)")
        }
    }
}
