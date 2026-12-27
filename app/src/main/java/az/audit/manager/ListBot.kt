package az.audit.manager

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper

/**
 * "Siyahı" tabının işçisi.
 *  - Siyahıdakı (ListStore) işlənməmiş adamları bir-bir götürür; hər adamda yandırılmış əməliyyatlar ardıcıllıqla edilir:
 *    stori izlə → stori bəyən → 1-ci postu bəyən → şərh yaz → follow → mesaj. Hər əməliyyat ayrıca açar-dır.
 *  - Siyahı azaldıqda (ayar) hashtag(lar)dan və post linklərindən təzə adlar toplayır.
 * Alt-botlar (StoryBot.engageUser, FollowService follow, SendBot, TagBot toplayıcıları) olduğu kimi istifadə olunur,
 * limitlər (Limits) və funksiya kilidləri (Feat) onların içində və burada yoxlanılır.
 */
class ListBot(private val svc: FollowService) {

    private val sec = "list"
    private val wd = Handler(Looper.getMainLooper())
    @Volatile var active = false
    private var waiting = false
    private var collectOnly = false
    private var offlineSince = 0L
    private var failStreak = 0
    private val skip = HashSet<String>()
    private var fvSaved = false
    private var fvG = "all"; private var fvO = true; private var fvP = true
    private var okBefore = 0

    private fun log(m: String) = DiagLog.log(sec, m)
    private fun status(s: String) { Store.statusText = s; Store.version++ }
    private fun now() = System.currentTimeMillis()
    private fun rnd(lo: Int, hi: Int): Int { val a = lo.coerceAtLeast(0); return (a..maxOf(a, hi)).random() }
    private fun running() = active && Store.state == "running" && Store.mode == "act"

    private fun later(ms: Long, r: () -> Unit) {
        svc.schedule(ms) {
            try { if (running()) r() } catch (e: Exception) {
                log("XƏTA: ${e.javaClass.simpleName}: ${e.message}")
                end("Xəta: ${e.javaClass.simpleName}. Diaqnostika düyməsinə basıb faylı göndərin.", false)
            }
        }
    }

    private fun online(): Boolean = try {
        val cm = svc.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val n = cm.activeNetwork
        if (n == null) false else cm.getNetworkCapabilities(n)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: Exception) { true }

    /** Limit dolu və ya blok səbəbilə kilidli əməliyyatları maskadan çıxarır. */
    private fun effMask(): Int {
        var m = ListStore.mask()
        if (m and ListStore.FOL != 0 && (Feat.locked("follow") || Limits.full("follow"))) m = m and ListStore.FOL.inv()
        if (m and ListStore.STW != 0 && (Feat.locked("story") || Limits.full("swatch"))) m = m and ListStore.STW.inv()
        if (m and ListStore.STL != 0 && (Feat.locked("story") || Limits.full("slike"))) m = m and ListStore.STL.inv()
        if (m and ListStore.PLK != 0 && (Feat.locked("like") || Limits.full("plike"))) m = m and ListStore.PLK.inv()
        if (m and ListStore.MSG != 0 && (Feat.locked("dm") || Limits.full("dm"))) m = m and ListStore.MSG.inv()
        if (m and ListStore.CMT != 0 && (Feat.locked("comment") || Limits.full("comment"))) m = m and ListStore.CMT.inv()
        return m
    }

    // ---------- follow filtrləri (müvəqqəti) ----------
    private fun applyFollowFilters() {
        if (!fvSaved) { fvG = Store.gender; fvO = Store.allowOpen; fvP = Store.allowPrivate; fvSaved = true }
        Store.gender = ListStore.fGender; Store.allowOpen = ListStore.fOpen; Store.allowPrivate = ListStore.fPrivate
    }

    private fun restoreFollowFilters() {
        if (!fvSaved) return
        Store.gender = fvG; Store.allowOpen = fvO; Store.allowPrivate = fvP
        fvSaved = false
    }

    // ---------- başlatma / dayandırma ----------
    fun start(onlyCollect: Boolean): String? {
        if (Store.state != "idle") return "Əvvəlcə STOP basın, sonra yenidən başladın"
        if (onlyCollect) {
            if (!ListStore.hasCollectors()) return "Toplamaq üçün hashtag və ya post linki yazın"
            if (ListStore.room() == 0) return "Siyahı doludur (${ListStore.CAP} ad). Əvvəl təmizləyin"
            if (!ListStore.cLikers && !ListStore.cCommenters) return "Bəyənənlər və/və ya şərh yazanları seçin"
        } else {
            if (ListStore.mask() == 0) return "Ən azı bir əməliyyatı yandırın (follow, stori, post, mesaj, şərh)"
            if (ListStore.size() == 0 && !(ListStore.rOn && ListStore.hasCollectors())) return "Siyahı boşdur. Ad əlavə edin və ya toplayın"
            if (ListStore.aComment && StoryStore.cmList().isEmpty()) return "Şərh üçün Ayarlar-da ən azı bir şablon yazın"
            if (ListStore.aMsg && StoryStore.smMessages().isEmpty()) return "Mesaj üçün MESAJ tabında mətn yazın"
        }
        restoreFollowFilters()
        collectOnly = onlyCollect
        failStreak = 0; offlineSince = 0; waiting = false
        skip.clear()
        Recorder.stop()
        StoryStore.likeMode = false
        svc.browseBot.reset()
        svc.keepAwake(true)
        Store.mode = "act"
        Store.state = "running"
        active = true
        status(if (onlyCollect) "Siyahı: toplama başlayır" else "Siyahı: iş başlayır")
        log("START ${if (onlyCollect) "(yalnız toplama)" else ""} siyahı=${ListStore.size()} gözləyən=${ListStore.pendingCount(ListStore.mask())} " +
            "follow=${ListStore.aFollow}(${ListStore.fGender},açıq=${ListStore.fOpen},qapalı=${ListStore.fPrivate}) post=${ListStore.aPost} " +
            "stori=${ListStore.aStory} storibəyən=${ListStore.aStoryLike} mesaj=${ListStore.aMsg} şərh=${ListStore.aComment} " +
            "yenilə=${ListStore.rOn}(<${ListStore.rBelow}, gündə ${ListStore.rMaxDay}) hashtag=${ListStore.tags().size} link=${ListStore.links().size}")
        startWatchdog()
        svc.schedule(1500) { tick() }
        return null
    }

    fun halt() {
        if (!active) return
        active = false
        waiting = false
        wd.removeCallbacksAndMessages(null)
        restoreFollowFilters()
        log("istifadəçi dayandırdı")
    }

    private fun end(msg: String, completed: Boolean) {
        if (!active) return
        active = false
        waiting = false
        wd.removeCallbacksAndMessages(null)
        restoreFollowFilters()
        log("BİTDİ: $msg | adam=${ListStore.sPeople} follow=${ListStore.sFol} stori=${ListStore.sSt} post=${ListStore.sPost} mesaj=${ListStore.sMsg} şərh=${ListStore.sCm} toplanan=${ListStore.sCollected}")
        svc.finish(msg)
    }

    private fun startWatchdog() {
        wd.removeCallbacksAndMessages(null)
        wd.postDelayed(object : Runnable {
            override fun run() {
                if (!active) return
                try {
                    if (waiting && Store.state == "idle" && svc.afterFinish == null && Store.mode != "act") {
                        subFinished?.invoke(false)
                    } else if (!waiting && Store.state == "idle") {
                        log("alt-bot qəfil dayandırdı: ${Store.statusText}")
                        end("Siyahı işi gözlənilmədən dayandı: ${Store.statusText}. START ilə davam edə bilərsən.", false)
                        return
                    }
                } catch (e: Exception) { log("nəzarətçi xətası: ${e.javaClass.simpleName}") }
                wd.postDelayed(this, 20000L)
            }
        }, 20000L)
    }

    // ---------- əsas dövr ----------
    private fun tick() {
        if (!running()) return
        if (!online()) {
            val t = now()
            if (offlineSince == 0L) { offlineSince = t; log("internet yoxdur, gözlənilir") }
            if (t - offlineSince > 5 * 60000L) { end("İnternet kəsildi — təhlükəsiz dayandırıldı. İnternet gələndə START ilə davam edin.", false); return }
            status("İnternet yoxdur, gözlənilir…")
            svc.schedule(15000) { tick() }
            return
        }
        offlineSince = 0

        if (collectOnly) {
            collectRound { added -> end("Toplama bitdi: +$added yeni ad (siyahıda ${ListStore.size()})", true) }
            return
        }

        val m = effMask()
        if (m == 0) { end("Seçilmiş əməliyyatların hamısı limitdədir və ya bloklanıb. Limitlər bölməsinə baxın.", false); return }
        val pend = ListStore.pending(m).filter { it !in skip }

        // siyahı azalıbsa təzə adlar topla
        if (ListStore.rOn && ListStore.hasCollectors() && pend.size < ListStore.rBelow &&
            ListStore.refillsToday() < ListStore.rMaxDay && ListStore.room() > 0
        ) {
            ListStore.refillHit()
            log("siyahı azalıb (${pend.size} < ${ListStore.rBelow}), yeniləmə ${ListStore.refillsToday()}/${ListStore.rMaxDay}")
            status("Siyahı azalıb — təzə adlar toplanır")
            collectRound { added ->
                log("yeniləmə bitdi: +$added ad")
                later(3000) { tick() }
            }
            return
        }
        if (pend.isEmpty()) { end("Siyahıda işlənməmiş ad qalmadı (işlənən: ${ListStore.sPeople})", true); return }
        person(pend[0], m)
    }

    // ---------- bir adam: ardıcıl əməliyyatlar ----------
    private fun person(name: String, m: Int) {
        val f = ListStore.flags(name)
        val need = m and f.inv()
        status("@$name (gözləyən ${ListStore.pendingCount(m)} · siyahı ${ListStore.size()})")
        log("adam @$name: lazım=${ListStore.flagText(need)} əvvəl=${ListStore.flagText(f)}")

        val stories = need and (ListStore.STW or ListStore.STL) != 0
        val likeStory = need and ListStore.STL != 0
        val post = need and ListStore.PLK != 0
        val cmt = need and ListStore.CMT != 0 && StoryStore.cmList().isNotEmpty()
        val cm0 = StoryStore.cmDone

        fun afterEngage() {
            if (!running()) return
            followStep(name, need) {
                messageStep(name, need) {
                    ListStore.mark(name, ListStore.DONE)
                    ListStore.sPeople++
                    failStreak = 0
                    Store.version++
                    val gap = (rnd(ListStore.gapMin.coerceAtLeast(5), maxOf(ListStore.gapMin.coerceAtLeast(5), ListStore.gapMax)) * 1000L *
                        (0.8 + Math.random() * 0.4)).toLong()
                    status("Növbəti adam ~${gap / 1000} san sonra · siyahı ${ListStore.size()}")
                    later(gap) { tick() }
                }
            }
        }

        if (stories || post || cmt) {
            svc.storyBot.engageUser(
                name, stories, post, post, post, likeStory, rnd(ListStore.wMin, ListStore.wMax),
                comment = cmt, storyComment = false
            ) {
                var bits = 0
                if (need and ListStore.STW != 0) bits = bits or ListStore.STW
                if (need and ListStore.STL != 0) bits = bits or ListStore.STL
                if (post) bits = bits or ListStore.PLK
                if (cmt) bits = bits or ListStore.CMT
                if (bits != 0) ListStore.mark(name, bits)
                if (stories) ListStore.sSt++
                if (post) ListStore.sPost++
                val c = StoryStore.cmDone - cm0
                if (c > 0) ListStore.sCm += c
                log("@$name: stori/post/şərh bitdi (stori=$stories bəyən=$likeStory post=$post şərh=$cmt yazılan=$c)")
                later(rnd(2, 5) * 1000L) { afterEngage() }
            }
        } else afterEngage()
    }

    // ---------- alt-bot gözləmə (follow / mesaj) ----------
    private var subFinished: ((Boolean) -> Unit)? = null

    private fun runSub(label: String, start: () -> String?, done: (Boolean) -> Unit) {
        waiting = true
        var fired = false
        val fin: (Boolean) -> Unit = fin@{ ok ->
            if (fired) return@fin
            fired = true
            subFinished = null
            if (!waiting || !active) return@fin
            waiting = false
            svc.afterFinish = null
            svc.softAbort = null
            restoreFollowFilters()
            val low = Store.statusText.lowercase()
            val bad = !ok || low.contains("məhdud") || low.contains("xəta")
            Store.mode = "act"
            Store.state = "running"
            svc.keepAwake(true)
            log("$label bitdi (${if (bad) "xəta/limit ilə" else "normal"}): ${Store.statusText}")
            done(!bad)
        }
        subFinished = fin
        svc.afterFinish = { fin(true) }
        svc.softAbort = { fin(false) }
        val err = start()
        if (err != null || Store.state != "running") {
            log("$label başlamadı: ${err ?: Store.statusText}")
            fin(false)
        }
    }

    private fun followStep(name: String, need: Int, next: () -> Unit) {
        if (need and ListStore.FOL == 0 || !running()) { next(); return }
        applyFollowFilters()
        okBefore = Store.okCount
        runSub("follow", { svc.startFollowNames(listOf(name)); null }) { ok ->
            if (ok) {
                ListStore.mark(name, ListStore.FOL)
                if (Store.okCount > okBefore) ListStore.sFol++
            } else { skip.add(name); failStreak++ }
            if (failStreak >= 4) { end("Ardıcıl xətalar — təhlükəsizlik üçün dayandırıldı. Diaqnostika faylını göndərin.", false); return@runSub }
            later(rnd(3, 8) * 1000L) { next() }
        }
    }

    private fun messageStep(name: String, need: Int, next: () -> Unit) {
        if (need and ListStore.MSG == 0 || !running()) { next(); return }
        if (StoryStore.smWas(name)) { ListStore.mark(name, ListStore.MSG); next(); return }
        val sent0 = StoryStore.smDone
        runSub("mesaj", { svc.sendBot.start(listOf(name)) }) { ok ->
            if (ok) {
                ListStore.mark(name, ListStore.MSG)
                if (StoryStore.smDone > sent0 || StoryStore.smDone > 0) ListStore.sMsg++
            } else { skip.add(name); failStreak++ }
            if (failStreak >= 4) { end("Ardıcıl xətalar — təhlükəsizlik üçün dayandırıldı. Diaqnostika faylını göndərin.", false); return@runSub }
            later(rnd(3, 8) * 1000L) { next() }
        }
    }

    // ---------- toplama: hashtag(lar) və post linkləri ----------
    private fun collectOpts() = TagBot.PostOpts(
        like = false, comment = false,
        likers = ListStore.cLikers, commenters = ListStore.cCommenters,
        cmLike = false, cmLikes = 1,
        perPost = ListStore.cPerPost.coerceIn(5, 300), onlyStory = ListStore.cOnlyStory
    )

    private fun collectRound(done: (Int) -> Unit) {
        val tags = ListStore.tags()
        val links = ListStore.links().filter { !ListStore.linkDone(it) }
        var added = 0
        var fails = 0

        fun take(r: TagBot.LinkResult, src: String) {
            val all = LinkedHashSet<String>(r.names)
            r.owner?.let { all.add(it) }
            val n = ListStore.add(all, src)
            added += n
            ListStore.sCollected += n
            log("toplama [$src]: tapılan=${all.size} yeni=$n siyahı=${ListStore.size()} ${r.note}")
            status("Toplanır: $src · yeni +$added · siyahı ${ListStore.size()}")
        }

        fun linkStep(i: Int) {
            if (!running()) return
            if (i >= links.size || ListStore.room() == 0) { done(added); return }
            val url = links[i]
            log("link açılır: $url")
            svc.tagBot.actOnLink(url, collectOpts()) { r ->
                ListStore.linkMark(url)
                take(r, "link: " + url.substringAfter("instagram.com/").trimEnd('/').take(28))
                later(rnd(ListStore.gapMin.coerceAtLeast(5), maxOf(ListStore.gapMin.coerceAtLeast(5), ListStore.gapMax)) * 1000L) { linkStep(i + 1) }
            }
        }

        fun tagStep(ti: Int, pi: Int) {
            if (!running()) return
            if (ti >= tags.size || ListStore.room() == 0) { linkStep(0); return }
            if (pi >= ListStore.cPosts.coerceIn(1, 30)) { tagStep(ti + 1, 0); return }
            val tag = tags[ti]
            val seen = ListStore.seenKeys(tag)
            svc.tagBot.actOnTag(tag, collectOpts(), { seen.contains(it) }, { seen.add(it); ListStore.addSeen(tag, it) }) { r ->
                take(r, "#$tag")
                if (r.note.isNotEmpty()) {
                    fails++
                    if (r.note.contains("qalmadı") || fails >= 3) { fails = 0; later(4000) { tagStep(ti + 1, 0) } ; return@actOnTag }
                } else fails = 0
                later(rnd(ListStore.gapMin.coerceAtLeast(5), maxOf(ListStore.gapMin.coerceAtLeast(5), ListStore.gapMax)) * 1000L) { tagStep(ti, pi + 1) }
            }
        }

        if (tags.isEmpty() && links.isEmpty()) { done(0); return }
        tagStep(0, 0)
    }
}
