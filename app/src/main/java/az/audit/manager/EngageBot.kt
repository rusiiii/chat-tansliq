package az.audit.manager

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper

/**
 * Etkileşim modulu: seans müddəti ərzində (məs. 2 saat) təsadüfi, limitli və fasilələrlə
 * ana lent, storilər, post linkləri, adamlar və follow üzrə iş görür.
 * Hər fəaliyyət mövcud botlardan istifadə edir (BrowseBot, TagBot, StoryBot, FollowService).
 * Seans vəziyyəti EngageStore-da saxlanılır; internet kəsilərsə təhlükəsiz dayanır.
 */
class EngageBot(private val svc: FollowService) {

    private val sec = "act"
    private val wd = Handler(Looper.getMainLooper())
    @Volatile var active = false
    private var waitingSub = false
    private var once: String? = null
    private var lastAction = ""
    private var nextBreakAt = 0L
    private var consecFails = 0
    private var cooldowns = 0
    private var idleRounds = 0
    private var offlineSince = 0L
    private var subCount = 0

    private val H = 3600_000L
    private val D = 24 * 3600_000L

    private fun log(m: String) = DiagLog.log(sec, m)
    private fun status(s: String) { Store.statusText = s; Store.version++ }
    private fun now() = System.currentTimeMillis()
    private fun rnd(lo: Int, hi: Int): Int { val a = lo.coerceAtLeast(0); return (a..maxOf(a, hi)).random() }
    private fun running() = active && Store.state == "running" && Store.mode == "act"

    private fun later(ms: Long, r: () -> Unit) {
        svc.schedule(ms) {
            try { if (running()) r() } catch (e: Exception) {
                log("XƏTA: ${e.javaClass.simpleName}: ${e.message}")
                afterAction(lastAction, false, "daxili xəta: ${e.javaClass.simpleName}")
            }
        }
    }

    // ---------- yardımçılar ----------
    fun parseLinks(): List<String> = EngageStore.parseLinks()

    private fun nextLink(): String? = parseLinks().firstOrNull { !EngageStore.linkDone(it) }

    private fun templatesOk() = StoryStore.cmList().isNotEmpty()
    private fun likeOk() = !Feat.locked("like") && !Limits.full("plike") && EngageStore.tsCount("tsLike", H) < EngageStore.capLikeH && EngageStore.tsCount("tsLike", D) < EngageStore.capLikeD
    private fun cmOk() = !Feat.locked("comment") && !Limits.full("comment") && templatesOk() && EngageStore.tsCount("tsCm", H) < EngageStore.capCmH && EngageStore.tsCount("tsCm", D) < EngageStore.capCmD
    private fun stOk() = !Feat.locked("story") && !Limits.full("swatch") && EngageStore.tsCount("tsSt", H) < EngageStore.capStH
    private fun folRoom(): Int = if (Feat.locked("follow") || Limits.full("follow")) 0 else minOf(
        EngageStore.capFolH - EngageStore.tsCount("tsFol", H),
        EngageStore.capFolD - EngageStore.tsCount("tsFol", D)
    )

    fun leftMs(): Long = (EngageStore.endAt - now()).coerceAtLeast(0L)
    fun leftText(): String {
        val m = leftMs() / 60000
        return if (m >= 60) "${m / 60} saat ${m % 60} dəq" else "$m dəq"
    }

    private fun online(): Boolean {
        return try {
            val cm = svc.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val n = cm.activeNetwork
            if (n == null) false else {
                val c = cm.getNetworkCapabilities(n)
                c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            }
        } catch (e: Exception) { true }
    }

    private fun anyActionEnabled() = EngageStore.fdOn || EngageStore.stOn || EngageStore.lnOn || EngageStore.ppOn || EngageStore.flOn ||
        EngageStore.htOn || EngageStore.hvOn

    private fun harvestDue() = EngageStore.hvOn && EngageStore.hvW > 0 && (EngageStore.hvViewers || EngageStore.hvDm) &&
        (once != null || now() - EngageStore.hvLast > EngageStore.hvEveryMin * 60000L)

    // ---------- follow filtrləri (müvəqqəti, sonra Follow tabının ayarları bərpa olunur) ----------
    private fun applyFollowFilters() {
        if (!EngageStore.fvSaved) {
            EngageStore.fvG = Store.gender; EngageStore.fvO = Store.allowOpen; EngageStore.fvP = Store.allowPrivate
            EngageStore.fvSaved = true
        }
        Store.gender = EngageStore.flGender
        Store.allowOpen = EngageStore.flOpen
        Store.allowPrivate = EngageStore.flPrivate
        log("follow filtri: cins=${Store.gender} açıq=${Store.allowOpen} qapalı=${Store.allowPrivate}")
    }

    private fun restoreFollowFilters() {
        if (!EngageStore.fvSaved) return
        Store.gender = EngageStore.fvG; Store.allowOpen = EngageStore.fvO; Store.allowPrivate = EngageStore.fvP
        EngageStore.fvSaved = false
    }

    // ---------- başlatma ----------
    /** [resume] true: yarımçıq seansı qalan vaxtla davam etdir. [onceAction]: yalnız bir fəaliyyəti bir dəfə sına. */
    fun start(resume: Boolean, onceAction: String? = null): String? {
        if (Store.state != "idle") return "Əvvəlcə STOP basın, sonra yenidən başladın"
        if (onceAction == null && !anyActionEnabled()) return "Ən azı bir fəaliyyət bloku seçin"
        if (onceAction == null && EngageStore.sessMin <= 0) return "Seans müddətini yazın (dəqiqə)"
        if ((EngageStore.fdComment || EngageStore.lnComment || EngageStore.ppPostCmt || EngageStore.ppStoryCmt) && !templatesOk()) {
            return "Şərh üçün Ayarlar-da ən azı bir şablon yazın"
        }
        if (onceAction == "link" && nextLink() == null) return "Növbədə işlənməmiş post linki yoxdur"
        if (onceAction == "people" && EngageStore.poolSize() == 0) return "Adam siyahısı boşdur (əvvəl link postu işlənməlidir)"
        if (onceAction == "follow" && EngageStore.folSize() == 0) return "Follow növbəsi boşdur"
        if (onceAction == "tag" && EngageStore.htName().isEmpty()) return "Hashtag yazın"
        if (onceAction == "harvest" && !(EngageStore.hvViewers || EngageStore.hvDm)) return "Mənbələrdən ən azı birini seçin"
        restoreFollowFilters()
        once = onceAction
        if (onceAction != null) {
            EngageStore.endAt = now() + 20 * 60000L
            EngageStore.startedAt = now()
        } else if (resume && EngageStore.resumable && EngageStore.endAt > now()) {
            log("seans bərpa olunur, qalan ${leftText()}")
        } else {
            EngageStore.endAt = now() + EngageStore.sessMin * 60000L
            EngageStore.startedAt = now()
            EngageStore.resetStats()
            EngageStore.linkReset()
        }
        EngageStore.resumable = onceAction == null
        consecFails = 0; cooldowns = 0; idleRounds = 0; offlineSince = 0; waitingSub = false; subCount = 0
        lastAction = ""
        nextBreakAt = now() + rnd(EngageStore.brkEveryMin, EngageStore.brkEveryMax) * 60000L
        Recorder.stop()
        StoryStore.likeMode = false
        svc.browseBot.reset()
        svc.keepAwake(true)
        Store.mode = "act"
        Store.state = "running"
        active = true
        status("Etkileşim başlayır")
        log("START ${if (onceAction != null) "(sınaq: $onceAction)" else "(seans ${EngageStore.sessMin} dəq, qalan ${leftText()})"} " +
            "lent=${EngageStore.fdOn}/${EngageStore.fdW} stori=${EngageStore.stOn}/${EngageStore.stW} link=${EngageStore.lnOn}/${EngageStore.lnW}(${parseLinks().size} link) " +
            "hashtag=${EngageStore.htOn}/${EngageStore.htW}(#${EngageStore.htName()}) mənbə=${EngageStore.hvOn}/${EngageStore.hvW} " +
            "adam=${EngageStore.ppOn}/${EngageStore.ppW} follow=${EngageStore.flOn}/${EngageStore.flW} " +
            "limit/saat: like=${EngageStore.capLikeH} şərh=${EngageStore.capCmH} follow=${EngageStore.capFolH}")
        startWatchdog()
        svc.schedule(1500) { tick() }
        return null
    }

    /** STOP basıldıqda FollowService.stopAll() çağırır. Seans saxlanılır (vaxt qalıbsa bərpa oluna bilər). */
    fun halt() {
        if (!active) return
        active = false
        waitingSub = false
        wd.removeCallbacksAndMessages(null)
        restoreFollowFilters()
        log("istifadəçi dayandırdı (qalan ${leftText()})")
        if (once != null) EngageStore.resumable = false
        once = null
    }

    private fun end(msg: String, completed: Boolean) {
        if (!active) return
        active = false
        waitingSub = false
        wd.removeCallbacksAndMessages(null)
        restoreFollowFilters()
        EngageStore.resumable = !completed && once == null && EngageStore.endAt > now()
        if (completed && once == null) EngageStore.endAt = 0L
        once = null
        log("BİTDİ: $msg | fəaliyyət=${EngageStore.sActs} bəyənmə=${EngageStore.sLikes} şərh=${EngageStore.sCm} follow=${EngageStore.sFol} stori=${EngageStore.sSt} link=${EngageStore.sLinks} adam=${EngageStore.sPeople} xəta=${EngageStore.sFails}")
        svc.finish(msg)
    }

    // ---------- nəzarətçi: alt-bot qəfil bitərsə seans ilişib qalmasın ----------
    private fun startWatchdog() {
        wd.removeCallbacksAndMessages(null)
        wd.postDelayed(object : Runnable {
            override fun run() {
                if (!active) return
                try {
                    if (waitingSub && Store.state == "idle" && svc.afterFinish == null && Store.mode != "act") {
                        val low = Store.statusText.lowercase()
                        subDone(!(low.contains("xəta") || low.contains("məhdud")))
                    } else if (!waitingSub && Store.state == "idle") {
                        log("alt-bot seansı qəfil dayandırdı: ${Store.statusText}")
                        end("Seans gözlənilmədən dayandı: ${Store.statusText}. START ilə davam edə bilərsən.", false)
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
        val t = now()
        if (t >= EngageStore.endAt) { end("Seans vaxtı bitdi", true); return }
        if (!online()) { offlineWait(); return }
        offlineSince = 0
        if (once == null && EngageStore.brkOn && t >= nextBreakAt) { startBreak(); return }
        val act = choose()
        if (act == null) { idleWait(); return }
        idleRounds = 0
        lastAction = act
        status("Etkileşim: ${label(act)} · qalan ${leftText()}")
        log("seçildi: $act (qalan ${leftText()})")
        try { runAction(act) } catch (e: Exception) {
            log("XƏTA $act: ${e.javaClass.simpleName}: ${e.message}")
            afterAction(act, false, "xəta: ${e.javaClass.simpleName}")
        }
    }

    private fun label(a: String) = when (a) {
        "feed" -> "ana lent"; "story" -> "stori izləmə"; "link" -> "post linki"
        "people" -> "adamlar"; "follow" -> "follow"; "tag" -> "hashtag"; "harvest" -> "mənbə yığımı"; else -> a
    }

    private fun offlineWait() {
        val t = now()
        if (offlineSince == 0L) { offlineSince = t; log("internet yoxdur, gözlənilir") }
        if (t - offlineSince > EngageStore.offMin * 60000L) {
            end("İnternet kəsildi — təhlükəsiz dayandırıldı. Seans saxlanıldı, internet gələndə START ilə davam edə bilərsən.", false)
            return
        }
        status("İnternet yoxdur, gözlənilir… (${(t - offlineSince) / 1000} san)")
        svc.schedule(15000) { tick() }
    }

    private fun startBreak() {
        val len = rnd(EngageStore.brkLenMin, EngageStore.brkLenMax).coerceAtLeast(1)
        val ms = minOf(len * 60000L, leftMs())
        nextBreakAt = now() + ms + rnd(EngageStore.brkEveryMin, EngageStore.brkEveryMax) * 60000L
        log("fasilə: $len dəq")
        status("Fasilə: ~$len dəq · qalan ${leftText()}")
        svc.schedule(ms.coerceAtLeast(5000L)) { tick() }
    }

    private fun idleWait() {
        idleRounds++
        val canFeed = EngageStore.fdOn && EngageStore.fdW > 0
        val canStory = EngageStore.stOn && EngageStore.stW > 0 && stOk()
        val workLeft = canFeed || canStory ||
            (EngageStore.lnOn && nextLink() != null) || (EngageStore.ppOn && EngageStore.poolSize() > 0) ||
            (EngageStore.flOn && EngageStore.folSize() > 0) || (EngageStore.htOn && EngageStore.htName().isNotEmpty()) || EngageStore.hvOn
        if (!workLeft && idleRounds >= 2) { end("Görüləcək iş qalmadı (link və adam növbəsi boşdur)", true); return }
        val ms = rnd(60, 180) * 1000L
        log("hazırda uyğun fəaliyyət yoxdur (limit və ya boş növbə), ${ms / 1000} san gözlənilir")
        status("Limit və ya boş növbə — gözlənilir · qalan ${leftText()}")
        svc.schedule(ms) { tick() }
    }

    /** Çəkili təsadüfi seçim; son fəaliyyət təkrarlanmasın. */
    private fun choose(): String? {
        if (once != null) return once
        val c = ArrayList<Pair<String, Int>>()
        if (EngageStore.fdOn && EngageStore.fdW > 0) c.add("feed" to EngageStore.fdW)
        if (EngageStore.stOn && EngageStore.stW > 0 && stOk()) c.add("story" to EngageStore.stW)
        if (EngageStore.lnOn && EngageStore.lnW > 0 && nextLink() != null) c.add("link" to EngageStore.lnW)
        if (EngageStore.ppOn && EngageStore.ppW > 0 && EngageStore.poolSize() > 0 && (EngageStore.ppStory || EngageStore.ppPost)) c.add("people" to EngageStore.ppW)
        if (EngageStore.flOn && EngageStore.flW > 0 && EngageStore.folSize() > 0 && folRoom() > 0) c.add("follow" to EngageStore.flW)
        if (EngageStore.htOn && EngageStore.htW > 0 && EngageStore.htName().isNotEmpty()) c.add("tag" to EngageStore.htW)
        if (harvestDue()) c.add("harvest" to EngageStore.hvW)
        if (c.isEmpty()) return null
        val pool = if (c.size > 1) c.filter { it.first != lastAction }.ifEmpty { c } else c
        var r = (1..pool.sumOf { it.second.coerceAtLeast(1) }).random()
        for ((n, w) in pool) { r -= w.coerceAtLeast(1); if (r <= 0) return n }
        return pool.last().first
    }

    // ---------- fəaliyyətlər ----------
    private fun runAction(a: String) {
        when (a) {
            "feed" -> {
                val cm0 = StoryStore.cmDone
                val cfg = BrCfg(
                    stories = false, feed = true, followers = false,
                    like = EngageStore.fdLike && likeOk(), comment = EngageStore.fdComment && cmOk(),
                    durMin = EngageStore.fdDurMin, durMax = EngageStore.fdDurMax, frameMin = 3, frameMax = 6,
                    stMin = 1, stMax = 1, lkMin = EngageStore.fdLkMin, lkMax = EngageStore.fdLkMax,
                    prob = EngageStore.fdProb, folMin = 1, folMax = 1
                )
                svc.browseBot.runCfg("act", cfg) {
                    val lk = svc.browseBot.lastLiked
                    EngageStore.sLikes += lk; EngageStore.tsAdd("tsLike", lk)
                    val cm = StoryStore.cmDone - cm0
                    EngageStore.sCm += cm; EngageStore.tsAdd("tsCm", cm)
                    log("lent bitdi: bəyənmə=$lk şərh=$cm")
                    afterAction("feed", true, "")
                }
            }
            "story" -> {
                val cfg = BrCfg(
                    stories = true, feed = false, followers = false,
                    like = EngageStore.stLike && likeOk(), comment = false,
                    durMin = 40, durMax = 140, frameMin = EngageStore.stFrMin, frameMax = EngageStore.stFrMax,
                    stMin = EngageStore.stMin, stMax = EngageStore.stMax, lkMin = 1, lkMax = 1,
                    prob = EngageStore.stProb, folMin = 1, folMax = 1
                )
                svc.browseBot.runCfg("act", cfg) {
                    val sv = svc.browseBot.lastStories
                    val lk = svc.browseBot.lastLiked
                    EngageStore.sSt += sv; EngageStore.tsAdd("tsSt", sv)
                    EngageStore.sLikes += lk; EngageStore.tsAdd("tsLike", lk)
                    log("stori bitdi: baxılan=$sv bəyənmə=$lk")
                    afterAction("story", true, "")
                }
            }
            "link" -> linkAction()
            "tag" -> tagAction()
            "harvest" -> harvestAction()
            "people" -> peopleAction()
            "follow" -> followAction()
            else -> afterAction(a, false, "naməlum fəaliyyət")
        }
    }

    private fun linkOpts() = TagBot.PostOpts(
        like = EngageStore.lnLike && likeOk(), comment = EngageStore.lnComment && cmOk(),
        likers = EngageStore.lnLikers, commenters = EngageStore.lnCommenters,
        cmLike = EngageStore.lnCmLike && likeOk(), cmLikes = EngageStore.lnCmLikes.coerceIn(1, 30),
        perPost = EngageStore.lnPerPost.coerceIn(1, 100)
    )

    private fun applyPostResult(kind: String, r: TagBot.LinkResult) {
        EngageStore.sLinks++
        val lk = (if (r.liked) 1 else 0) + r.cmLiked
        EngageStore.sLikes += lk; EngageStore.tsAdd("tsLike", lk)
        if (r.commented) { EngageStore.sCm++; EngageStore.tsAdd("tsCm") }
        if (ListStore.feedAct && r.names.isNotEmpty()) ListStore.add(r.names, "tab: etkileşim $kind")
        if (EngageStore.ppOn && r.names.isNotEmpty()) EngageStore.poolAdd(r.names)
        if (EngageStore.ppFollow && r.names.isNotEmpty()) EngageStore.folAdd(r.names)
        val o = r.owner
        if (EngageStore.lnFollowOwner && o != null) EngageStore.folAdd(listOf(o))
        if (EngageStore.ppOn && o != null) EngageStore.poolAdd(listOf(o))
        log("$kind bitdi: sahib=${o ?: "?"} bəyənmə=${r.liked} şərh=${r.commented} şərh-bəyənmə=${r.cmLiked} toplanan ad=${r.names.size} ${r.note}")
    }

    private fun linkAction() {
        val url = nextLink()
        if (url == null) { afterAction("link", false, "link yoxdur"); return }
        log("link açılır: $url")
        svc.tagBot.actOnLink(url, linkOpts()) { r ->
            EngageStore.linkMark(url)
            applyPostResult("link", r)
            afterAction("link", r.note.isEmpty(), r.note)
        }
    }

    private fun tagAction() {
        val tag = EngageStore.htName()
        if (tag.isEmpty()) { afterAction("tag", false, "hashtag yazılmayıb"); return }
        log("hashtag açılır: #$tag")
        svc.tagBot.actOnTag(tag, linkOpts(), { EngageStore.htSeen(it) }, { EngageStore.htMark(it) }) { r ->
            applyPostResult("hashtag", r)
            afterAction("tag", r.note.isEmpty(), r.note)
        }
    }

    private fun harvestAction() {
        log("mənbə yığımı: baxanlar=${EngageStore.hvViewers} mesaj=${EngageStore.hvDm}")
        svc.harvestBot.run(EngageStore.hvViewers, EngageStore.hvDm, EngageStore.hvMax) { r ->
            EngageStore.hvLast = now()
            val all = ArrayList<String>(); all.addAll(r.viewers); all.addAll(r.dm)
            val before = EngageStore.poolSize()
            if (ListStore.feedViewers && all.isNotEmpty()) ListStore.add(all, "tab: baxanlar/mesajlar")
            EngageStore.poolAdd(all)
            if (EngageStore.hvFollow) EngageStore.folAdd(all)
            log("mənbə bitdi: baxanlar=${r.viewers.size} mesaj=${r.dm.size} növbəyə yeni=${EngageStore.poolSize() - before} ${r.note}")
            if (all.isEmpty()) afterAction("harvest", false, r.note.ifEmpty { "ad tapılmadı" })
            else afterAction("harvest", true, "")
        }
    }

    private fun peopleAction() {
        val name = EngageStore.poolNext()
        if (name == null) { afterAction("people", false, "adam siyahısı boşdur"); return }
        val cmT = templatesOk()
        val postCm = EngageStore.ppPost && EngageStore.ppPostCmt && cmOk()
        val storyCm = EngageStore.ppStory && EngageStore.ppStoryCmt && cmOk()
        val cm0 = StoryStore.cmDone
        val st = svc.storyBot
        log("adam: @$name stori=${EngageStore.ppStory} post=${EngageStore.ppPost}")
        val post = EngageStore.ppPost && likeOk()
        st.engageUser(
            name, EngageStore.ppStory && stOk(), post, post, post,
            EngageStore.ppStoryLike && likeOk(), rnd(3, 7),
            comment = postCm && cmT, storyComment = storyCm && cmT
        ) {
            EngageStore.sPeople++
            var lk = 0
            if (post) lk++
            if (EngageStore.ppStory && EngageStore.ppStoryLike) lk++
            EngageStore.sLikes += lk; EngageStore.tsAdd("tsLike", lk)
            if (EngageStore.ppStory) { EngageStore.sSt++; EngageStore.tsAdd("tsSt") }
            val cm = StoryStore.cmDone - cm0
            if (cm > 0) { EngageStore.sCm += cm; EngageStore.tsAdd("tsCm", cm) }
            if (EngageStore.ppFollow) EngageStore.folAdd(listOf(name))
            afterAction("people", true, "")
        }
    }

    private fun followAction() {
        val room = folRoom()
        val k = rnd(EngageStore.flMin.coerceAtLeast(1), EngageStore.flMax.coerceAtLeast(1)).coerceAtMost(room)
        val batch = EngageStore.folTake(k)
        if (batch.isEmpty()) { afterAction("follow", false, "follow növbəsi boşdur"); return }
        subCount = batch.size
        EngageStore.tsAdd("tsFol", batch.size)
        log("follow: ${batch.joinToString { "@$it" }}")
        waitingSub = true
        applyFollowFilters()
        svc.afterFinish = { subDone(true) }
        svc.softAbort = {
            if (waitingSub && active) {
                waitingSub = false
                svc.afterFinish = null
                restoreFollowFilters()
                Store.mode = "act"; Store.state = "running"
                svc.keepAwake(true)
                log("follow məhdudiyyətə düşdü, kilidləndi; seans digər fəaliyyətlərlə davam edir")
                afterAction("follow", true, "")
            }
        }
        svc.startFollowNames(batch)
        if (Store.state != "running") {
            // follow başlaya bilmədi
            restoreFollowFilters()
            svc.afterFinish = null
            svc.softAbort = null
            waitingSub = false
            Store.mode = "act"; Store.state = "running"
            afterAction("follow", false, "follow başlamadı: ${Store.statusText}")
        }
    }

    private fun subDone(ok: Boolean) {
        if (!waitingSub || !active) return
        waitingSub = false
        svc.afterFinish = null
        svc.softAbort = null
        restoreFollowFilters()
        val low = Store.statusText.lowercase()
        val bad = !ok || low.contains("məhdud")
        Store.mode = "act"
        Store.state = "running"
        svc.keepAwake(true)
        EngageStore.sFol += subCount
        log("follow bitdi (${if (bad) "xəta ilə" else "normal"}): ${Store.statusText}")
        afterAction("follow", !bad, if (bad) Store.statusText else "")
    }

    // ---------- hər fəaliyyətdən sonra ----------
    private fun afterAction(act: String, ok: Boolean, note: String) {
        if (!active) return
        EngageStore.sActs++
        if (!ok) {
            EngageStore.sFails++
            consecFails++
            log("uğursuz: $act — $note (ardıcıl $consecFails)")
        } else consecFails = 0
        Store.version++
        if (once != null) { end("Sınaq bitdi (${label(act)}): ${if (ok) "uğurlu" else note}", true); return }
        if (consecFails >= 3) {
            cooldowns++
            consecFails = 0
            if (cooldowns >= 3) { end("Ardıcıl xətalar təkrarlandı — təhlükəsizlik üçün dayandırıldı. Diaqnostika faylını göndərin.", false); return }
            log("3 ardıcıl xəta: 10 dəq soyuma ($cooldowns/3)")
            status("Xətalar çoxdur — 10 dəq soyuma · qalan ${leftText()}")
            svc.schedule(10 * 60000L) { tick() }
            return
        }
        var gap = rnd(EngageStore.gapMin.coerceAtLeast(5), maxOf(EngageStore.gapMin.coerceAtLeast(5), EngageStore.gapMax)) * 1000L
        if (now() - EngageStore.startedAt < EngageStore.warmMin * 60000L) gap *= 2
        gap = (gap * (0.8 + Math.random() * 0.4)).toLong()
        status("Növbəti addım ~${gap / 1000} san sonra · qalan ${leftText()}")
        svc.schedule(gap) { tick() }
    }
}
