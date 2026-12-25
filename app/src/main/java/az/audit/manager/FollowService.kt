package az.audit.manager

import android.accessibilityservice.AccessibilityService
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
            "müvəqqəti bloklan", "this action was blocked", "we restrict certain activity",
            "to protect our community", "automated behavior", "suspicious activity",
            "hərəkət bloklandı", "işlem engellendi", "geçici olarak engellendi", "sınırlıyoruz",
            "daha sonra tekrar dene", "действие заблокировано", "повторите попытку позже"
        )
        /** Ümumi nəzarətçi üçün dəqiq ifadələr ("try again later" tək başına yalnız dialoq açılanda sayılır). */
        val BLOCK_STRONG = BLOCK.filter { it != "try again later" && it != "suspicious activity" && it != "automated behavior" && it != "daha sonra tekrar dene" && it != "повторите попытку позже" }
    }

    private val h = Handler(Looper.getMainLooper())
    private var sessionDone = 0
    private var batch = 0
    private var failStreak = 0
    private var queue: HashSet<String>? = null

    val storyBot: StoryBot by lazy { StoryBot(this) }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Store.init(this)
        StoryStore.init(this)
        EngageStore.init(this)
        Limits.init(this); Notice.init(this)
        Feat.init(this)
        Requests.init(this)
        Accounts.init(this)
        instance = this
        Notifier.reset()
        notifTick.run()
    }

    private val notifH = Handler(Looper.getMainLooper())
    private val notifTick = object : Runnable {
        override fun run() {
            Notifier.update(this@FollowService)
            notifH.postDelayed(this, 2000)
        }
    }

    /** Stori bölməsini başladır. Xəta olarsa mətni qaytarır, uğurludursa null. */
    val unfollowBot: UnfollowBot by lazy { UnfollowBot(this) }
    val dmBot: DmBot by lazy { DmBot(this) }
    val withdrawBot: WithdrawBot by lazy { WithdrawBot(this) }
    val accountBot: AccountBot by lazy { AccountBot(this) }
    val sendBot: SendBot by lazy { SendBot(this) }
    val browseBot: BrowseBot by lazy { BrowseBot(this) }
    val commentWriter: CommentWriter by lazy { CommentWriter(this) }
    val tagBot: TagBot by lazy { TagBot(this) }
    val harvestBot: HarvestBot by lazy { HarvestBot(this) }
    private var engRef: EngageBot? = null
    val engageBot: EngageBot get() = engRef ?: EngageBot(this).also { engRef = it }

    /** Verilmiş adları Follow mühərriki ilə follow edir (Hashtag/Lokasiya tabından keçid). */
    internal fun startFollowNames(names: List<String>) {
        Store.addAll(names)
        Recorder.stop()
        keepAwake(true)
        sessionDone = 0; batch = 0; failStreak = 0
        queue = HashSet(names)
        Store.mode = "follow"
        Store.state = "running"
        Store.statusText = "${names.size} nəfər follow ediləcək"
        Store.version++
        schedule(2000) { next() }
    }

    /**
     * "Təbii gəzinti": hər N əməliyyatdan sonra işi saxlayıb ana səhifədə insan kimi gəzir, sonra [resume] (yoxdursa [normal]) çağırılır.
     * Seçim söndürülübsə dərhal [normal] işləyir.
     */
    internal fun browseGate(origin: String, resume: (() -> Unit)? = null, normal: () -> Unit) {
        if (!Store.brOn || Store.state != "running" || !browseBot.due()) { normal(); return }
        browseBot.run(origin, resume ?: normal)
    }

    /**
     * Story/Like/Hashtag işində təsadüfi vaxtlarda follow. Vaxt gəlməyibsə və ya növbə boşdursa dərhal [next].
     * Follow bitəndə (və ya məhdudiyyətə düşəndə) əsas iş yenidən qurulub [next] çağırılır.
     */
    internal fun followGate(key: String, next: (Boolean) -> Unit) {
        if (!StoryStore.fgOn(key) || Store.state != "running" || StoryStore.eng || Feat.locked("follow") || Limits.full("follow") ||
            !FollowGate.due(key) || FollowGate.size() == 0) { next(false); return }
        val name = FollowGate.take()
        if (name == null) { next(false); return }
        val prevMode = Store.mode
        val prevLike = StoryStore.likeMode
        val ch = Triple(chainStarter, chainLinks, chainIdx)
        if (!EngageStore.fvSaved) {
            EngageStore.fvG = Store.gender; EngageStore.fvO = Store.allowOpen; EngageStore.fvP = Store.allowPrivate
            EngageStore.fvSaved = true
        }
        Store.gender = StoryStore.fgGender(key); Store.allowOpen = StoryStore.fgOpen(key); Store.allowPrivate = StoryStore.fgPrivate(key)
        DiagLog.log(secName(), "təsadüfi follow: @$name (cins=${Store.gender} açıq=${Store.allowOpen} qapalı=${Store.allowPrivate})")
        val back = {
            if (EngageStore.fvSaved) {
                Store.gender = EngageStore.fvG; Store.allowOpen = EngageStore.fvO; Store.allowPrivate = EngageStore.fvP
                EngageStore.fvSaved = false
            }
            chainStarter = ch.first; chainLinks = ch.second; chainIdx = ch.third
            StoryStore.likeMode = prevLike
            Store.mode = prevMode; Store.state = "running"
            keepAwake(true)
            Store.version++
            FollowGate.followed(key)
            next(true)
        }
        afterFinish = { back() }
        softAbort = { afterFinish = null; back() }
        status("Təsadüfi follow: @$name")
        startFollowNames(listOf(name))
    }

    private fun status(s: String) { Store.statusText = s; Store.version++ }

    /** Post siyahısı toplandıqdan sonra follow əvəzinə mesaj göndərməyə keçmək üçün. */
    @Volatile internal var sendCb: ((List<String>) -> Unit)? = null

    /** Növbəti mərhələ: bu iş normal bitəndə (xəta/məhdudiyyət olmasa) çağırılır (Hashtag tabı: follow-dan sonra mesaj). */
    @Volatile internal var afterFinish: (() -> Unit)? = null

    fun startSend(): String? {
        if (Store.state != "idle") return "Əvvəlcə STOP basın, sonra yenidən başladın"
        val path = parsePostPath(StoryStore.smLink) ?: return "Post linki tanınmadı. Nümunə: instagram.com/p/XXXXXXX/"
        if (StoryStore.smMessages().isEmpty()) return "Göndəriləcək mesaj mətnini yazın"
        sessionDone = 0; batch = 0; failStreak = 0
        queue = HashSet()
        StoryStore.likeMode = false
        Recorder.stop()
        keepAwake(true)
        StoryStore.smDone = 0; StoryStore.smFail = 0; StoryStore.smSkip = 0
        StoryStore.smActive = true
        sheetTries = 0
        Store.mode = "follow"          // toplama mərhələsi (siyahı oxuma) bu rejimdə işləyir
        Store.state = "running"
        Store.statusText = "Post açılır (mesaj üçün)"
        Store.version++
        DiagLog.log("send", "START post=$path mənbə=${StoryStore.smSrc} say=${StoryStore.smCount}")
        storyBot.resetFollow()
        postPathFollow = path
        commentsDone = false
        sendCb = { names ->
            sendCb = null
            if (names.isEmpty()) finish("Siyahıdan ad oxunmadı. Diaqnostika faylını göndərin.")
            else sendBot.start(names)
        }
        if (StoryStore.smSrc == "comments") {
            commentsDone = true
            if (!storyBot.collectCommentersForFollow(path) { names -> addCommenters(names) })
                finish("Instagram tətbiqi quraşdırılmayıb")
        } else {
            afterListOpen = { collect(0, 0) }
            if (!beginLikersList(path) { collect(0, 0) }) finish("Instagram tətbiqi quraşdırılmayıb")
        }
        return null
    }

    private fun postSourceNow() = if (sendCb != null) StoryStore.smSrc else Store.postSource

    /** Seçilmiş hesab varsa əvvəlcə ona keçir, sonra [go] çağırılır. Seçilməyibsə dərhal [go]. */
    fun withAccount(go: () -> Unit) {
        val acc = Accounts.selected
        if (acc.isEmpty()) { go(); return }
        if (Store.state != "idle") { go(); return }
        queue = null
        Recorder.stop()
        keepAwake(true)
        Store.mode = "account"
        Store.state = "running"
        accountBot.start(acc) { ok, msg ->
            if (Store.state != "running" || Store.mode != "account") return@start
            if (ok) {
                Store.state = "idle"; Store.mode = "follow"
                keepAwake(false)
                go()
            } else {
                finish("Hesaba keçilmədi: $msg. Diaqnostika düyməsi (Ayarlar → Hesablar) ilə fayl göndərin.")
            }
        }
    }
    private var curPriv = ""

    fun startWithdraw(names: List<String>): String? {
        if (Store.state != "idle") return "Əvvəlcə STOP basın, sonra yenidən başladın"
        queue = null
        sessionDone = 0; batch = 0; failStreak = 0
        StoryStore.likeMode = false
        Recorder.stop()
        keepAwake(true)
        val r = withdrawBot.start(names)
        if (r != null || Store.state != "running") keepAwake(false)
        return r
    }

    internal fun secName() = if (StoryStore.smActive) "send" else when (Store.mode) { "story" -> "story"; "tag" -> "tag"; "act" -> "act"; "unfollow" -> "unfollow"; "dm" -> "dm"; "withdraw" -> "withdraw"; "account" -> "account"; else -> "follow" }

    fun startDm(): String? {
        if (Store.state != "idle") return "Əvvəlcə STOP basın, sonra yenidən başladın"
        queue = null
        sessionDone = 0; batch = 0; failStreak = 0
        StoryStore.likeMode = false
        Recorder.stop()
        keepAwake(true)
        val r = dmBot.start()
        if (r != null || Store.state != "running") keepAwake(false)
        return r
    }

    fun startUnfollow(): String? {
        if (Store.state != "idle") return "Əvvəlcə STOP basın, sonra yenidən başladın"
        queue = null
        sessionDone = 0; batch = 0; failStreak = 0
        StoryStore.likeMode = false
        Recorder.stop()
        keepAwake(true)
        val r = unfollowBot.start()
        if (r != null || Store.state != "running") keepAwake(false)
        return r
    }

    fun startLikes(): String? {
        if (Store.state != "idle") return "Əvvəlcə STOP basın, sonra yenidən başladın"
        queue = null
        sessionDone = 0; batch = 0; failStreak = 0
        if (Feat.locked("like")) return "Bəyənmə funksiyası məhdudiyyət səbəbilə kilidlidir (qalan ${Feat.leftText("like")}). Bildiriş qutusundan aça bilərsiniz"
        if (Limits.full("plike")) return "Post bəyənmə limiti doludur, ${Limits.leftText("plike")} sonra davam edə bilər (Limitlər bölməsi)"
        FollowGate.reset()
        StoryStore.likeMode = true
        StoryStore.lkUsers = 0; StoryStore.lkSeen = 0; StoryStore.lkStoryLiked = 0
        StoryStore.lkPostLiked = 0; StoryStore.lkFails = 0
        Recorder.stop()
        keepAwake(true)
        val r = storyBot.start()
        if (r != null || Store.state != "running") { keepAwake(false); StoryStore.likeMode = false }
        return r
    }

    fun startStories(): String? {
        if (Store.state != "idle") return "Əvvəlcə STOP basın, sonra yenidən başladın"
        if (Limits.full("swatch")) return "Stori izləmə limiti doludur, ${Limits.leftText("swatch")} sonra davam edə bilər (Limitlər bölməsi)"
        FollowGate.reset()
        StoryStore.likeMode = false
        queue = null
        sessionDone = 0; batch = 0; failStreak = 0
        Recorder.stop()
        keepAwake(true)
        val r = storyBot.start()
        if (r != null || Store.state != "running") keepAwake(false)
        return r
    }

    private var wake: PowerManager.WakeLock? = null

    /** İş gedərkən ekran sönməsin (kilid ekranı Instagram-ı kəsirdi). */
    @Suppress("DEPRECATION")
    internal fun keepAwake(on: Boolean) {
        try {
            if (on) {
                if (wake == null) {
                    val pm = getSystemService(POWER_SERVICE) as PowerManager
                    wake = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "auditoriya:run"
                    )
                }
                val w = wake!!
                if (!w.isHeld) w.acquire(4 * 3600 * 1000L)
            } else {
                wake?.let { if (it.isHeld) it.release() }
            }
        } catch (e: Exception) {
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null && Recorder.active) Recorder.onEvent(this, event)
        if (event != null) try { watchBlock(event) } catch (e: Exception) { }
    }

    private var lastBlockScan = 0L
    private var lastIdleNotice = 0L

    /**
     * Ümumi nəzarətçi: Instagram məhdudiyyət mesajı (dialoq, snackbar, toast) göstərəndə hansı addımda olmağından asılı
     * olmayaraq tutur. İş gedirsə funksiya kilidlənir, iş getmirsə yalnız Bildiriş qutusuna yazılır.
     */
    private fun watchBlock(e: AccessibilityEvent) {
        val t = e.eventType
        val now = System.currentTimeMillis()
        val running = Store.state == "running"
        var hit = false
        // toast / bildiriş mətni və ya pəncərə başlığı (event.text)
        val et = e.text?.joinToString(" ")?.lowercase(Locale.ROOT) ?: ""
        if (et.isNotEmpty()) {
            val dialog = t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || t == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED
            if ((if (dialog) BLOCK else BLOCK_STRONG).any { et.contains(it) }) hit = true
        }
        if (!hit && (t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || (running && t == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)) &&
            now - lastBlockScan > 1200L) {
            lastBlockScan = now
            val root = rootInActiveWindow
            if (root != null) hit = containsAny(root, if (t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) BLOCK else BLOCK_STRONG)
        }
        if (!hit) return
        if (running) {
            h.post { safetyStop() }
        } else if (now - lastIdleNotice > 300_000L) {
            lastIdleNotice = now
            Notice.add("blok", "Instagram məhdudiyyət mesajı göstərdi (proqram o anda işləmirdi). Bir neçə saat gözləyin.", "Instagram")
        }
    }
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        notifH.removeCallbacksAndMessages(null)
        stopAll()
        Notifier.update(this)
        instance = null
        return super.onUnbind(intent)
    }

    // ---------- idarəetmə ----------
    fun start() {
        if (Store.state == "running") return
        Recorder.stop()
        keepAwake(true)
        sessionDone = 0; batch = 0; failStreak = 0
        queue = null
        Store.mode = "follow"
        Store.state = "running"
        val d = Store.startDelayMin
        if (d > 0) {
            Store.statusText = "Başlama gözlənilir"
            schedule(d * 60_000L) { next() }
        } else {
            next()
        }
    }

    private var lastTask: (() -> Unit)? = null
    private var lastDue = 0L
    private var pausedLeft = 600L

    fun pause() {
        if (Store.state != "running") return
        pausedLeft = (lastDue - System.currentTimeMillis()).coerceIn(600L, 3_600_000L)
        h.removeCallbacksAndMessages(null)
        Store.state = "paused"
        keepAwake(false)
        Store.statusText = "Fasilədə"
        Store.nextAt = 0
        Store.version++
    }

    fun resume() {
        if (Store.state != "paused") return
        Recorder.stop()
        keepAwake(true)
        Store.state = "running"
        failStreak = 0
        Store.statusText = "Davam edilir"
        Store.version++
        DiagLog.log(secName(), "DAVAM edildi")
        val t = lastTask
        if (t != null) schedule(pausedLeft) { t() }
        else if (Store.mode == "follow") next()
        else finish("Davam etmək mümkün olmadı, yenidən START basın")
    }

    fun stopAll() {
        browseBot.reset()
        chainStarter = null; chainLinks = emptyList()
        afterFinish = null
        softAbort = null
        engRef?.halt()
        StoryStore.likeMode = false
        sendCb = null; StoryStore.smActive = false; StoryStore.eng = false
        h.removeCallbacksAndMessages(null)
        lastTask = null
        keepAwake(false)
        Store.state = "idle"
        Store.statusText = "Dayandırıldı"
        queue = null
        Store.nextAt = 0
        Store.current = null
        Store.version++
    }

    // ---------- bir neçə link: növbə ilə ----------
    private var chainLinks: List<String> = emptyList()
    private var chainIdx = 0
    private var chainStarter: ((String) -> String?)? = null

    /** Linklərin hamısını ardıcıl işlədir: biri bitəndə növbətisi başlayır. İlk linkin xətası qaytarılır. */
    fun startLinks(links: List<String>, starter: (String) -> String?): String? {
        val ls = links.map { it.trim() }.filter { it.isNotEmpty() }
        if (ls.isEmpty()) return "Əvvəlcə post linkini yapışdırın"
        chainLinks = ls; chainIdx = 0; chainStarter = starter
        val err = starter(ls[0])
        if (err != null) { chainStarter = null; chainLinks = emptyList() }
        return err
    }

    private fun advanceChain(delayMs: Long) {
        val st = chainStarter ?: return
        if (chainIdx + 1 >= chainLinks.size) { chainStarter = null; chainLinks = emptyList(); return }
        chainIdx++
        val l = chainLinks[chainIdx]
        val n = chainIdx + 1; val tot = chainLinks.size
        h.postDelayed({
            if (chainStarter == null || Store.state != "idle") return@postDelayed
            DiagLog.log("follow", "növbəti link $n/$tot")
            val err = st(l)
            if (err != null) {
                Store.statusText = "Link $n/$tot: $err"; Store.version++
                advanceChain(1500)
            }
        }, delayMs)
    }

    internal fun finish(msg: String) {
        browseBot.reset()
        StoryStore.likeMode = false
        DiagLog.log(secName(), "DAYANDI: $msg")
        run {
            val low = msg.lowercase()
            if (low.contains("xəta") || low.contains("məhdud") || low.contains("açılmadı") || low.contains("tapılmadı") ||
                low.contains("quraşdırılmayıb") || low.contains("təhlükəsiz")) Notice.add("xəta", msg)
        }
        sendCb = null; StoryStore.smActive = false; StoryStore.eng = false
        h.removeCallbacksAndMessages(null)
        lastTask = null
        keepAwake(false)
        Store.state = "idle"
        Store.statusText = msg
        queue = null
        Store.nextAt = 0
        Store.current = null
        Store.version++
        advanceChain(6000)
        val af = afterFinish
        if (af != null) {
            afterFinish = null
            val low = msg.lowercase()
            if (!low.contains("xəta") && !low.contains("məhdud")) {
                h.postDelayed({ if (Store.state == "idle") af() }, 4000)
            }
        }
    }

    // ---------- post linki rejimi: bəyənənləri topla və follow et ----------
    private val postRe = Regex("instagram\\.com/(?:[A-Za-z0-9_.]+/)?(p|reel|reels|tv)/([A-Za-z0-9_-]+)")
    private val likesTitle = setOf("likes", "bəyənmələr", "bəyənənlər", "нравится", "beğenenler", "beğeniler")
    private val likePhrases = listOf("liked by", " likes", "bəyən", " others", "digər", " beğen")
    private val notNames = FOLLOW + FOLLOWING + setOf(
        "likes", "bəyənmələr", "bəyənənlər", "suggested", "message", "mesaj", "remove", "verified"
    )

    /** Siyahı açıldıqdan sonra nə edilsin (Follow: adları topla; Stori: storisi olanları topla). */
    internal var afterListOpen: () -> Unit = { collect(0, 0) }

    internal fun parsePostPath(link: String): String? {
        val m = postRe.find(link.trim()) ?: return null
        val kind = if (m.groupValues[1] == "reels") "reel" else m.groupValues[1]
        return "$kind/${m.groupValues[2]}"
    }

    /** Linki Instagram tətbiqində açır. Tətbiq yoxdursa false. */
    internal fun viewUri(uri: String): Boolean {
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            i.setPackage("com.instagram.android")
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(i)
            true
        } catch (e: ActivityNotFoundException) {
            false
        }
    }

    /** Postu açıb bəyənənlər siyahısını açmağa çalışır, açılanda [then] çağırılır. */
    internal var sheetTries = 0

    /**
     * Alt pəncərə (şərhlər / bəyənənlər) yarım açıqdırsa, tutacağından yuxarı dartıb tam açır.
     * true qaytarırsa dartma edilib: çağıran ~1.6 san sonra siyahını yenidən oxumalıdır.
     */
    internal fun expandSheet(root: AccessibilityNodeInfo): Boolean {
        if (sheetTries >= 2) return false
        val dm = resources.displayMetrics
        val hh = dm.heightPixels; val ww = dm.widthPixels
        val r = android.graphics.Rect()
        var top = Int.MAX_VALUE
        for (n in Screen.ordered(root)) {
            if (!n.isScrollable) continue
            n.getBoundsInScreen(r)
            if (r.width() < ww * 0.8 || r.height() < hh * 0.12) continue
            if (r.top < top) top = r.top
        }
        if (top == Int.MAX_VALUE || top <= hh * 0.25) return false
        sheetTries++
        val y1 = (top - hh * 0.02f).coerceAtLeast(hh * 0.08f)
        val path = android.graphics.Path()
        path.moveTo(ww / 2f, y1)
        path.lineTo(ww / 2f, hh * 0.02f)
        val g = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 500))
            .build()
        dispatchGesture(g, null, null)
        DiagLog.log(secName(), "siyahı yarımçıqdır (üst=$top), tam açılır (cəhd $sheetTries)")
        return true
    }

    internal fun beginLikersList(path: String, then: () -> Unit): Boolean {
        sheetTries = 0
        openTries = 0
        likersPath = path
        afterListOpen = then
        if (!viewUri("https://www.instagram.com/$path/")) return false
        schedule(7000) { openLikers() }
        return true
    }

    fun startFromPost(link: String): Boolean {
        if (Store.state != "idle") return false
        val path = parsePostPath(link) ?: return false
        sessionDone = 0; batch = 0; failStreak = 0
        queue = HashSet()
        Recorder.stop()
        keepAwake(true)
        Store.mode = "follow"
        Store.state = "running"
        Store.statusText = "Post açılır"
        Store.version++
        DiagLog.log("follow", "START post=$path cins=${Store.gender} açıq=${Store.allowOpen} qapalı=${Store.allowPrivate}")
        storyBot.resetFollow()
        postPathFollow = path
        commentsDone = false
        val src = postSourceNow()
        if (src == "comments") {
            commentsDone = true
            DiagLog.log("follow", "mənbə: şərh yazanlar")
            if (!storyBot.collectCommentersForFollow(path) { names -> addCommenters(names) })
                finish("Instagram tətbiqi quraşdırılmayıb")
        } else {
            afterListOpen = { collect(0, 0) }
            if (!beginLikersList(path) { collect(0, 0) }) finish("Instagram tətbiqi quraşdırılmayıb")
        }
        return true
    }

    private var postPathFollow = ""
    private var commentsDone = false

    private fun addCommenters(names: List<String>) {
        if (Store.state != "running") return
        val q = queue ?: HashSet<String>().also { queue = it }
        for (n in names) q.add(n)
        if (sendCb == null) Store.addAll(q.toList())
        DiagLog.log("follow", "şərh yazanlar əlavə olundu: ${names.size}")
        beginProcessing()
    }

    /** Bəyənənlər toplandıqdan sonra: "hər ikisi" seçilibsə şərh yazanlara keçir. */
    private fun afterLikers() {
        if (postSourceNow() == "both" && !commentsDone && postPathFollow.isNotEmpty()) {
            commentsDone = true
            DiagLog.log("follow", "bəyənənlər toplandı, şərh yazanlara keçilir")
            if (!storyBot.collectCommentersForFollow(postPathFollow) { names -> addCommenters(names) }) beginProcessing()
            return
        }
        beginProcessing()
    }

    private var openTries = 0
    private var likersPath = ""
    private val hearts = setOf("like", "unlike", "liked", "bəyən", "bəyənmə", "beğen")
    private val countRe = Regex("^[0-9][0-9.,]*\\s?[km]?$|^[0-9][0-9.,]*\\s?(likes|bəyənmə)$")
    private val privatePhrases = listOf(
        "this account is private", "account is private", "private account",
        "bu hesab gizlidir", "hesab gizlidir", "bu hesab şəxsidir", "hesab şəxsidir",
        "hesab məxfidir", "bu hesab xüsusidir", "özəl hesab", "gizli hesap",
        "закрытый аккаунт", "закрытый"
    )

    /** Postda bəyənənlər siyahısını açır: bir neçə üsulu (toxunma və jest) növbə ilə sınayır. */
    private fun openLikers() {
        if (Store.state != "running") return
        val root = rootInActiveWindow
        if (root != null && containsAny(root, BLOCK)) { safetyStop(); return }
        if (root != null && (hasExact(root, likesTitle) || likerRows(root).size >= 4 ||
                (Screen.users(root, resources.displayMetrics.heightPixels).let { !it.textOnly && it.all.size >= 3 } &&
                    Screen.findEditText(root) != null))
        ) {
            DiagLog.log(if (Store.mode == "story") "story" else "follow", "bəyənənlər siyahısı açıq")
            afterListOpen()
            return
        }
        if (openTries >= 8) {
            if (root != null) dumpTree(root)
            finish("Bəyənənlər siyahısı açılmadı. Diaqnostika düyməsinə basıb faylı göndərin. Siyahını özünüz açıb da START basa bilərsiniz.")
            return
        }
        openTries++
        if ((openTries == 3 || openTries == 6) && likersPath.isNotEmpty() &&
            (root == null || root.packageName?.toString() != "com.instagram.android")
        ) {
            DiagLog.log(if (Store.mode == "story") "story" else "follow", "Instagram önə çıxmayıb, post yenidən açılır")
            viewUri("https://www.instagram.com/$likersPath/")
            schedule(6000) { openLikers() }
            return
        }
        Store.statusText = "Bəyənənlər siyahısı açılır (cəhd $openTries/8)"
        Store.version++
        DiagLog.log(if (Store.mode == "story") "story" else "follow", "siyahı açma cəhdi $openTries/8")
        if (root != null) {
            val cands = likeCandidates(root)
            if (cands.isNotEmpty()) {
                val c = cands[((openTries - 1) / 2) % cands.size]
                if (openTries % 2 == 1) clickNode(c) else tapAt(c)
                schedule(3500) { openLikers() }
                return
            }
            if (openTries % 3 == 0) swipeUp()
        }
        schedule(2500) { openLikers() }
    }

    private fun allNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val nodes = ArrayList<AccessibilityNodeInfo>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            nodes.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return nodes
    }

    private fun likeCandidates(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val nodes = allNodes(root)
        for (ph in likePhrases) {
            val hit = nodes.firstOrNull {
                val t = norm(it.text)
                val d = norm(it.contentDescription)
                (t.length in 1..60 && t.contains(ph)) || (d.length in 1..60 && d.contains(ph))
            }
            if (hit != null && hit !in out) out.add(hit)
        }
        for (h in nodes) {
            val t = norm(h.text)
            val d = norm(h.contentDescription)
            if (t !in hearts && d !in hearts) continue
            val par = h.parent ?: continue
            var seen = false
            for (i in 0 until par.childCount) {
                val s = par.getChild(i) ?: continue
                if (s == h) { seen = true; continue }
                if (!seen) continue
                val st = norm(s.text).ifEmpty { norm(s.contentDescription) }
                if (countRe.matches(st) && s !in out) out.add(s)
            }
        }
        return out
    }

    internal fun tapAt(node: AccessibilityNodeInfo) {
        Feat.guess(node.contentDescription, node.text)
        val r = android.graphics.Rect()
        node.getBoundsInScreen(r)
        if (r.width() <= 0 || r.height() <= 0) return
        val path = android.graphics.Path()
        path.moveTo(r.exactCenterX(), r.exactCenterY())
        val g = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        dispatchGesture(g, null, null)
    }

    private fun collect(scrolls: Int, noNew: Int) {
        if (Store.state != "running") return
        val q = queue ?: return
        val root = rootInActiveWindow ?: run { afterLikers(); return }
        if (containsAny(root, BLOCK)) { safetyStop(); return }

        if (scrolls == 0 && expandSheet(root)) { schedule(1600) { collect(0, 0) }; return }
        val rows = likerRows(root)
        val btns = countNodes(root, FOLLOW + FOLLOWING)
        if (scrolls == 0) dumpTree(root)
        DiagLog.log("follow", "toplama: sürüşmə=$scrolls düymə=$btns ad=${rows.size}")
        var fresh = 0
        for (n in rows) if (q.add(n)) fresh++
        val sending = sendCb != null
        if (!sending) Store.addAll(q.toList())
        val pending = if (sending) q.size else Store.profiles.count { it.status == Store.PENDING && it.name in q }
        val mult = when {
            Store.gender != "all" -> 5
            !Store.allowOpen || !Store.allowPrivate -> 3
            else -> 2
        }
        val target = if (sending) minOf(500, if (StoryStore.smCount > 0) StoryStore.smCount * 3 + 20 else 500)
            else if (Store.limitCount > 0) Store.limitCount * mult + 10 else 500
        Store.statusText = "Toplanır: $pending (düymə: $btns, ad: ${rows.size}, sürüşmə: $scrolls)"
        Store.version++

        val stall = if (fresh == 0) noNew + 1 else 0
        if (pending >= target || stall >= 3 || scrolls >= 80) {
            if (pending == 0) dumpTree(root)
            afterLikers()
            return
        }
        swipeUp()
        schedule(3000) { collect(scrolls + 1, stall) }
    }

    private fun beginProcessing() {
        val q = queue ?: return
        val scb = sendCb
        if (scb != null) {
            val list = q.toList()
            DiagLog.log("send", "toplandı: ${list.size} istifadəçi")
            Store.statusText = "${list.size} istifadəçi toplandı, mesaj göndərilir"
            Store.version++
            scb(list)
            return
        }
        val pending = Store.profiles.count { it.status == Store.PENDING && it.name in q }
        if (pending == 0) {
            finish("Siyahıdan ad oxunmadı. Diaqnostika faylı yazıldı (Təmizlə → Diaqnostika faylı)")
            return
        }
        Store.statusText = "$pending profil toplandı, follow başlayır"
        Store.version++
        schedule(3000) { next() }
    }

    private fun likerRows(root: AccessibilityNodeInfo): List<String> {
        val out = ArrayList<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            val t = norm(n.text)
            val d = norm(n.contentDescription)
            if (t in FOLLOW || d in FOLLOW) {
                var anc = n.parent
                var depth = 0
                while (anc != null && depth < 4) {
                    val u = firstName(anc, n)
                    if (u != null) { out.add(u); break }
                    anc = anc.parent
                    depth++
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return out
    }

    private fun firstName(n: AccessibilityNodeInfo, skip: AccessibilityNodeInfo): String? {
        if (n == skip) return null
        val t = norm(n.text)
        if (t.isNotEmpty() && t !in notNames) {
            val u = FileParser.normalize(t)
            if (u != null && !u.all { it.isDigit() }) return u
        }
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            val r = firstName(c, skip)
            if (r != null) return r
        }
        return null
    }

    private fun hasExact(root: AccessibilityNodeInfo, words: Set<String>): Boolean {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            if (norm(n.text) in words || norm(n.contentDescription) in words) return true
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return false
    }

    private fun findContaining(root: AccessibilityNodeInfo, phrases: List<String>): AccessibilityNodeInfo? {
        val nodes = ArrayList<AccessibilityNodeInfo>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            nodes.add(n)
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        for (ph in phrases) {
            for (n in nodes) {
                val t = norm(n.text)
                val d = norm(n.contentDescription)
                if ((t.length in 1..60 && t.contains(ph)) || (d.length in 1..60 && d.contains(ph))) return n
            }
        }
        return null
    }

    private fun countNodes(root: AccessibilityNodeInfo, words: Set<String>): Int {
        var c = 0
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            if (norm(n.text) in words || norm(n.contentDescription) in words) c++
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return c
    }

    /** Barmaqla yuxarı sürüşdürmə jesti (siyahını aşağı hərəkət etdirir). */
    internal fun swipeUp() {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val path = android.graphics.Path()
        path.moveTo(x, dm.heightPixels * 0.78f)
        path.lineTo(x, dm.heightPixels * 0.30f)
        val g = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 450))
            .build()
        dispatchGesture(g, null, null)
    }

    /** Ekranın element ağacını diaqnostika üçün yadda saxlayır. */
    private fun dumpTree(root: AccessibilityNodeInfo) {
        try {
            DiagLog.setDump(if (Store.mode == "story") "story" else "follow", Screen.dump(root))
        } catch (e: Exception) {
        }
    }

    /** Ekranın hündürlüyünün payları ilə şaquli sürüşdürmə (kiçik düzəliş üçün). */
    internal fun swipeFrac(fromY: Float, toY: Float, ms: Long = 400) {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val path = android.graphics.Path()
        path.moveTo(x, dm.heightPixels * fromY)
        path.lineTo(x, dm.heightPixels * toY)
        val g = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, ms))
            .build()
        dispatchGesture(g, null, null)
    }

    /** Ekranın ortasından yuxarı-aşağı sürüşdürmə (aşağı çəkmə = səhifənin əvvəlinə). */
    internal fun swipeDown() {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val path = android.graphics.Path()
        path.moveTo(x, dm.heightPixels * 0.30f)
        path.lineTo(x, dm.heightPixels * 0.78f)
        val g = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 450))
            .build()
        dispatchGesture(g, null, null)
    }

    /** Ekranın verilmiş nöqtəsinə (en və hündürlüyün payı) toxunur. */
    internal fun tapFraction(fx: Float, fy: Float) {
        val dm = resources.displayMetrics
        val path = android.graphics.Path()
        path.moveTo(dm.widthPixels * fx, dm.heightPixels * fy)
        val g = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        dispatchGesture(g, null, null)
    }

    /** Klaviatura açıqdırsa true. */
    internal fun imeVisible(): Boolean = try {
        windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    } catch (e: Exception) {
        false
    }

    private fun scrollOnce(root: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = null
        var any: AccessibilityNodeInfo? = null
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            if (n.isScrollable) {
                val cn = n.className?.toString() ?: ""
                if (cn.contains("RecyclerView") || cn.contains("ListView") || cn.contains("ScrollView")) {
                    if (target == null) target = n
                } else if (any == null) {
                    any = n
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        (target ?: any)?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    }

    internal fun schedule(ms: Long, r: () -> Unit) {
        lastTask = r
        lastDue = System.currentTimeMillis() + ms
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
        if (Limits.full("follow")) {
            Limits.report("follow")
            finish("Follow limiti doldu, ${Limits.leftText("follow")} sonra davam edə bilər (Limitlər bölməsi)"); return
        }
        val q = queue
        val idx = if (q != null) {
            Store.profiles.indexOfFirst { it.status == Store.PENDING && it.name in q }
        } else {
            Store.nextPending()
        }
        if (idx < 0) { finish("Siyahı bitdi"); return }
        open(Store.profiles[idx])
    }

    private fun open(p: Profile) {
        Store.current = p.name
        Store.statusText = "İşlənir: @${p.name}"
        Store.version++
        if (Store.useSearch) {
            val li = packageManager.getLaunchIntentForPackage("com.instagram.android")
            if (li == null) { finish("Instagram tətbiqi quraşdırılmayıb"); return }
            li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(li)
            schedule(4000) { searchStep(p, 0) }
        } else {
            deepLink(p)
        }
    }

    /** Birbaşa profil linki ilə açır (axtarış alınmasa ehtiyat yol). */
    private fun deepLink(p: Profile) {
        if (Store.state != "running") return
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

    // ---------- axtarış vasitəsilə açma ----------
    private val searchWords = listOf("search and explore", "search", "axtarış", "axtar")

    private fun searchStep(p: Profile, tries: Int) {
        if (Store.state != "running") return
        val root = rootInActiveWindow
        if (root != null && containsAny(root, BLOCK)) { safetyStop(); return }
        val et = root?.let { findEditText(it) }
        if (et != null) {
            et.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            schedule(1200) { typeName(p, 0) }
            return
        }
        if (tries < 4) {
            val tab = root?.let { findContaining(it, searchWords) }
            if (tab != null) clickNode(tab)
            schedule(2500) { searchStep(p, tries + 1) }
            return
        }
        deepLink(p)
    }

    private fun typeName(p: Profile, tries: Int) {
        if (Store.state != "running") return
        val root = rootInActiveWindow
        val et = root?.let { findEditText(it) }
        if (et == null) {
            if (tries < 2) schedule(1500) { typeName(p, tries + 1) } else deepLink(p)
            return
        }
        val args = android.os.Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, p.name)
        if (!et.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) { deepLink(p); return }
        schedule(3500) { pickResult(p, 0) }
    }

    private fun pickResult(p: Profile, tries: Int) {
        if (Store.state != "running") return
        val root = rootInActiveWindow
        if (root == null) { deepLink(p); return }
        val node = findExactText(root, p.name)
        if (node != null) {
            clickNode(node)
            schedule(4500) { attempt(p, 0) }
            return
        }
        if (tries < 2) schedule(2000) { pickResult(p, tries + 1) } else deepLink(p)
    }

    private fun findEditText(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            if ((n.className?.toString() ?: "").contains("EditText")) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return null
    }

    private fun findExactText(root: AccessibilityNodeInfo, name: String): AccessibilityNodeInfo? {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            val isEdit = (n.className?.toString() ?: "").contains("EditText")
            if (!isEdit && (norm(n.text) == name || norm(n.contentDescription) == name)) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return null
    }

    // ---------- filtrlər: açıq/qapalı profil və cins ----------
    /** Follow düyməsinin təsvirindən göstərilən ad ("Follow Aysel Məmmədova" → "Aysel Məmmədova"). */
    private fun displayNameOf(btn: AccessibilityNodeInfo): String? {
        val cands = ArrayList<String>()
        btn.contentDescription?.toString()?.let { cands.add(it) }
        for (n in allNodes(btn)) n.contentDescription?.toString()?.let { cands.add(it) }
        for (c in cands) {
            val l = c.trim()
            val ll = l.lowercase(Locale.ROOT)
            for (f in FOLLOW.sortedByDescending { it.length }) {
                if (ll.startsWith("$f ")) return l.substring(f.length + 1).trim()
            }
        }
        return null
    }

    private fun filterReason(root: AccessibilityNodeInfo, btn: AccessibilityNodeInfo, user: String): String? {
        val br0 = android.graphics.Rect(); btn.getBoundsInScreen(br0)
        if (Rules.verifiedAbove(root, br0.top)) return "Təsdiqlənmiş hesab (keçildi)"
        val priv = containsAny(root, privatePhrases)
        if (priv && !Store.allowPrivate) return "Qapalı profil (keçildi)"
        if (!priv && !Store.allowOpen) return "Açıq profil (keçildi)"
        // daimi qayda: Ərəb/Fars, Rus (Kiril), Erməni yazısı
        val dn = displayNameOf(btn)
        if (Rules.anyBlocked(profileTexts(root, btn) + listOf(dn, user))) return "Qadağan olunmuş yazı (keçildi)"
        if (Store.nameMode == "names" && !Rules.properName(dn, user)) return "Ad düzgün deyil / yoxdur (keçildi)"
        if (Store.gender != "all") {
            val g = Names.detect(profileTexts(root, btn))
            if (g == null) return "Cins təyin edilmədi (keçildi)"
            if (g != Store.gender) return "Cins uyğun deyil (keçildi)"
        }
        return null
    }

    /** Əsas düymədən yuxarıdakı mətnlər: ad, soyad, bio (statistika rəqəmləri istisna). */
    private fun profileTexts(root: AccessibilityNodeInfo, btn: AccessibilityNodeInfo): List<String> {
        val br = android.graphics.Rect()
        btn.getBoundsInScreen(br)
        val r = android.graphics.Rect()
        val out = ArrayList<String>()
        for (n in allNodes(root)) {
            val t = n.text?.toString() ?: continue
            if (t.isBlank()) continue
            n.getBoundsInScreen(r)
            if (r.top < br.top) out.add(t)
        }
        return out
    }

    /** Profilin əsas Follow/Following düyməsi: ən yuxarıdakı geniş düymə (təklif kartlarındakılar deyil). */
    private fun mainButton(root: AccessibilityNodeInfo): Pair<AccessibilityNodeInfo, Boolean>? {
        val minW = resources.displayMetrics.widthPixels * 0.30
        var best: AccessibilityNodeInfo? = null
        var bestTop = Int.MAX_VALUE
        var bestFollowing = false
        val r = android.graphics.Rect()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            val t = norm(n.text)
            val d = norm(n.contentDescription)
            val isF = t in FOLLOW || d in FOLLOW
            val isG = t in FOLLOWING || d in FOLLOWING
            if (isF || isG) {
                var c: AccessibilityNodeInfo = n
                var up = 0
                while (!c.isClickable && up < 3) {
                    c = c.parent ?: break
                    up++
                }
                c.getBoundsInScreen(r)
                if (r.width() >= minW && r.height() > 0 && r.top < bestTop) {
                    best = c
                    bestTop = r.top
                    bestFollowing = isG
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { stack.add(it) }
        }
        return best?.let { Pair(it, bestFollowing) }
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
        val main = mainButton(root!!)
        if (main != null && main.second) {
            record(p, Store.SKIP, "Artıq izlənilir / sorğu göndərilib"); return
        }
        val btn = main?.first
        if (btn == null) {
            if (tries < 3) {
                schedule(2500) { attempt(p, tries + 1) }
            } else {
                dumpTree(root)
                record(p, Store.FAIL, "Follow düyməsi tapılmadı")
            }
            return
        }
        val skipReason = filterReason(root, btn, p.name)
        if (skipReason != null) {
            record(p, Store.SKIP, skipReason); return
        }
        curPriv = if (containsAny(root, privatePhrases)) p.name else ""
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
        if (root != null && mainButton(root)?.second == true) { record(p, Store.OK, ""); return }
        if (n < 30) schedule(2000) { waitUser(p, n + 1) }
        else record(p, Store.FAIL, "Təsdiq gözlənildi, Follow edilmədi")
    }

    private fun verify(p: Profile) {
        if (Store.state != "running") return
        val root = rootInActiveWindow
        if (root == null) { record(p, Store.FAIL, "Ekran oxunmadı"); return }
        if (containsAny(root, BLOCK)) { safetyStop(); return }
        when {
            mainButton(root)?.second == true -> record(p, Store.OK, "")
            mainButton(root) != null -> record(p, Store.FAIL, "Follow təsdiqlənmədi")
            else -> record(p, Store.FAIL, "Nəticə aydın deyil")
        }
    }

    private fun record(p: Profile, status: Int, note: String) {
        val wasPrivate = curPriv == p.name
        val st = when (status) { Store.OK -> "UĞURLU"; Store.FAIL -> "UĞURSUZ"; Store.SKIP -> "KEÇİLDİ"; else -> "?" }
        DiagLog.log("follow", "@${p.name} $st ${note}")
        Store.setStatus(p, status, note)
        if (status == Store.OK && curPriv == p.name) Requests.add(p.name)
        curPriv = ""
        Store.current = null
        if (status != Store.SKIP) sessionDone++
        if (status == Store.OK) Limits.hit("follow")
        if (status == Store.FAIL) failStreak++ else if (status == Store.OK) failStreak = 0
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
        val goNext = { schedule(delayMs) { if (status == Store.SKIP) next() else browseGate("follow") { next() } } }
        val eS = Store.fEngStory; val eP = Store.fEngPhoto; val eV = Store.fEngVideo; val eR = Store.fEngReel
        val eC = Store.fEngComment && StoryStore.cmList().isNotEmpty() && (eP || eV || eR)
        if (status == Store.OK && !wasPrivate && (eS || eP || eV || eR)) {
            Store.statusText = "@${p.name}: stori / post"
            Store.version++
            schedule(2500) {
                if (Store.state == "running") storyBot.engageUser(p.name, eS, eP, eV, eR, comment = eC) { schedule(1500) { goNext() } }
            }
        } else goNext()
    }

    /** Alt-iş (follow dəstəsi) məhdudiyyətə düşəndə çağırılır: alt-işi bitirib əsas işə qaytarır. */
    @Volatile internal var softAbort: (() -> Unit)? = null
    private val softHits = ArrayList<Long>()

    private fun dismissBlockDialog() {
        val root = rootInActiveWindow
        if (root != null) {
            val words = setOf("ok", "dismiss", "tamam", "okay", "got it", "bağla", "close", "təsdiq")
            for (n in Screen.ordered(root)) {
                val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
                if (t in words || d in words) {
                    var c: AccessibilityNodeInfo? = n
                    while (c != null && !c.isClickable) c = c.parent
                    if (c != null) { c.performAction(AccessibilityNodeInfo.ACTION_CLICK); return }
                }
            }
        }
        performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    /**
     * Instagram məhdudiyyət göstərəndə: yalnız səbəb olan funksiya (follow, şərh, şərh bəyənmə...) kilidlənir
     * və qalan işlər davam edir. Əsas iş özü məhdudiyyətə düşübsə (məs. Like tabında bəyənmə) hər şey dayanır.
     */
    private var lastSafety = 0L

    internal fun safetyStop() {
        val nowMs = System.currentTimeMillis()
        // eyni mesaj üçün bir neçə yoxlama eyni anda çağırsa təkrar işləməsin
        if (nowMs - lastSafety < 8_000L) return
        lastSafety = nowMs
        var f = Feat.recent()
        val sec = Notice.section()
        val inGate = softAbort != null
        if (f.isEmpty() && inGate) f = "follow"
        val primary = !inGate && (f.isEmpty() || f == "story" || f == "dm" || (f == "like" && Store.mode != "act"))
        val now = System.currentTimeMillis()
        softHits.removeAll { now - it > 90_000L }
        softHits.add(now)
        val soft = !primary && f.isNotEmpty() && softHits.size <= 4 &&
            (inGate || Store.mode == "act" || (Store.mode in setOf("story", "tag") && f in setOf("follow", "comment", "cmlike")))
        if (soft) {
            Feat.lock(f)
            Notice.add("blok", "${Feat.label(f)} məhdudiyyəti gəldi. Bu funksiya ${Feat.leftText(f)} dayandırıldı, digər funksiyalar davam edir.", sec)
            DiagLog.log(secName(), "MƏHDUDİYYƏT: ${Feat.label(f)} kilidləndi, iş davam edir")
            dismissBlockDialog()
            val cb = softAbort
            if (cb != null) {
                softAbort = null
                h.removeCallbacksAndMessages(null); lastTask = null; queue = null
                schedule(2500) { cb() }
            } else {
                val t = lastTask
                schedule(2500) { t?.invoke() }
            }
            return
        }
        if (f.isNotEmpty()) Feat.lock(f)
        Notice.add("blok", "Instagram məhdudiyyət göstərdi" + (if (f.isNotEmpty()) " (${Feat.label(f)})" else "") +
            ". İş dayandırıldı. Bir neçə saat gözləyin.", sec)
        pause()
        Store.statusText = "Instagram məhdudiyyət göstərdi — dayandırıldı. Bir neçə saat gözləyin."
        Store.version++
    }

    // ---------- ekran oxuma ----------
    private fun norm(s: CharSequence?): String = s?.toString()?.trim()?.lowercase(Locale.ROOT)?.replace("\u0307", "") ?: ""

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

    internal fun containsAny(root: AccessibilityNodeInfo, phrases: List<String>): Boolean {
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

    internal fun clickNode(node: AccessibilityNodeInfo) {
        Feat.guess(node.contentDescription, node.text)
        var n: AccessibilityNodeInfo? = node
        while (n != null && !n.isClickable) n = n.parent
        n?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
}
