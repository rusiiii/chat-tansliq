package az.audit.manager

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.ListView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private val h = Handler(Looper.getMainLooper())
    private var shownVersion = -1
    private var shownStoryVersion = -1
    private lateinit var adapter: ProfileAdapter
    private lateinit var storyAdapter: StoryAdapter

    private lateinit var banner: TextView
    private lateinit var secFollow: View
    private lateinit var secStory: View
    private lateinit var tabFollow: Button
    private lateinit var tabStory: Button
    private lateinit var secLike: View
    private lateinit var tabLike: Button
    private lateinit var secRec: View
    private lateinit var tabRec: Button
    private lateinit var secUnf: View
    private lateinit var tabUnf: Button
    private lateinit var secDm: View
    private lateinit var tabDm: Button

    // follow
    private lateinit var tvStatus: TextView
    private lateinit var tvTotal: TextView
    private lateinit var tvDone: TextView
    private lateinit var tvLeft: TextView
    private lateinit var tvOk: TextView
    private lateinit var tvFail: TextView
    private lateinit var tvLast: TextView

    // stori
    private lateinit var tvSStatus: TextView
    private lateinit var tvSUsers: TextView
    private lateinit var tvSSeen: TextView
    private lateinit var tvSLikes: TextView
    private lateinit var tvSComments: TextView
    private lateinit var tvSFail: TextView
    private lateinit var rgSource: RadioGroup
    private lateinit var etCompetitor: EditText
    private lateinit var etStoryPost: EditText
    private lateinit var lbFollow: LinkBox
    private lateinit var lbStory: LinkBox
    private lateinit var lbLike: LinkBox
    private lateinit var lbSend: LinkBox
    private lateinit var llCommentOpts: View
    private lateinit var cbCLike: CheckBox
    private lateinit var etCLikes: EditText
    private lateinit var cbCStories: CheckBox
    private lateinit var cbLike: CheckBox
    private lateinit var etLikes: EditText
    private lateinit var cbComment: CheckBox
    private lateinit var etComments: EditText
    private lateinit var etCommentsPer: EditText
    private lateinit var etMaxUsers: EditText
    private lateinit var etWatch: EditText
    private lateinit var etDelayMin: EditText
    private lateinit var etDelayMax: EditText
    private lateinit var etMaxComments: EditText

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            h.postDelayed(this, 700)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        StoryStore.init(this)
        EngageStore.init(this)
        ListStore.init(applicationContext)
        Limits.init(applicationContext); Notice.init(this)
        Feat.init(this)
        Requests.init(this)
        Accounts.init(this)
        setContentView(R.layout.activity_main)
        askNotifPermission()

        banner = findViewById(R.id.banner)
        secFollow = findViewById(R.id.secFollow)
        secStory = findViewById(R.id.secStory)
        tabFollow = findViewById(R.id.tabFollow)
        tabStory = findViewById(R.id.tabStory)
        banner.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        tabFollow.setOnClickListener { showTab("follow") }
        tabStory.setOnClickListener { showTab("story") }
        secLike = findViewById(R.id.secLike)
        tabLike = findViewById(R.id.tabLike)
        tabLike.setOnClickListener { showTab("like") }
        secRec = findViewById(R.id.secRec)
        tabRec = findViewById(R.id.tabRec)
        tabRec.setOnClickListener { showTab("rec") }
        secUnf = findViewById(R.id.secUnf)
        tabUnf = findViewById(R.id.tabUnf)
        tabUnf.setOnClickListener { showTab("unf") }
        secDm = findViewById(R.id.secDm)
        tabDm = findViewById(R.id.tabDm)
        tabDm.setOnClickListener { showTab("dm") }

        bindFollow()
        bindStory()
        bindLike()
        bindRec()
        bindUnf()
        bindDm()
        bindSend()
        bindWd()
        bindAccounts()
        bindComments()
        bindBrowse()
        bindTag()
        bindEngage()
        bindTabExtras()
        bindInbox()
        bindLimits()
        bindShell()
        showTab("home")
    }

    private val featureTitles = mapOf(
        "follow" to "Follow", "story" to "Story izlə", "like" to "Like",
        "rec" to "Qeyd", "unf" to "Unfollow", "dm" to "Mesaj", "tag" to "Hashtag", "act" to "Etkileşim", "list" to "Siyahı",
        "report" to "Hesabat", "settings" to "Ayarlar", "inbox" to "Bildiriş qutusu", "limits" to "Limitlər"
    )

    private fun applyShell(t: String) {
        val home = t == "home"
        findViewById<View>(R.id.secHome).visibility = if (home) View.VISIBLE else View.GONE
        findViewById<View>(R.id.secReport).visibility = if (t == "report") View.VISIBLE else View.GONE
        findViewById<View>(R.id.secSettings).visibility = if (t == "settings") View.VISIBLE else View.GONE
        if (::secInbox.isInitialized) secInbox.visibility = if (t == "inbox") View.VISIBLE else View.GONE
        if (::secLimits.isInitialized) secLimits.visibility = if (t == "limits") View.VISIBLE else View.GONE
        findViewById<View>(R.id.headerHome).visibility = if (home) View.VISIBLE else View.GONE
        findViewById<View>(R.id.secBar).visibility = if (home) View.GONE else View.VISIBLE
        findViewById<TextView>(R.id.tvBarTitle).text = featureTitles[t] ?: ""
        val sel = when (t) { "report" -> "rep"; "settings" -> "set"; "inbox" -> "inb"; "limits" -> "lim"; else -> "home" }
        for ((k, ids) in listOf(
            "home" to (R.id.navHomeIc to R.id.navHomeTx),
            "rep" to (R.id.navRepIc to R.id.navRepTx),
            "inb" to (R.id.navInbIc to R.id.navInbTx),
            "lim" to (R.id.navLimIc to R.id.navLimTx),
            "set" to (R.id.navSetIc to R.id.navSetTx)
        )) {
            val c = if (k == sel) 0xFFFF4F9A.toInt() else 0xFFB4AACF.toInt()
            findViewById<ImageView>(ids.first).setColorFilter(c)
            findViewById<TextView>(ids.second).setTextColor(c)
        }
    }

    private fun bindShell() {
        findViewById<View>(R.id.btnBack).setOnClickListener { showTab("home") }
        findViewById<View>(R.id.tileFollow).setOnClickListener { showTab("follow") }
        findViewById<View>(R.id.tileStory).setOnClickListener { showTab("story") }
        findViewById<View>(R.id.tileLike).setOnClickListener { showTab("like") }
        findViewById<View>(R.id.tileRec).setOnClickListener { showTab("rec") }
        findViewById<View>(R.id.tileUnf).setOnClickListener { showTab("unf") }
        findViewById<View>(R.id.tileDm).setOnClickListener { showTab("dm") }
        findViewById<View>(R.id.tileSet).setOnClickListener { showTab("settings") }
        findViewById<View>(R.id.navHome).setOnClickListener { showTab("home") }
        findViewById<View>(R.id.navRep).setOnClickListener { showTab("report") }
        findViewById<View>(R.id.navLim).setOnClickListener { showTab("limits"); limitsUi?.refresh(true) }
        findViewById<View>(R.id.navInb).setOnClickListener { Notice.markAllRead(); showTab("inbox"); inboxUi?.refresh(true) }
        findViewById<View>(R.id.navSet).setOnClickListener { showTab("settings") }
        findViewById<View>(R.id.navAbout).setOnClickListener {
            android.app.AlertDialog.Builder(this)
                .setTitle("Auditoriya İdarəsi")
                .setMessage("Instagram hesabınızı Giriş xidməti vasitəsilə idarə edən köməkçi: Follow, Story izlə, Like, Qeyd, Unfollow və Mesaj sil bölmələri.\n\nProqram parol saxlamır və heç bir məlumatı internetə göndərmir. Qeyd və diaqnostika faylları yalnız sizin telefonda yaranır.\n\nDaimi qayda: Ərəb, Fars, Rus (Kiril) və Erməni yazısı olan profillərə follow, like, stori baxışı və şərh bəyənməsi edilmir.\n\nXəbərdarlıq: avtomatik əməliyyatlar Instagram qaydalarına zidd ola bilər və hesaba məhdudiyyət gətirə bilər. Az say və uzun gecikmə ilə istifadə edin.")
                .setPositiveButton("Bağla", null)
                .show()
        }
        findViewById<View>(R.id.btnSetAcc).setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        findViewById<View>(R.id.btnSetBat).setOnClickListener {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            catch (e: Exception) { toast("Bu telefonda açmaq mümkün olmadı: Ayarlar → Batareya bölməsinə baxın") }
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (StoryStore.tab != "home") showTab("home") else super.onBackPressed()
    }

    private fun showTab(t: String) {
        StoryStore.tab = t
        applyShell(t)
        secFollow.visibility = if (t == "follow") View.VISIBLE else View.GONE
        secStory.visibility = if (t == "story") View.VISIBLE else View.GONE
        secLike.visibility = if (t == "like") View.VISIBLE else View.GONE
        secRec.visibility = if (t == "rec") View.VISIBLE else View.GONE
        secUnf.visibility = if (t == "unf") View.VISIBLE else View.GONE
        secDm.visibility = if (t == "dm") View.VISIBLE else View.GONE
        if (::secTag.isInitialized) secTag.visibility = if (t == "tag") View.VISIBLE else View.GONE
        if (::secEng.isInitialized) secEng.visibility = if (t == "act") View.VISIBLE else View.GONE
        if (::secList.isInitialized) secList.visibility = if (t == "list") View.VISIBLE else View.GONE
        if (t == "list") listUi?.renderTable()
        tabDm.setBackgroundResource(if (t == "dm") R.drawable.bg_purple else R.drawable.bg_card)
        tabUnf.setBackgroundResource(if (t == "unf") R.drawable.bg_purple else R.drawable.bg_card)
        tabRec.setBackgroundResource(if (t == "rec") R.drawable.bg_purple else R.drawable.bg_card)
        tabFollow.setBackgroundResource(if (t == "follow") R.drawable.bg_purple else R.drawable.bg_card)
        tabStory.setBackgroundResource(if (t == "story") R.drawable.bg_purple else R.drawable.bg_card)
        tabLike.setBackgroundResource(if (t == "like") R.drawable.bg_purple else R.drawable.bg_card)
    }

    // ================= HESABLAR =================
    private var accShownVersion = -1

    private lateinit var secTag: LinearLayout
    private lateinit var secEng: LinearLayout
    private lateinit var secList: LinearLayout
    private var listUi: ListUi? = null
    private lateinit var secInbox: LinearLayout
    private lateinit var secLimits: LinearLayout
    private var limitsUi: LimitsUi? = null
    private var inboxUi: InboxUi? = null
    private var engUi: EngageUi? = null
    private lateinit var tvTgStatus: TextView
    private lateinit var tvTgStats: TextView

    private fun addCheckAfter(anchor: Int, label: String, get: () -> Boolean, set: (Boolean) -> Unit) {
        val a = findViewById<View>(anchor)
        val p = a.parent as ViewGroup
        val c = CheckBox(this)
        c.text = label; c.setTextColor(Color.WHITE); c.textSize = 15f
        c.minHeight = (44 * resources.displayMetrics.density).toInt()
        c.isChecked = get()
        c.setOnCheckedChangeListener { _, on -> set(on) }
        p.addView(c, p.indexOfChild(a) + 1)
    }

    /** Ayarlar: 5 şərh şablonu + hər bölməyə "şərh yaz" qutuları. */
    private fun bindComments() {
        val host = findViewById<LinearLayout>(R.id.secSettings)
        val c = Card(this, host, 14, R.drawable.bg_hero)
        c.text("Şərh şablonları", 17f, "#FFFFFF", bold = true, top = 0)
        c.text("Postlara yazılacaq 5 fərqli şərh. Proqram onları növbə ilə işlədir ki, eyni mətn təkrarlanmasın (spamdan qorunmaq üçün). Boş buraxılanlar işlənmir. Şərh yalnız hər bölmədə \"Şərh yaz\" qutusu işarələnəndə yazılır.", 12f)
        for (i in 1..5) c.field("Şərh $i", StoryStore.cmAt(i), { StoryStore.setCmAt(i, it) })
        c.text("Diqqət: Instagram eyni anda çox şərhi spam sayır. Gündə az sayda və uzun fasilə ilə yazın.", 11f, "#8A8A99")

        addCheckAfter(R.id.cbFEngReel, "Postuna şərh yaz (şablonlardan; yuxarıdakı post növlərindən ən azı biri seçili olmalıdır)", { Store.fEngComment }, { Store.fEngComment = it })
        addCheckAfter(R.id.cbLStories, "Bəyənilən postlara şərh yaz (profil postu və ana lent, şablonlardan)", { StoryStore.lkCmPost }, { StoryStore.lkCmPost = it })
        addCheckAfter(R.id.cbComment, "Stori şərhi üçün yuxarıdakı yerinə Ayarlar-dakı 5 şablondan istifadə et", { StoryStore.cmStoryShared }, { StoryStore.cmStoryShared = it })
    }

    /** Yeni tab: Hashtag və Lokasiya. */
    private fun bindTag() {
        // ana ekranda kafel
        val tileSet = findViewById<View>(R.id.tileSet)
        val row = tileSet.parent as LinearLayout
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val tile = LinearLayout(this)
        tile.orientation = LinearLayout.HORIZONTAL
        tile.gravity = android.view.Gravity.CENTER_VERTICAL
        tile.setBackgroundResource(R.drawable.bg_tile)
        tile.isClickable = true; tile.isFocusable = true
        tile.minimumHeight = dp(92)
        tile.setPadding(dp(12), dp(12), dp(12), dp(12))
        val ic = ImageView(this)
        ic.setBackgroundResource(R.drawable.g_pink); ic.setPadding(dp(12), dp(12), dp(12), dp(12)); ic.setImageResource(R.drawable.ic_heart)
        tile.addView(ic, LinearLayout.LayoutParams(dp(48), dp(48)))
        val tx = LinearLayout(this)
        tx.orientation = LinearLayout.VERTICAL
        val t1 = TextView(this); t1.text = "Hashtag"; t1.setTextColor(Color.WHITE); t1.textSize = 16f; t1.setTypeface(t1.typeface, android.graphics.Typeface.BOLD)
        val t2 = TextView(this); t2.text = "postları gəz"; t2.setTextColor(Color.parseColor("#B4AACF")); t2.textSize = 11f
        tx.addView(t1); tx.addView(t2)
        tile.addView(tx, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.marginStart = dp(10) })
        val ch = ImageView(this)
        ch.setBackgroundResource(R.drawable.bg_chev); ch.setPadding(dp(4), dp(4), dp(4), dp(4)); ch.setImageResource(R.drawable.ic_chev)
        tile.addView(ch, LinearLayout.LayoutParams(dp(24), dp(24)))
        row.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(dp(5), dp(5), dp(5), dp(5)) })
        tile.setOnClickListener { showTab("tag") }

        // bölmə
        val dm = findViewById<View>(R.id.secDm)
        val parent = dm.parent as ViewGroup
        secTag = LinearLayout(this)
        secTag.orientation = LinearLayout.VERTICAL
        secTag.visibility = View.GONE
        parent.addView(secTag, parent.indexOfChild(dm) + 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val c1 = Card(this, secTag, 6)
        c1.text("Hansı hashtag?", 13f, "#B79CFF")
        c1.field("Hashtag adı (məs: baku). Bir neçəsi vergüllə", StoryStore.tgText, { StoryStore.tgText = it })
        c1.text("Hashtag səhifəsi açılır, ilk post (Reels və ya foto) açılır və postlar ardıcıl gəzilir.", 11f, "#8A8A99")

        val c2 = Card(this, secTag, 8)
        c2.text("1) Hər postda nə edək?", 13f, "#B79CFF")
        c2.check("Postu bəyən", { StoryStore.tgLike }, { StoryStore.tgLike = it })
        c2.check("Postun altına şərh yaz (Ayarlar-dakı 5 şablondan)", { StoryStore.tgComment }, { StoryStore.tgComment = it })
        c2.check("Post sahibinin storisinə bax və bəyən", { StoryStore.tgStory }, { StoryStore.tgStory = it })
        c2.check("Post sahibini follow et", { StoryStore.tgFollow }, { StoryStore.tgFollow = it })
        c2.single("Hər hashtag üçün neçə post? (0 = bitənədək)", StoryStore.tgCount) { StoryStore.tgCount = it.coerceAtLeast(0) }
        c2.pair("Postlar arası gözləmə, saniyə (min / max)", StoryStore.tgMin, StoryStore.tgMax, { StoryStore.tgMin = it }, { StoryStore.tgMax = it })

        val c2b = Card(this, secTag, 8)
        c2b.text("2) Siyahıya kimləri alaq? (ikisini də seçə bilərsən)", 13f, "#B79CFF")
        c2b.check("Postu bəyənənləri siyahıya al", { StoryStore.tgFlLikers }, { StoryStore.tgFlLikers = it })
        c2b.check("Şərh yazanları siyahıya al", { StoryStore.tgFlComm }, { StoryStore.tgFlComm = it })
        c2b.single("Hər postdan neçə nəfər toplansın", StoryStore.tgPerPost) { StoryStore.tgPerPost = it.coerceIn(1, 100) }
        c2b.text("Siyahıdan hansı adamlar götürülsün:", 13f, "#D0D0DC", top = 10)
        c2b.radio(listOf("all" to "Fərq etməz, hamısı (storisi olan və olmayan)", "story" to "Yalnız storisi olanlar (storisizlər götürülmür)"),
            if (StoryStore.tgOnlyStory) "story" else "all") { StoryStore.tgOnlyStory = (it == "story") }
        c2b.check("Şərh yazanların şərhlərini bəyən", { StoryStore.tgCmLike }, { StoryStore.tgCmLike = it })
        c2b.check("Postdakı BÜTÜN şərhləri bəyən (hər kəsin, limitsiz, storisi olub-olmamasından asılı olmayaraq)", { StoryStore.tgCmLikeCol }, { StoryStore.tgCmLikeCol = it })
        c2b.single("Hər postda neçə şərh bəyənilsin", StoryStore.tgCmLikes) { StoryStore.tgCmLikes = it.coerceIn(1, 30) }

        val c2c = Card(this, secTag, 8)
        c2c.text("3) Siyahıdakı adamlara nə edək? (postlar bitəndən sonra)", 13f, "#B79CFF")
        c2c.check("Storisinə bax və bəyən", { StoryStore.tgPStory }, { StoryStore.tgPStory = it })
        c2c.check("   Storisinə şərh yaz (şablonlardan)", { StoryStore.tgPStoryCmt }, { StoryStore.tgPStoryCmt = it })
        c2c.check("1-ci postunu bəyən (foto/video/reels)", { StoryStore.tgPPost }, { StoryStore.tgPPost = it })
        c2c.check("   1-ci postuna şərh yaz (şablonlardan)", { StoryStore.tgPPostCmt }, { StoryStore.tgPPostCmt = it })
        c2c.check("Follow et", { StoryStore.tgPFollow }, { StoryStore.tgPFollow = it })
        c2c.check("Mesaj göndər (MESAJ tabındakı mətnlər və ayarlarla)", { StoryStore.tgPMsg }, { StoryStore.tgPMsg = it })
        c2c.single("Stori/post üçün ən çox neçə nəfərlə işlənsin (0 = hamısı)", StoryStore.tgPplMax) { StoryStore.tgPplMax = it.coerceAtLeast(0) }
        c2c.text("Follow və mesaj mərhələlərində Follow/MESAJ tablarındakı limit, gecikmə və filtr ayarları tətbiq olunur. Hər addım ayrıca seçilir; seçilməyən işləmir.", 11f, "#8A8A99")
        c2c.text("Daimi qaydalar: təsdiqlənmiş (mavi qalıq) hesablara, sponsorlu postlara və ərəb/fars/rus/erməni yazılı hesablara heç nə edilmir.", 11f, "#8A8A99")

        val c3 = Card(this, secTag, 8)
        tvTgStatus = c3.text("", 14f, "#FFFFFF", bold = true, top = 0)
        tvTgStats = c3.text("", 12f, "#D0D0DC")
        c3.buttons(
            "START" to { tagStartPressed() },
            "STOP" to { stopPressed() },
            "Fasilə" to { service()?.pause() ?: toast("Xidmət işləmir") },
            "Davam" to { service()?.resume() ?: toast("Xidmət işləmir") }
        )
        c3.buttons("Diaqnostika" to { exportDiag("tag", 12) })
    }

    /** Yeni tab: Etkileşim (seans idarəçisi). Bütün məzmun EngageUi komponentindədir. */
    /** Story və Like tablarına yeni kartlar (təsadüfi follow, hashtag, şərh bəyənmə). */
    private fun bindTabExtras() {
        run {
            val a = findViewById<View>(R.id.tvSStatus)
            val p = a.parent as ViewGroup
            var idx = p.indexOfChild(a)
            idx = TabExtras.firstPostCard(this, p, idx)
            idx = TabExtras.tagCard(this, p, idx, "story") { tagTabStart("story") }
            TabExtras.followCard(this, p, idx, "story")
        }
        run {
            val a = findViewById<View>(R.id.tvLStatus)
            val p = a.parent as ViewGroup
            var idx = p.indexOfChild(a)
            idx = TabExtras.cmLikeCard(this, p, idx)
            idx = TabExtras.tagCard(this, p, idx, "like") { tagTabStart("like") }
            TabExtras.followCard(this, p, idx, "like")
        }
    }

    private fun tagTabStart(origin: String) {
        if (!accessibilityOn()) {
            toast("Əvvəlcə Giriş xidmətini aktiv edin")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val s = service()
        if (s == null) { toast("Xidmət hələ qoşulmayıb, bir neçə saniyə sonra yenidən basın"); return }
        if (Store.state == "paused") { s.resume(); return }
        if (Store.state == "running") { toast("Artıq işləyir"); return }
        if (StoryStore.tcS(origin, "text", "").isBlank()) { toast("Hashtag adı yazın"); return }
        android.app.AlertDialog.Builder(this)
            .setTitle("Başlasın?")
            .setMessage("Seçilmiş əməliyyatlar hashtag postlarında işləyəcək. Instagram çox sürətli və ya eyni hərəkətləri spam sayıb məhdudiyyət qoya bilər; sayı az, gözləməni uzun saxlayın.")
            .setNegativeButton("Ləğv et", null)
            .setPositiveButton("Başla") { _, _ ->
                FollowGate.reset()
                s.withAccount {
                    val err = s.tagBot.start(origin)
                    if (err != null) toast(err)
                }
            }
            .show()
    }

    private fun bindInbox() {
        val rep = findViewById<View>(R.id.secReport)
        val parent = rep.parent as ViewGroup
        secInbox = LinearLayout(this)
        secInbox.orientation = LinearLayout.VERTICAL
        secInbox.visibility = View.GONE
        parent.addView(secInbox, parent.indexOfChild(rep) + 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        inboxUi = InboxUi(this, secInbox)
        inboxUi?.build()
    }

    private fun bindLimits() {
        val rep = findViewById<View>(R.id.secReport)
        val parent = rep.parent as ViewGroup
        secLimits = LinearLayout(this)
        secLimits.orientation = LinearLayout.VERTICAL
        secLimits.visibility = View.GONE
        parent.addView(secLimits, parent.indexOfChild(rep) + 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        limitsUi = LimitsUi(this, secLimits)
        limitsUi?.build()
    }

    private fun updateInboxBadge() {
        if (::secLimits.isInitialized && secLimits.visibility == View.VISIBLE) limitsUi?.refresh()
        val n = Notice.unread()
        val b = findViewById<TextView>(R.id.navInbBadge)
        if (n > 0) { b.text = if (n > 99) "99+" else n.toString(); b.visibility = View.VISIBLE } else b.visibility = View.GONE
        if (::secInbox.isInitialized && secInbox.visibility == View.VISIBLE) { inboxUi?.refresh(); if (n > 0) Notice.markAllRead() }
    }

    private fun bindEngage() {
        val tileSet = findViewById<View>(R.id.tileSet)
        val row = tileSet.parent as LinearLayout
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val rowHost = row.parent as ViewGroup
        val newRow = LinearLayout(this)
        newRow.orientation = LinearLayout.HORIZONTAL
        val tile = LinearLayout(this)
        tile.orientation = LinearLayout.HORIZONTAL
        tile.gravity = android.view.Gravity.CENTER_VERTICAL
        tile.setBackgroundResource(R.drawable.bg_tile)
        tile.isClickable = true; tile.isFocusable = true
        tile.minimumHeight = dp(92)
        tile.setPadding(dp(12), dp(12), dp(12), dp(12))
        val ic = ImageView(this)
        ic.setBackgroundResource(R.drawable.g_teal); ic.setPadding(dp(12), dp(12), dp(12), dp(12)); ic.setImageResource(R.drawable.ic_robot)
        tile.addView(ic, LinearLayout.LayoutParams(dp(48), dp(48)))
        val tx = LinearLayout(this)
        tx.orientation = LinearLayout.VERTICAL
        val t1 = TextView(this); t1.text = "Etkileşim"; t1.setTextColor(Color.WHITE); t1.textSize = 16f; t1.setTypeface(t1.typeface, android.graphics.Typeface.BOLD)
        val t2 = TextView(this); t2.text = "avtomatik seans"; t2.setTextColor(Color.parseColor("#B4AACF")); t2.textSize = 11f
        tx.addView(t1); tx.addView(t2)
        tile.addView(tx, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.marginStart = dp(10) })
        val ch = ImageView(this)
        ch.setBackgroundResource(R.drawable.bg_chev); ch.setPadding(dp(4), dp(4), dp(4), dp(4)); ch.setImageResource(R.drawable.ic_chev)
        tile.addView(ch, LinearLayout.LayoutParams(dp(24), dp(24)))
        newRow.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(dp(5), dp(5), dp(5), dp(5)) })
        val tile2 = LinearLayout(this)
        tile2.orientation = LinearLayout.HORIZONTAL
        tile2.gravity = android.view.Gravity.CENTER_VERTICAL
        tile2.setBackgroundResource(R.drawable.bg_tile)
        tile2.isClickable = true; tile2.isFocusable = true
        tile2.minimumHeight = dp(92)
        tile2.setPadding(dp(12), dp(12), dp(12), dp(12))
        val ic2 = ImageView(this)
        ic2.setBackgroundResource(R.drawable.g_orange); ic2.setPadding(dp(12), dp(12), dp(12), dp(12)); ic2.setImageResource(R.drawable.ic_robot)
        tile2.addView(ic2, LinearLayout.LayoutParams(dp(48), dp(48)))
        val tx2 = LinearLayout(this)
        tx2.orientation = LinearLayout.VERTICAL
        val u1 = TextView(this); u1.text = "Siyahı"; u1.setTextColor(Color.WHITE); u1.textSize = 16f; u1.setTypeface(u1.typeface, android.graphics.Typeface.BOLD)
        val u2 = TextView(this); u2.text = "ad bazası"; u2.setTextColor(Color.parseColor("#B4AACF")); u2.textSize = 11f
        tx2.addView(u1); tx2.addView(u2)
        tile2.addView(tx2, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.marginStart = dp(10) })
        newRow.addView(tile2, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).also { it.setMargins(dp(5), dp(5), dp(5), dp(5)) })
        tile2.setOnClickListener { showTab("list") }
        rowHost.addView(newRow, rowHost.indexOfChild(row) + 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        tile.setOnClickListener { showTab("act") }

        val dm = findViewById<View>(R.id.secDm)
        val parent = dm.parent as ViewGroup
        secEng = LinearLayout(this)
        secEng.orientation = LinearLayout.VERTICAL
        secEng.visibility = View.GONE
        parent.addView(secEng, parent.indexOfChild(dm) + 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        engUi = EngageUi(this, secEng,
            onStart = { resume, once -> engStart(resume, once) },
            onStop = { stopPressed() },
            onPause = { service()?.pause() ?: toast("Xidmət işləmir") },
            onResume = { service()?.resume() ?: toast("Xidmət işləmir") },
            onDiag = { exportDiag("etkilesim", 13) }
        )
        engUi?.build()

        secList = LinearLayout(this)
        secList.orientation = LinearLayout.VERTICAL
        secList.visibility = View.GONE
        parent.addView(secList, parent.indexOfChild(secEng) + 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        listUi = ListUi(this, secList,
            onStart = { only -> listStart(only) },
            onStop = { stopPressed() },
            onPause = { service()?.pause() ?: toast("Xidmət işləmir") },
            onResume = { service()?.resume() ?: toast("Xidmət işləmir") },
            onDiag = { exportDiag("siyahi", 14) },
            onCsv = {
                val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
                i.addCategory(Intent.CATEGORY_OPENABLE)
                i.type = "text/csv"
                i.putExtra(Intent.EXTRA_TITLE, "siyahi_${stamp()}.csv")
                startActivityForResult(i, 15)
            }
        )
        listUi?.build()
    }

    private fun listStart(only: Boolean) {
        if (!accessibilityOn()) {
            toast("Əvvəlcə Giriş xidmətini aktiv edin")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val s = service()
        if (s == null) { toast("Xidmət hələ qoşulmayıb, bir neçə saniyə sonra yenidən basın"); return }
        if (Store.state == "paused" && Store.mode == "act") { s.resume(); return }
        if (Store.state != "idle") { toast("Artıq işləyir. Əvvəlcə STOP basın"); return }
        val risky = !only && (ListStore.aMsg || ListStore.aComment)
        android.app.AlertDialog.Builder(this)
            .setTitle("Başlasın?")
            .setMessage(
                (if (only) "Hashtag və linklərdən ad toplanacaq." else "Yandırdığınız əməliyyatlar siyahıdakı adamlarla ardıcıllıqla ediləcək.") +
                    (if (risky) "\n\nDiqqət: mesaj və/və ya şərh yazma yandırılıb — bunlar ən təhlükəli əməliyyatlardır, limitləri kiçik saxlayın." else "") +
                    "\n\nTelefon açıq qalmalı və Instagram ana ekranda olmalıdır."
            )
            .setNegativeButton("Ləğv et", null)
            .setPositiveButton("Başla") { _, _ ->
                service()?.withAccount {
                    val err = service()?.listBot?.start(only)
                    if (err != null) toast(err)
                }
            }
            .show()
    }

    private fun engStart(resume: Boolean, once: String?) {
        if (!accessibilityOn()) {
            toast("Əvvəlcə Giriş xidmətini aktiv edin")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val s = service()
        if (s == null) { toast("Xidmət hələ qoşulmayıb, bir neçə saniyə sonra yenidən basın"); return }
        if (Store.state == "paused" && Store.mode == "act") { s.resume(); return }
        if (Store.state != "idle") { toast("Artıq işləyir. Əvvəlcə STOP basın"); return }
        if (resume && !(EngageStore.resumable && EngageStore.endAt > System.currentTimeMillis())) {
            toast("Davam etdiriləcək yarımçıq seans yoxdur"); return
        }
        val msg = if (once != null) "Seçilmiş fəaliyyət bir dəfə sınaqdan keçiriləcək."
        else if (resume) "Yarımçıq seans qalan vaxtla davam edəcək."
        else "Seans ${EngageStore.sessMin} dəqiqə işləyəcək, vaxt bitəndə özü dayanacaq. Telefon açıq qalmalı və Instagram ana ekranda olmalıdır. Instagram eyni hərəkətləri spam saya bilər; limitləri aşağı saxlayın."
        android.app.AlertDialog.Builder(this)
            .setTitle("Başlasın?")
            .setMessage(msg)
            .setNegativeButton("Ləğv et", null)
            .setPositiveButton("Başla") { _, _ ->
                service()?.withAccount {
                    val err = service()?.engageBot?.start(resume, once)
                    if (err != null) toast(err)
                }
            }
            .show()
    }

    private fun tagStartPressed() {
        if (!accessibilityOn()) {
            toast("Əvvəlcə Giriş xidmətini aktiv edin")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val s = service()
        if (s == null) { toast("Xidmət hələ qoşulmayıb, bir neçə saniyə sonra yenidən basın"); return }
        if (Store.state == "paused") { s.resume(); return }
        if (Store.state == "running") { toast("Artıq işləyir"); return }
        if (StoryStore.tgText.isBlank()) { toast("Hashtag adı yazın"); return }
        android.app.AlertDialog.Builder(this)
            .setTitle("Başlasın?")
            .setMessage("Seçilmiş əməliyyatlar hashtag postlarında işləyəcək. Instagram çox sürətli və ya eyni hərəkətləri spam sayıb məhdudiyyət qoya bilər; sayı az, gözləməni uzun saxlayın.")
            .setNegativeButton("Ləğv et", null)
            .setPositiveButton("Başla") { _, _ ->
                service()?.withAccount {
                    val err = service()?.tagBot?.start()
                    if (err != null) toast(err)
                }
            }
            .show()
    }

    /** Ayarlar: "Təbii gəzinti" paneli (hər şey tənzimlənir). */
    private fun bindBrowse() {
        val host = findViewById<LinearLayout>(R.id.secSettings)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundResource(R.drawable.bg_hero)
        card.setPadding(dp(12), dp(12), dp(12), dp(12))
        host.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(14) })

        fun text(t: String, size: Float, color: String, bold: Boolean = false, top: Int = 6): TextView {
            val tv = TextView(this)
            tv.text = t; tv.textSize = size; tv.setTextColor(Color.parseColor(color))
            if (bold) tv.setTypeface(tv.typeface, android.graphics.Typeface.BOLD)
            card.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(top) })
            return tv
        }
        fun check(label: String, get: () -> Boolean, set: (Boolean) -> Unit): CheckBox {
            val c = CheckBox(this)
            c.text = label; c.setTextColor(Color.WHITE); c.textSize = 15f; c.minHeight = dp(44)
            c.isChecked = get()
            c.setOnCheckedChangeListener { _, on -> set(on) }
            card.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            return c
        }
        fun box(value: Int, hint: String, set: (Int) -> Unit): EditText {
            val e = EditText(this)
            e.setText(value.toString()); e.hint = hint
            e.inputType = InputType.TYPE_CLASS_NUMBER
            e.setBackgroundColor(Color.parseColor("#1E1E2A"))
            e.setTextColor(Color.WHITE); e.setHintTextColor(Color.parseColor("#8A8A99")); e.textSize = 15f
            e.setPadding(dp(10), 0, dp(10), 0); e.isSingleLine = true
            e.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { s?.toString()?.trim()?.toIntOrNull()?.let(set) }
            })
            return e
        }
        fun pair(label: String, a: Int, b: Int, setA: (Int) -> Unit, setB: (Int) -> Unit) {
            text(label, 13f, "#D0D0DC", top = 10)
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            val ea = box(a, "min", setA); val eb = box(b, "max", setB)
            row.addView(ea, LinearLayout.LayoutParams(0, dp(46), 1f).also { it.marginEnd = dp(6) })
            row.addView(eb, LinearLayout.LayoutParams(0, dp(46), 1f))
            card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.topMargin = dp(4) })
        }
        fun single(label: String, v: Int, set: (Int) -> Unit) {
            text(label, 13f, "#D0D0DC", top = 10)
            card.addView(box(v, "", set), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).also { it.topMargin = dp(4) })
        }

        text("Təbii gəzinti", 17f, "#FFFFFF", bold = true, top = 0)
        text("Qutu işarələnəndə Follow, Unfollow, Mesaj, Like və Stori işləri hər bir neçə əməliyyatdan sonra dayanır, proqram ana səhifəyə keçib insan kimi gəzir və sonra işə qayıdır. Söndürsəniz, iş əvvəlki kimi fasiləsiz gedir. Bütün rəqəmləri özünüz təyin edin (min və max arasında təsadüfi seçilir).", 12f, "#D0D0DC")
        check("Təbii gəzintini aktiv et", { Store.brOn }, { Store.brOn = it })

        pair("Hər neçə əməliyyatdan sonra gəzinti olsun? (min / max)", Store.brEveryMin, Store.brEveryMax, { Store.brEveryMin = it.coerceAtLeast(1) }, { Store.brEveryMax = it.coerceAtLeast(1) })
        pair("Gəzintinin ümumi müddəti, saniyə (min / max)", Store.brDurMin, Store.brDurMax, { Store.brDurMin = it }, { Store.brDurMax = it })
        pair("Bir storiyə baxış müddəti, saniyə (min / max)", Store.brFrameMin, Store.brFrameMax, { Store.brFrameMin = it }, { Store.brFrameMax = it })

        text("Gəzinti zamanı nə edilsin?", 14f, "#B79CFF", bold = true, top = 14)
        check("Ana səhifədən storilərə bax", { Store.brStories }, { Store.brStories = it })
        pair("Neçə stori izlənsin? (min / max)", Store.brStMin, Store.brStMax, { Store.brStMin = it }, { Store.brStMax = it })
        check("Lenti sürüşdür (post, video, reels)", { Store.brFeed }, { Store.brFeed = it })
        check("Storiləri və postları bəyən", { Store.brLike }, { Store.brLike = it })
        check("Lentdə bəyənilən postlara şərh yaz (Şərh şablonlarından)", { Store.brComment }, { Store.brComment = it })
        pair("Lentdə neçə post/video bəyənilsin? (min / max)", Store.brLkMin, Store.brLkMax, { Store.brLkMin = it }, { Store.brLkMax = it })
        single("Bəyənmə ehtimalı, faiz (0–100)", Store.brProb, { Store.brProb = it.coerceIn(0, 100) })
        check("Məni izləyənlərin storilərinə bax və bəyən", { Store.brFollowers }, { Store.brFollowers = it })
        pair("Neçə izləyicinin storisinə baxılsın? (min / max)", Store.brFolMin, Store.brFolMax, { Store.brFolMin = it }, { Store.brFolMax = it })
        text("İzləyicilərin storiləri yalnız Follow, Unfollow və Mesaj işləri zamanı olur (Like və Stori işində söndürülür). Ərəb, fars, rus və erməni yazılı hesablara toxunulmur.", 11f, "#8A8A99")
    }

    private fun bindAccounts() {
        findViewById<Button>(R.id.btnAccAdd).setOnClickListener {
            val et = findViewById<EditText>(R.id.etAccName)
            if (Accounts.add(et.text.toString())) { et.setText("") } else toast("İstifadəçi adı düzgün deyil (hərf, rəqəm, nöqtə, alt xətt)")
        }
        findViewById<Button>(R.id.btnAccDiag).setOnClickListener { exportDiag("hesab", 10) }
        findViewById<View>(R.id.rowHomeAcc).setOnClickListener { chooseAccount() }
    }

    private fun chooseAccount() {
        val l = Accounts.list()
        if (l.isEmpty()) {
            toast("Əvvəlcə Ayarlar bölməsində hesab adlarını əlavə edin")
            showTab("settings")
            return
        }
        val items = arrayOf("Seçilməyib (Instagram-da açıq olan hesab)") + l.map { "@$it" }
        val cur = if (Accounts.selected.isEmpty()) 0 else l.indexOf(Accounts.selected) + 1
        AlertDialog.Builder(this)
            .setTitle("Hansı hesabda işləyək?")
            .setSingleChoiceItems(items, cur) { d, which ->
                Accounts.selected = if (which == 0) "" else l[which - 1]
                d.dismiss()
            }
            .setNegativeButton("Bağla", null)
            .show()
    }

    private fun refreshAccounts() {
        val sel = Accounts.selected
        findViewById<TextView>(R.id.tvHomeAcc).text =
            if (sel.isEmpty()) "Hesab: seçilməyib" else "Hesab: @$sel"
        if (accShownVersion == Accounts.version) return
        accShownVersion = Accounts.version
        val box = findViewById<LinearLayout>(R.id.llAccList)
        box.removeAllViews()
        val l = Accounts.list()
        if (l.isEmpty()) {
            box.addView(TextView(this).apply { text = "Hələ hesab əlavə edilməyib"; setTextColor(Color.parseColor("#8A8A99")); textSize = 13f })
            return
        }
        for (n in l) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(0, 4, 0, 4) }
            val rb = android.widget.RadioButton(this).apply {
                text = "@$n"; setTextColor(Color.WHITE); textSize = 15f
                isChecked = n == sel
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { Accounts.selected = if (Accounts.selected == n) "" else n }
            }
            val del = Button(this).apply {
                text = "Sil"; isAllCaps = false; textSize = 12f; setTextColor(Color.WHITE)
                setBackgroundResource(R.drawable.bg_card)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 90)
                setOnClickListener { Accounts.remove(n) }
            }
            row.addView(rb); row.addView(del); box.addView(row)
        }
    }

    // ================= QAPALI SORĞULAR =================
    private var wdShownVersion = -1

    private fun bindWd() {
        findViewById<EditText>(R.id.etWdHours).setText(Requests.hours.toString())
        findViewById<EditText>(R.id.etWdMin).setText(Requests.dMin.toString())
        findViewById<EditText>(R.id.etWdMax).setText(Requests.dMax.toString())
        findViewById<Button>(R.id.btnWdStart).setOnClickListener {
            saveWdFields()
            val names = Requests.pending(Requests.hours * 3_600_000L)
            wdStart(names, "${names.size} qapalı profilin sorğusu geri çəkilsin?")
        }
        findViewById<Button>(R.id.btnWdStop).setOnClickListener { stopPressed() }
        findViewById<Button>(R.id.btnWdClear).setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage("Qapalı profil siyahısı silinsin? (Instagram-dakı sorğulara toxunulmur)")
                .setPositiveButton("Bəli") { _, _ -> Requests.clear() }
                .setNegativeButton("Xeyr", null)
                .show()
        }
        findViewById<Button>(R.id.btnWdDiag).setOnClickListener { saveWdFields(); exportDiag("sorgu", 9) }
    }

    private fun saveWdFields() {
        Requests.hours = intOf(findViewById(R.id.etWdHours), 24).coerceAtLeast(0)
        val mn = intOf(findViewById(R.id.etWdMin), 8).coerceAtLeast(3)
        Requests.dMin = mn
        Requests.dMax = maxOf(mn, intOf(findViewById(R.id.etWdMax), 20))
    }

    private fun wdStart(names: List<String>, question: String) {
        if (!accessibilityOn()) {
            toast("Əvvəlcə Giriş xidmətini aktiv edin")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val s = service()
        if (s == null) { toast("Xidmət hələ qoşulmayıb, bir neçə saniyə sonra yenidən basın"); return }
        if (Store.state != "idle") { toast("Əvvəlcə işləyən bölməni dayandırın"); return }
        if (names.isEmpty()) { toast("Geri çəkiləcək sorğu yoxdur (saat şərtini yoxlayın)"); return }
        AlertDialog.Builder(this)
            .setTitle("Sorğular geri çəkilsin?")
            .setMessage(question)
            .setNegativeButton("Ləğv et", null)
            .setPositiveButton("Davam") { _, _ ->
                service()?.withAccount { val err = service()?.startWithdraw(names); if (err != null) toast(err) }
            }
            .show()
    }

    private fun refreshWdList() {
        if (wdShownVersion == Requests.version) return
        wdShownVersion = Requests.version
        val box = findViewById<LinearLayout>(R.id.llWdList)
        box.removeAllViews()
        val now = System.currentTimeMillis()
        val all = Requests.snapshot().sortedByDescending { it.ts }.take(80)
        if (all.isEmpty()) {
            box.addView(TextView(this).apply { text = "Hələ qapalı profilə sorğu göndərilməyib"; setTextColor(Color.parseColor("#8A8A99")); textSize = 13f })
            return
        }
        for (r in all) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(0, 6, 0, 6) }
            val hrs = (now - r.ts) / 3_600_000L
            val st = when (r.state) { 'P' -> "gözləyir"; 'A' -> "qəbul edib"; else -> "geri çəkilib" }
            val tv = TextView(this).apply {
                text = "@${r.name}\n${if (hrs < 1) "bu saat" else "$hrs saat əvvəl"} · $st"
                setTextColor(Color.WHITE); textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(tv)
            if (r.state == 'P') {
                val b = Button(this).apply {
                    text = "Geri çək"; isAllCaps = false; textSize = 12f; setTextColor(Color.WHITE)
                    setBackgroundResource(R.drawable.bg_purple)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, 90)
                    setOnClickListener { saveWdFields(); wdStart(listOf(r.name), "@${r.name} üçün sorğu geri çəkilsin?") }
                }
                row.addView(b)
            }
            box.addView(row)
        }
    }

    // ================= BİLDİRİŞ İCAZƏSİ =================
    private fun askNotifPermission() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 77)
        } catch (e: Exception) { }
    }

    // ================= MESAJ GÖNDƏR =================
    private fun msgTab(send: Boolean) {
        findViewById<View>(R.id.boxSend).visibility = if (send) View.VISIBLE else View.GONE
        findViewById<View>(R.id.boxDel).visibility = if (send) View.GONE else View.VISIBLE
        findViewById<Button>(R.id.btnMsgTabSend).setBackgroundResource(if (send) R.drawable.bg_purple else R.drawable.bg_card)
        findViewById<Button>(R.id.btnMsgTabDel).setBackgroundResource(if (send) R.drawable.bg_card else R.drawable.bg_purple)
    }

    private fun bindSend() {
        val smEt = findViewById<EditText>(R.id.etSmLink)
        smEt.setText(StoryStore.smLink)
        lbSend = LinkBox(this, smEt, "send")
        for (i in 1..5) findViewById<EditText>(smTextIds[i - 1]).setText(StoryStore.smTextAt(i))
        findViewById<RadioButton>(when (StoryStore.smGender) { "female" -> R.id.rbSmGFemale; "male" -> R.id.rbSmGMale; else -> R.id.rbSmGAll }).isChecked = true
        findViewById<CheckBox>(R.id.cbSmOpen).isChecked = StoryStore.smOpen
        findViewById<CheckBox>(R.id.cbSmName).isChecked = StoryStore.smName
        findViewById<CheckBox>(R.id.cbSmStory).isChecked = StoryStore.smStory
        findViewById<CheckBox>(R.id.cbSmPhoto).isChecked = StoryStore.smPhoto
        findViewById<CheckBox>(R.id.cbSmVideo).isChecked = StoryStore.smVideo
        findViewById<CheckBox>(R.id.cbSmReel).isChecked = StoryStore.smReel
        findViewById<CheckBox>(R.id.cbSmPrivate).isChecked = StoryStore.smPrivate
        findViewById<EditText>(R.id.etSmCount).setText(StoryStore.smCount.toString())
        findViewById<EditText>(R.id.etSmMin).setText(StoryStore.smMin.toString())
        findViewById<EditText>(R.id.etSmMax).setText(StoryStore.smMax.toString())
        findViewById<RadioButton>(when (StoryStore.smSrc) { "likes" -> R.id.rbSmLikes; "comments" -> R.id.rbSmComments; else -> R.id.rbSmBoth }).isChecked = true
        findViewById<TextView>(R.id.tvSmNote).text =
            "Proqram postu açır, bəyənən/şərh yazanların siyahısını toplayır, sonra hər birinin profilinə girib Message düyməsi ilə mesaj yazır. " +
            "Message düyməsi yoxdursa, profilin ⋮ menyusundan Send message seçilir. Mesajı qəbul etməyən profillər və ərəb/fars/rus/erməni yazılı profillər keçilir. Eyni nəfərə ikinci dəfə yazılmır."
        findViewById<Button>(R.id.btnMsgTabSend).setOnClickListener { msgTab(true) }
        findViewById<Button>(R.id.btnMsgTabDel).setOnClickListener { msgTab(false) }
        msgTab(true)
        findViewById<Button>(R.id.btnSmStart).setOnClickListener { smStartPressed() }
        findViewById<Button>(R.id.btnSmStop).setOnClickListener { stopPressed() }
        findViewById<Button>(R.id.btnSmPause).setOnClickListener { service()?.pause() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnSmResume).setOnClickListener { service()?.resume() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnSmDiag).setOnClickListener { saveSmFields(); exportDiag("mesaj_gonder", 11) }
        findViewById<Button>(R.id.btnSmClear).setOnClickListener {
            android.app.AlertDialog.Builder(this)
                .setTitle("Siyahı təmizlənsin?")
                .setMessage("${StoryStore.smSentCount()} nəfərə yazıldığı yadda saxlanılıb. Təmizləsəniz, onlara yenidən mesaj göndərilə bilər.")
                .setNegativeButton("Ləğv et", null)
                .setPositiveButton("Təmizlə") { _, _ -> StoryStore.smClear(); toast("Təmizləndi") }
                .show()
        }
    }

    private val smTextIds = intArrayOf(R.id.etSmText1, R.id.etSmText2, R.id.etSmText3, R.id.etSmText4, R.id.etSmText5)

    private fun saveSmFields() {
        StoryStore.smLink = lbSend.links().firstOrNull() ?: ""
        for (i in 1..5) StoryStore.setSmTextAt(i, findViewById<EditText>(smTextIds[i - 1]).text.toString())
        StoryStore.smGender = when (findViewById<RadioGroup>(R.id.rgSmGender).checkedRadioButtonId) {
            R.id.rbSmGFemale -> "female"; R.id.rbSmGMale -> "male"; else -> "all"
        }
        StoryStore.smOpen = findViewById<CheckBox>(R.id.cbSmOpen).isChecked
        StoryStore.smName = findViewById<CheckBox>(R.id.cbSmName).isChecked
        StoryStore.smStory = findViewById<CheckBox>(R.id.cbSmStory).isChecked
        StoryStore.smPhoto = findViewById<CheckBox>(R.id.cbSmPhoto).isChecked
        StoryStore.smVideo = findViewById<CheckBox>(R.id.cbSmVideo).isChecked
        StoryStore.smReel = findViewById<CheckBox>(R.id.cbSmReel).isChecked
        StoryStore.smPrivate = findViewById<CheckBox>(R.id.cbSmPrivate).isChecked
        StoryStore.smCount = intOf(findViewById(R.id.etSmCount), 30).coerceAtLeast(1)
        val mn = intOf(findViewById(R.id.etSmMin), 25).coerceAtLeast(10)
        StoryStore.smMin = mn
        StoryStore.smMax = maxOf(mn, intOf(findViewById(R.id.etSmMax), 60))
        StoryStore.smSrc = when (findViewById<RadioGroup>(R.id.rgSmSrc).checkedRadioButtonId) {
            R.id.rbSmLikes -> "likes"; R.id.rbSmComments -> "comments"; else -> "both"
        }
    }

    private fun smStartPressed() {
        if (!accessibilityOn()) {
            toast("Əvvəlcə Giriş xidmətini aktiv edin")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val s = service()
        if (s == null) { toast("Xidmət hələ qoşulmayıb, bir neçə saniyə sonra yenidən basın"); return }
        if (Store.state == "paused") { s.resume(); return }
        if (Store.state == "running") { toast("Artıq işləyir"); return }
        saveSmFields()
        val links = lbSend.links()
        if (links.isEmpty()) { toast("Əvvəlcə post linkini yapışdırın"); return }
        if (links.any { s.parsePostPath(it) == null }) { toast("Bir link tanınmadı. Nümunə: instagram.com/p/XXXXXXX/"); return }
        if (StoryStore.smMessages().isEmpty()) { toast("Ən azı bir mesaj şablonu yazın"); return }
        if (!StoryStore.smOpen && !StoryStore.smPrivate) { toast("Açıq və ya qapalı profildən ən azı birini seçin"); return }
        android.app.AlertDialog.Builder(this)
            .setTitle("Mesajlar göndərilsin?")
            .setMessage("${links.size} link üzrə hər biri üçün ən çox ${StoryStore.smCount} nəfərə şəxsi mesaj göndəriləcək. Instagram kütləvi mesajları məhdudlaşdıra bilər, gözləmə vaxtını az qoymayın.")
            .setNegativeButton("Ləğv et", null)
            .setPositiveButton("Göndər") { _, _ ->
                service()?.withAccount {
                    val sv = service()
                    val err = sv?.startLinks(links) { l -> StoryStore.smLink = l; sv.startSend() }
                    if (err != null) toast(err)
                }
            }
            .show()
    }

    // ================= MESAJ SİL =================
    private fun bindDm() {
        findViewById<EditText>(R.id.etDmCount).setText(StoryStore.dmCount.toString())
        findViewById<EditText>(R.id.etDmMin).setText(StoryStore.dmMin.toString())
        findViewById<EditText>(R.id.etDmMax).setText(StoryStore.dmMax.toString())
        findViewById<EditText>(R.id.etDmKeep).setText(StoryStore.dmKeep)
        findViewById<Button>(R.id.btnDStart).setOnClickListener { dmStartPressed() }
        findViewById<Button>(R.id.btnDStop).setOnClickListener { stopPressed() }
        findViewById<Button>(R.id.btnDPause).setOnClickListener { service()?.pause() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnDResume).setOnClickListener { service()?.resume() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnDDiag).setOnClickListener { saveDmFields(); exportDiag("mesaj", 8) }
    }

    private fun saveDmFields() {
        StoryStore.dmCount = intOf(findViewById(R.id.etDmCount), 20).coerceAtLeast(0)
        val mn = intOf(findViewById(R.id.etDmMin), 5).coerceAtLeast(2)
        StoryStore.dmMin = mn
        StoryStore.dmMax = maxOf(mn, intOf(findViewById(R.id.etDmMax), 12))
        StoryStore.dmKeep = findViewById<EditText>(R.id.etDmKeep).text.toString().trim()
    }

    private fun dmStartPressed() {
        if (!accessibilityOn()) {
            toast("Əvvəlcə Giriş xidmətini aktiv edin")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val s = service()
        if (s == null) { toast("Xidmət hələ qoşulmayıb, bir neçə saniyə sonra yenidən basın"); return }
        if (Store.state == "paused") { s.resume(); return }
        if (Store.state == "running") { toast("Artıq işləyir"); return }
        saveDmFields()
        val n = if (StoryStore.dmCount > 0) "${StoryStore.dmCount} söhbət" else "BÜTÜN söhbətlər"
        android.app.AlertDialog.Builder(this)
            .setTitle("Mesajlar silinsin?")
            .setMessage("$n gələn qutunuzdan silinəcək. Bu geri qaytarılmır.")
            .setNegativeButton("Ləğv et", null)
            .setPositiveButton("Sil") { _, _ ->
                service()?.withAccount { val err = service()?.startDm(); if (err != null) toast(err) }
            }
            .show()
    }

    // ================= UNFOLLOW =================
    private fun bindUnf() {
        findViewById<EditText>(R.id.etUfCount).setText(StoryStore.ufCount.toString())
        findViewById<EditText>(R.id.etUfMin).setText(StoryStore.ufMin.toString())
        findViewById<EditText>(R.id.etUfMax).setText(StoryStore.ufMax.toString())
        findViewById<Button>(R.id.btnUStart).setOnClickListener { unfStartPressed() }
        findViewById<Button>(R.id.btnUStop).setOnClickListener { stopPressed() }
        findViewById<Button>(R.id.btnUPause).setOnClickListener { service()?.pause() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnUResume).setOnClickListener { service()?.resume() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnUDiag).setOnClickListener { saveUnfFields(); exportDiag("unfollow", 7) }
    }

    private fun saveUnfFields() {
        StoryStore.ufCount = intOf(findViewById(R.id.etUfCount), 20).coerceAtLeast(0)
        val mn = intOf(findViewById(R.id.etUfMin), 10).coerceAtLeast(3)
        StoryStore.ufMin = mn
        StoryStore.ufMax = maxOf(mn, intOf(findViewById(R.id.etUfMax), 25))
    }

    private fun unfStartPressed() {
        if (!accessibilityOn()) {
            toast("Əvvəlcə Giriş xidmətini aktiv edin")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val s = service()
        if (s == null) { toast("Xidmət hələ qoşulmayıb, bir neçə saniyə sonra yenidən basın"); return }
        if (Store.state == "paused") { s.resume(); return }
        if (Store.state == "running") { toast("Artıq işləyir"); return }
        saveUnfFields()
        s.withAccount {
            val err = s.startUnfollow()
            if (err != null) toast(err)
        }
    }

    // ================= QEYD =================
    private fun bindRec() {
        findViewById<Button>(R.id.btnRStart).setOnClickListener {
            if (!accessibilityOn()) {
                toast("Əvvəlcə Giriş xidmətini aktiv edin")
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return@setOnClickListener
            }
            if (Store.state != "idle") { toast("Əvvəlcə işləyən bölməni dayandırın"); return@setOnClickListener }
            Recorder.start()
            toast("Qeyd başladı. İndi Instagram-a keçib funksiyaları gəzin")
        }
        findViewById<Button>(R.id.btnRStop).setOnClickListener { Recorder.stop(); toast("Qeyd dayandı") }
        findViewById<Button>(R.id.btnRSave).setOnClickListener {
            if (Recorder.screensNew == 0) { toast("Qeyd olunmuş ekran yoxdur"); return@setOnClickListener }
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
            i.addCategory(Intent.CATEGORY_OPENABLE)
            i.type = "text/plain"
            i.putExtra(Intent.EXTRA_TITLE, "qeyd_${stamp()}.txt")
            startActivityForResult(i, 6)
        }
        findViewById<Button>(R.id.btnRClear).setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage("Qeyd olunmuş hər şey silinsin?")
                .setPositiveButton("Bəli") { _, _ -> Recorder.clear() }
                .setNegativeButton("Xeyr", null)
                .show()
        }
    }

    // ================= LIKE =================
    private fun bindLike() {
        val link = findViewById<EditText>(R.id.etLPost)
        val rg = findViewById<RadioGroup>(R.id.rgLSrc)
        link.setText(StoryStore.lkLink)
        lbLike = LinkBox(this, link, "like")
        rg.check(when (StoryStore.lkSrc) { "comments" -> R.id.rbLComments; "both" -> R.id.rbLBoth; "feed" -> R.id.rbLFeed; else -> R.id.rbLLikers })
        findViewById<CheckBox>(R.id.cbLPosts).isChecked = StoryStore.lkPosts
        findViewById<CheckBox>(R.id.cbLStories).isChecked = StoryStore.lkStories
        findViewById<CheckBox>(R.id.cbLPhoto).isChecked = StoryStore.lkPhoto
        findViewById<CheckBox>(R.id.cbLVideo).isChecked = StoryStore.lkVideo
        findViewById<CheckBox>(R.id.cbLReel).isChecked = StoryStore.lkReel
        findViewById<EditText>(R.id.etLStoryLikes).setText(StoryStore.lkStoryLikes.toString())
        findViewById<EditText>(R.id.etLWatch).setText(StoryStore.lkWatch.toString())
        findViewById<EditText>(R.id.etLMax).setText(StoryStore.lkMax.toString())
        findViewById<EditText>(R.id.etLMin).setText(StoryStore.lkMin.toString())
        findViewById<EditText>(R.id.etLMaxD).setText(StoryStore.lkMaxD.toString())
        findViewById<Button>(R.id.btnLStart).setOnClickListener { likeStartPressed() }
        findViewById<Button>(R.id.btnLStop).setOnClickListener { stopPressed() }
        findViewById<Button>(R.id.btnLPause).setOnClickListener { service()?.pause() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnLResume).setOnClickListener { service()?.resume() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnLDiag).setOnClickListener { saveLikeFields(); exportDiag("story", 4) }
        findViewById<Button>(R.id.btnLClear).setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage("İşlənmiş istifadəçilərin yaddaşı silinsin? (Bunlardan sonra eyni adamlar yenidən işlənə bilər)")
                .setPositiveButton("Bəli") { _, _ -> StoryStore.clearLike() }
                .setNegativeButton("Xeyr", null)
                .show()
        }
    }

    private fun saveLikeFields() {
        StoryStore.lkLink = findViewById<EditText>(R.id.etLPost).text.toString().trim()
        StoryStore.lkSrc = when (findViewById<RadioGroup>(R.id.rgLSrc).checkedRadioButtonId) {
            R.id.rbLComments -> "comments"; R.id.rbLBoth -> "both"; R.id.rbLFeed -> "feed"; else -> "likers"
        }
        StoryStore.lkPosts = findViewById<CheckBox>(R.id.cbLPosts).isChecked
        StoryStore.lkStories = findViewById<CheckBox>(R.id.cbLStories).isChecked
        StoryStore.lkPhoto = findViewById<CheckBox>(R.id.cbLPhoto).isChecked
        StoryStore.lkVideo = findViewById<CheckBox>(R.id.cbLVideo).isChecked
        StoryStore.lkReel = findViewById<CheckBox>(R.id.cbLReel).isChecked
        StoryStore.lkStoryLikes = intOf(findViewById(R.id.etLStoryLikes), 2).coerceIn(0, 100)
        StoryStore.lkWatch = intOf(findViewById(R.id.etLWatch), 4).coerceIn(1, 60)
        StoryStore.lkMax = intOf(findViewById(R.id.etLMax), 20).coerceAtLeast(0)
        val mn = intOf(findViewById(R.id.etLMin), 20).coerceAtLeast(2)
        StoryStore.lkMin = mn
        StoryStore.lkMaxD = maxOf(mn, intOf(findViewById(R.id.etLMaxD), 40))
    }

    private fun likeStartPressed() {
        if (!accessibilityOn()) {
            toast("Əvvəlcə Giriş xidmətini aktiv edin")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val s = service()
        if (s == null) { toast("Xidmət hələ qoşulmayıb, bir neçə saniyə sonra yenidən basın"); return }
        if (Store.state == "paused") { s.resume(); return }
        if (Store.state == "running") { toast("Artıq işləyir"); return }
        saveLikeFields()
        if (!StoryStore.lkPhoto && !StoryStore.lkVideo && !StoryStore.lkReel) { toast("Foto, video və ya reels-dən ən azı birini seçin"); return }
        if (StoryStore.lkSrc != "feed" && !StoryStore.lkPosts && !StoryStore.lkStories) { toast("Ən azı post və ya stori seçin"); return }
        if (StoryStore.lkSrc != "feed" && StoryStore.lkLink.isEmpty()) { toast("Əvvəlcə post linkini yapışdırın"); return }
        s.withAccount {
            val links = lbLike.links()
            val err = if (StoryStore.lkSrc != "feed" && links.size > 1) s.startLinks(links) { l -> StoryStore.lkLink = l; s.startLikes() }
            else s.startLikes()
            if (err != null) toast(err)
        }
    }

    // ================= FOLLOW =================
    private fun bindFollow() {
        tvStatus = findViewById(R.id.tvStatus)
        tvTotal = findViewById(R.id.tvTotal)
        tvDone = findViewById(R.id.tvDone)
        tvLeft = findViewById(R.id.tvLeft)
        tvOk = findViewById(R.id.tvOk)
        tvFail = findViewById(R.id.tvFail)
        tvLast = findViewById(R.id.tvLast)

        adapter = ProfileAdapter()
        findViewById<ListView>(R.id.list).adapter = adapter

        findViewById<Button>(R.id.btnStart).setOnClickListener { startPressed() }
        findViewById<Button>(R.id.btnStop).setOnClickListener { stopPressed() }
        findViewById<Button>(R.id.btnPause).setOnClickListener { service()?.pause() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnResume).setOnClickListener { service()?.resume() ?: toast("Xidmət işləmir") }

        val et = findViewById<EditText>(R.id.etPost)
        et.setText(Store.lastLink)
        lbFollow = LinkBox(this, et, "follow")
        val rg = findViewById<RadioGroup>(R.id.rgGender)
        rg.check(when (Store.gender) { "female" -> R.id.rbFemale; "male" -> R.id.rbMale; else -> R.id.rbAll })
        val note = findViewById<TextView>(R.id.tvGenderNote)
        note.visibility = if (Store.gender == "all") View.GONE else View.VISIBLE
        rg.setOnCheckedChangeListener { _, id ->
            Store.gender = when (id) { R.id.rbFemale -> "female"; R.id.rbMale -> "male"; else -> "all" }
            note.visibility = if (Store.gender == "all") View.GONE else View.VISIBLE
        }
        val rgName = findViewById<RadioGroup>(R.id.rgNameMode)
        rgName.check(if (Store.nameMode == "names") R.id.rbNameOnly else R.id.rbNameAll)
        rgName.setOnCheckedChangeListener { _, id -> Store.nameMode = if (id == R.id.rbNameOnly) "names" else "all" }
        val rgSrc = findViewById<RadioGroup>(R.id.rgPostSrc)
        rgSrc.check(when (Store.postSource) { "comments" -> R.id.rbFComments; "both" -> R.id.rbFBoth; else -> R.id.rbFLikers })
        rgSrc.setOnCheckedChangeListener { _, id ->
            Store.postSource = when (id) { R.id.rbFComments -> "comments"; R.id.rbFBoth -> "both"; else -> "likers" }
        }
        val cbOpen = findViewById<CheckBox>(R.id.cbOpen)
        val cbPriv = findViewById<CheckBox>(R.id.cbPrivate)
        cbOpen.isChecked = Store.allowOpen
        cbPriv.isChecked = Store.allowPrivate
        cbOpen.setOnCheckedChangeListener { b, on ->
            if (!on && !cbPriv.isChecked) { b.isChecked = true; toast("Ən azı biri seçilməlidir") } else Store.allowOpen = on
        }
        cbPriv.setOnCheckedChangeListener { b, on ->
            if (!on && !cbOpen.isChecked) { b.isChecked = true; toast("Ən azı biri seçilməlidir") } else Store.allowPrivate = on
        }
        for ((id, get, set) in listOf(
            Triple(R.id.cbFEngStory, { Store.fEngStory }, { v: Boolean -> Store.fEngStory = v }),
            Triple(R.id.cbFEngPhoto, { Store.fEngPhoto }, { v: Boolean -> Store.fEngPhoto = v }),
            Triple(R.id.cbFEngVideo, { Store.fEngVideo }, { v: Boolean -> Store.fEngVideo = v }),
            Triple(R.id.cbFEngReel, { Store.fEngReel }, { v: Boolean -> Store.fEngReel = v })
        )) {
            val c = findViewById<CheckBox>(id)
            c.isChecked = get()
            c.setOnCheckedChangeListener { _, on -> set(on) }
        }
        findViewById<Button>(R.id.btnSettings).setOnClickListener { showSettings() }
        findViewById<Button>(R.id.btnExport).setOnClickListener { exportFile() }
        findViewById<Button>(R.id.btnClear).setOnClickListener { clearMenu() }
        findViewById<Button>(R.id.btnDiag).setOnClickListener { exportDiag("follow", 3) }
    }

    private fun startPressed() {
        if (!accessibilityOn()) {
            toast("Əvvəlcə Giriş xidmətini aktiv edin")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val s = service()
        if (s == null) { toast("Xidmət hələ qoşulmayıb, bir neçə saniyə sonra yenidən basın"); return }
        if (Store.state == "paused") { s.resume(); return }
        if (Store.state == "running") { toast("Artıq işləyir"); return }
        if (Feat.locked("follow")) { toast("Follow məhdudiyyət səbəbilə kilidlidir (qalan ${Feat.leftText("follow")}). Bildiriş qutusundan aça bilərsiniz"); return }

        val links = lbFollow.links()
        Store.lastLink = links.firstOrNull() ?: ""
        if (links.isEmpty()) { toast("Əvvəlcə post linkini yapışdırın"); return }
        s.withAccount {
            val err = s.startLinks(links) { l -> if (s.startFromPost(l)) null else "Link tanınmadı. Nümunə: instagram.com/p/XXXXXXX/" }
            if (err != null) toast(err)
        }
    }

    // ================= STORİ =================
    private fun bindStory() {
        tvSStatus = findViewById(R.id.tvSStatus)
        tvSUsers = findViewById(R.id.tvSUsers)
        tvSSeen = findViewById(R.id.tvSSeen)
        tvSLikes = findViewById(R.id.tvSLikes)
        tvSComments = findViewById(R.id.tvSComments)
        tvSFail = findViewById(R.id.tvSFail)
        rgSource = findViewById(R.id.rgSource)
        etCompetitor = findViewById(R.id.etCompetitor)
        etStoryPost = findViewById(R.id.etStoryPost)
        llCommentOpts = findViewById(R.id.llCommentOpts)
        cbCLike = findViewById(R.id.cbCLike)
        etCLikes = findViewById(R.id.etCLikes)
        cbCStories = findViewById(R.id.cbCStories)
        cbLike = findViewById(R.id.cbLike)
        etLikes = findViewById(R.id.etLikes)
        cbComment = findViewById(R.id.cbComment)
        etComments = findViewById(R.id.etComments)
        etCommentsPer = findViewById(R.id.etCommentsPer)
        etMaxUsers = findViewById(R.id.etMaxUsers)
        etWatch = findViewById(R.id.etWatch)
        etDelayMin = findViewById(R.id.etDelayMin)
        etDelayMax = findViewById(R.id.etDelayMax)
        etMaxComments = findViewById(R.id.etMaxComments)

        storyAdapter = StoryAdapter()
        findViewById<ListView>(R.id.lvStory).adapter = storyAdapter

        rgSource.check(
            when (StoryStore.source) {
                "competitor" -> R.id.rbSrcCompetitor
                "post" -> R.id.rbSrcPost
                "comments" -> R.id.rbSrcComments
                else -> R.id.rbSrcFollowing
            }
        )
        etCompetitor.setText(StoryStore.competitor)
        etStoryPost.setText(StoryStore.postLink)
        lbStory = LinkBox(this, etStoryPost, "story")
        cbCLike.isChecked = StoryStore.likeComments
        etCLikes.setText(StoryStore.commentLikesMax.toString())
        cbCStories.isChecked = StoryStore.storiesAfter
        cbLike.isChecked = StoryStore.doLike
        etLikes.setText(StoryStore.likesPer.toString())
        cbComment.isChecked = StoryStore.doComment
        etComments.setText(StoryStore.comments)
        etCommentsPer.setText(StoryStore.commentsPer.toString())
        etMaxUsers.setText(StoryStore.maxUsers.toString())
        etWatch.setText(StoryStore.watchSec.toString())
        etDelayMin.setText(StoryStore.minDelay.toString())
        etDelayMax.setText(StoryStore.maxDelay.toString())
        etMaxComments.setText(StoryStore.maxCommentsRun.toString())

        updateSourceFields()
        rgSource.setOnCheckedChangeListener { _, _ -> updateSourceFields() }

        findViewById<Button>(R.id.btnSStart).setOnClickListener { storyStartPressed() }
        findViewById<Button>(R.id.btnSStop).setOnClickListener { stopPressed() }
        findViewById<Button>(R.id.btnSPause).setOnClickListener { service()?.pause() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnSResume).setOnClickListener { service()?.resume() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnSExport).setOnClickListener { exportStories() }
        findViewById<Button>(R.id.btnSClear).setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage("Stori siyahısı və nəticələri silinsin?")
                .setPositiveButton("Bəli") { _, _ -> StoryStore.clear() }
                .setNegativeButton("Xeyr", null)
                .show()
        }
        findViewById<Button>(R.id.btnSDiag).setOnClickListener { saveStoryFields(); exportDiag("story", 4) }
    }

    private fun updateSourceFields() {
        etCompetitor.visibility = if (rgSource.checkedRadioButtonId == R.id.rbSrcCompetitor) View.VISIBLE else View.GONE
        val sid = rgSource.checkedRadioButtonId
        lbStory.setVisible(if (sid == R.id.rbSrcPost || sid == R.id.rbSrcComments) View.VISIBLE else View.GONE)
        llCommentOpts.visibility = if (sid == R.id.rbSrcComments) View.VISIBLE else View.GONE
    }

    private fun intOf(e: EditText, d: Int): Int = e.text.toString().trim().toIntOrNull() ?: d

    private fun saveStoryFields() {
        StoryStore.source = when (rgSource.checkedRadioButtonId) {
            R.id.rbSrcCompetitor -> "competitor"
            R.id.rbSrcPost -> "post"
            R.id.rbSrcComments -> "comments"
            else -> "following"
        }
        StoryStore.competitor = etCompetitor.text.toString().trim()
        StoryStore.postLink = etStoryPost.text.toString().trim()
        StoryStore.likeComments = cbCLike.isChecked
        StoryStore.commentLikesMax = intOf(etCLikes, 30).coerceAtLeast(1)
        StoryStore.storiesAfter = cbCStories.isChecked
        StoryStore.doLike = cbLike.isChecked
        StoryStore.likesPer = intOf(etLikes, 2).coerceIn(0, 100)
        StoryStore.doComment = cbComment.isChecked
        StoryStore.comments = etComments.text.toString()
        StoryStore.commentsPer = intOf(etCommentsPer, 1).coerceIn(0, 20)
        StoryStore.maxUsers = intOf(etMaxUsers, 20).coerceAtLeast(0)
        StoryStore.watchSec = intOf(etWatch, 4).coerceIn(1, 60)
        val mn = intOf(etDelayMin, 5).coerceAtLeast(2)
        StoryStore.minDelay = mn
        StoryStore.maxDelay = maxOf(mn, intOf(etDelayMax, 12))
        StoryStore.maxCommentsRun = intOf(etMaxComments, 15).coerceAtLeast(0)
    }

    private fun storyStartPressed() {
        if (!accessibilityOn()) {
            toast("Əvvəlcə Giriş xidmətini aktiv edin")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val s = service()
        if (s == null) { toast("Xidmət hələ qoşulmayıb, bir neçə saniyə sonra yenidən basın"); return }
        if (Store.state == "paused") { s.resume(); return }
        if (Store.state == "running") { toast("Artıq işləyir"); return }
        saveStoryFields()
        s.withAccount {
            val usesLink = StoryStore.source == "post" || StoryStore.source == "comments"
            val links = lbStory.links()
            val err = if (usesLink && links.size > 1) s.startLinks(links) { l -> StoryStore.postLink = l; s.startStories() }
            else s.startStories()
            if (err != null) toast(err)
        }
    }

    // ================= ümumi =================
    override fun onResume() {
        super.onResume()
        h.post(tick)
    }

    override fun onPause() {
        super.onPause()
        h.removeCallbacks(tick)
        saveStoryFields()
        saveLikeFields()
        saveUnfFields()
        saveDmFields()
        saveSmFields()
        saveWdFields()
    }

    private fun service(): FollowService? = FollowService.instance

    private fun stopPressed() {
        val s = service()
        if (s == null) { toast("Xidmət işləmir"); return }
        s.stopAll()
        StoryStore.save()
    }

    internal fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun accessibilityOn(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabled.contains("$packageName/${FollowService::class.java.name}") ||
            enabled.contains("$packageName/.FollowService")
    }

    private fun refresh() {
        banner.visibility = if (accessibilityOn()) View.GONE else View.VISIBLE

        var st = Store.statusText
        if (Store.state == "running" && Store.nextAt > 0) {
            val sec = ((Store.nextAt - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
            st += " · ${sec} san"
        }

        // follow
        tvTotal.text = "${Store.total}\nÜmumi"
        tvDone.text = "${Store.processed}\nİşlənmiş"
        tvLeft.text = "${Store.left}\nQalan"
        tvOk.text = "${Store.okCount}\nUğurlu"
        tvFail.text = "${Store.failCount}\nUğursuz"
        var fs = "$st   (bu gün: ${Store.dailyCount()}/${Store.dailyLimit})"
        val sk = Store.profiles.count { it.status == Store.SKIP }
        if (sk > 0) fs += "  · keçilən: $sk"
        tvStatus.text = if (Store.mode == "follow" || Store.state == "idle") fs else "Stori bölməsi işləyir"
        tvLast.text = if (Store.last.isNotEmpty()) "Sonuncu işlənmiş: @${Store.last}" else ""
        if (shownVersion != Store.version) {
            shownVersion = Store.version
            adapter.notifyDataSetChanged()
        }

        // unfollow
        findViewById<TextView>(R.id.tvUStatus).text = if (Store.mode == "unfollow" || Store.state == "idle") st else "Başqa bölmə işləyir"
        findViewById<TextView>(R.id.tvUDone).text = "${StoryStore.ufDone}/${StoryStore.ufCount}\nÇıxarılan"
        findViewById<TextView>(R.id.tvUFail).text = "${StoryStore.ufFail}\nProblem"

        refreshAccounts()

        // qapalı sorğular
        findViewById<TextView>(R.id.tvWdInfo).text =
            "Gözləyən: ${Requests.count('P')} · qəbul edən: ${Requests.count('A')} · geri çəkilən: ${Requests.count('W')} · bu gün göndərilən: ${Requests.todayAdded()}"
        findViewById<TextView>(R.id.tvWdStatus).text =
            if (Store.mode == "withdraw" || Store.state == "idle") "$st\nGeri çəkildi: ${Requests.wdDone}, qəbul edib: ${Requests.wdAccepted}, problem: ${Requests.wdFail}" else "Başqa bölmə işləyir"
        refreshWdList()

        // əsas ekran və hesabat
        val acc = accessibilityOn()
        findViewById<TextView>(R.id.tvHomeMsg).text =
            if (acc) "Giriş xidməti aktivdir. Bölməni seçib başlaya bilərsiniz." else "Giriş xidməti söndürülüb. Parametrlər bölməsindən aktiv edin."
        findViewById<TextView>(R.id.tvHomeFollow).text = "${Store.okCount}"
        findViewById<TextView>(R.id.tvHomeLike).text = "${StoryStore.likedTotal + StoryStore.lkPostLiked + StoryStore.lkStoryLiked}"
        findViewById<TextView>(R.id.tvHomeState).text = when (Store.state) { "running" -> "İşləyir"; "paused" -> "Fasilə"; else -> "Hazır" }
        findViewById<TextView>(R.id.tvSetAcc).text =
            "Giriş xidməti: ${if (acc) "aktiv ✔" else "söndürülüb ✖"}\nİndiki vəziyyət: ${Store.statusText}"
        findViewById<TextView>(R.id.tvReport).text =
            "FOLLOW\nUğurlu: ${Store.okCount}, uğursuz: ${Store.failCount}, bu gün: ${Store.dailyCount()}\n\n" +
            "STORİ\nİstifadəçi: ${StoryStore.users}, baxılan: ${StoryStore.seenTotal}, bəyənmə: ${StoryStore.likedTotal}, şərh: ${StoryStore.commentedTotal}\n\n" +
            "LIKE\nİstifadəçi: ${StoryStore.lkUsers}, post bəyənmə: ${StoryStore.lkPostLiked}, stori bəyənmə: ${StoryStore.lkStoryLiked}/${StoryStore.lkSeen}, problem: ${StoryStore.lkFails}\n\n" +
            "LİMİTLƏR\n${Limits.summary()}\n\n" +
            "HASHTAG\nPost: ${StoryStore.tgPosts}, bəyənmə: ${StoryStore.tgLiked}, şərh: ${StoryStore.cmDone}, şərh bəyənmə: ${StoryStore.tgCmLiked}, " +
            "toplanan ad: ${StoryStore.tgNames}, storisiz keçilən: ${StoryStore.tgNoStory}, sahib stori: ${StoryStore.tgStories}, adamla iş: ${StoryStore.tgPeopleDone}\n\n" +
            "SİYAHI\nAd: ${ListStore.size()}, gözləyən: ${ListStore.pendingCount(ListStore.mask())}, işlənən adam: ${ListStore.sPeople}, follow: ${ListStore.sFol}, stori: ${ListStore.sSt}, post: ${ListStore.sPost}, mesaj: ${ListStore.sMsg}, şərh: ${ListStore.sCm}, toplanan: ${ListStore.sCollected}\n\n" +
            "UNFOLLOW\nÇıxarılan: ${StoryStore.ufDone}, problem: ${StoryStore.ufFail}\n\n" +
            "MESAJ GÖNDƏR\nGöndərilən: ${StoryStore.smDone}, keçilən: ${StoryStore.smSkip}, problem: ${StoryStore.smFail}, ümumi yazılan: ${StoryStore.smSentCount()}\n\n" +
            "MESAJ SİL\nSilinən: ${StoryStore.dmDone}, qorunan: ${StoryStore.dmSkip}, problem: ${StoryStore.dmFail}\n\n" +
            "QEYD\nEkran: ${Recorder.screensNew}, toxunuş: ${Recorder.clicks}, ölçü: ${Recorder.sizeKb} KB"

        // mesaj sil
        findViewById<TextView>(R.id.tvSmStatus).text = if (Store.mode == "send" || StoryStore.smActive || Store.state == "idle") st else "Başqa bölmə işləyir"
        findViewById<TextView>(R.id.tvSmDone).text = "${StoryStore.smDone}/${StoryStore.smCount}\nGöndərilən"
        findViewById<TextView>(R.id.tvSmSkip).text = "${StoryStore.smSkip}\nKeçilən"
        findViewById<TextView>(R.id.tvSmFail).text = "${StoryStore.smFail}\nProblem"
        findViewById<TextView>(R.id.tvDStatus).text = if (Store.mode == "dm" || Store.state == "idle") st else "Başqa bölmə işləyir"
        findViewById<TextView>(R.id.tvDDone).text = "${StoryStore.dmDone}/${StoryStore.dmCount}\nSilinən"
        findViewById<TextView>(R.id.tvDSkip).text = "${StoryStore.dmSkip}\nQorunan"
        findViewById<TextView>(R.id.tvDFail).text = "${StoryStore.dmFail}\nProblem"

        // qeyd
        findViewById<TextView>(R.id.tvRStatus).text =
            (if (Recorder.active) "● QEYD GEDİR" else "Qeyd dayanıb") +
                "\nEkran: ${Recorder.screensNew}, toxunuş: ${Recorder.clicks}, DM ekranı: ${Recorder.dmScreens}, ölçü: ${Recorder.sizeKb} KB"

        // like
        engUi?.refresh()
        listUi?.refresh()
        updateInboxBadge()
        if (::tvTgStatus.isInitialized) {
            tvTgStatus.text = if (Store.mode == "tag" || Store.state == "idle") st else "Başqa bölmə işləyir"
            tvTgStats.text = "Post: ${StoryStore.tgPosts} · bəyənmə: ${StoryStore.tgLiked} · şərh: ${StoryStore.cmDone}/${StoryStore.cmDone + StoryStore.cmFail} · sahib stori: ${StoryStore.tgStories} · şərh bəyənmə: ${StoryStore.tgCmLiked} · toplanan ad: ${StoryStore.tgNames} · storisiz keçilən: ${StoryStore.tgNoStory} · adamla iş: ${StoryStore.tgPeopleDone}"
        }
        findViewById<TextView>(R.id.tvLStatus).text = if (Store.mode == "story" || Store.state == "idle") st else "Follow bölməsi işləyir"
        findViewById<TextView>(R.id.tvLUsers).text = "${StoryStore.lkUsers}\nİstifadəçi"
        findViewById<TextView>(R.id.tvLStories).text = "${StoryStore.lkStoryLiked}/${StoryStore.lkSeen}\nStori bəy./bax."
        findViewById<TextView>(R.id.tvLPosts).text = "${StoryStore.lkPostLiked}\nPost bəyənmə"
        findViewById<TextView>(R.id.tvLFail).text = "${StoryStore.lkFails + StoryStore.actionFails}\nProblem"

        // stori
        tvSStatus.text = if (Store.mode == "story" || Store.state == "idle") st else "Follow bölməsi işləyir"
        tvSUsers.text = "${StoryStore.doneCount}/${StoryStore.users}\nİstifadəçi"
        tvSSeen.text = "${StoryStore.seenTotal}\nBaxılan stori"
        tvSLikes.text = "${StoryStore.likedTotal}\nBəyənmə"
        tvSComments.text = "${StoryStore.commentedTotal}\nŞərh"
        tvSFail.text = "${StoryStore.actionFails + StoryStore.failCount}\nProblem"
        if (shownStoryVersion != StoryStore.version) {
            shownStoryVersion = StoryStore.version
            storyAdapter.notifyDataSetChanged()
        }
    }

    inner class ProfileAdapter :
        ArrayAdapter<Profile>(this@MainActivity, android.R.layout.simple_list_item_1, Store.profiles) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = super.getView(position, convertView, parent) as TextView
            val p = Store.profiles[position]
            v.textSize = 14f
            when (p.status) {
                Store.OK -> { v.text = "✅ @${p.name}"; v.setTextColor(Color.WHITE) }
                Store.FAIL -> { v.text = "❌ @${p.name} — ${p.note}"; v.setTextColor(Color.parseColor("#B79CFF")) }
                Store.SKIP -> { v.text = "➖ @${p.name} — ${p.note}"; v.setTextColor(Color.parseColor("#8A8A99")) }
                else -> { v.text = "⏳ @${p.name}"; v.setTextColor(Color.parseColor("#D0D0DC")) }
            }
            return v
        }
    }

    inner class StoryAdapter :
        ArrayAdapter<StoryStore.Target>(this@MainActivity, android.R.layout.simple_list_item_1, StoryStore.targets) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = super.getView(position, convertView, parent) as TextView
            val t = StoryStore.targets[position]
            v.textSize = 14f
            when (t.status) {
                StoryStore.DONE -> { v.text = "✅ @${t.name} — ${t.note}"; v.setTextColor(Color.WHITE) }
                StoryStore.FAIL -> { v.text = "❌ @${t.name} — ${t.note}"; v.setTextColor(Color.parseColor("#B79CFF")) }
                StoryStore.SKIP -> { v.text = "➖ @${t.name} — ${t.note}"; v.setTextColor(Color.parseColor("#8A8A99")) }
                else -> { v.text = "⏳ @${t.name}"; v.setTextColor(Color.parseColor("#D0D0DC")) }
            }
            return v
        }
    }

    // ================= ixrac və diaqnostika =================
    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())

    private fun exportFile() {
        if (Store.total == 0) { toast("İxrac üçün məlumat yoxdur"); return }
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "text/csv"
        i.putExtra(Intent.EXTRA_TITLE, "follow_natice_${stamp()}.csv")
        startActivityForResult(i, 2)
    }

    private fun exportStories() {
        if (StoryStore.users == 0) { toast("İxrac üçün məlumat yoxdur"); return }
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "text/csv"
        i.putExtra(Intent.EXTRA_TITLE, "stori_natice_${stamp()}.csv")
        startActivityForResult(i, 5)
    }

    private fun exportDiag(section: String, code: Int) {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_TITLE, "diaqnostika_${section}_${stamp()}.txt")
        startActivityForResult(i, code)
    }

    private fun writeTo(uri: android.net.Uri, text: String, bom: Boolean = false) {
        contentResolver.openOutputStream(uri)?.use {
            if (bom) it.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            it.write(text.toByteArray(Charsets.UTF_8))
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        try {
            when (requestCode) {
                3 -> {
                    val sum = "profil=${Store.total}, uğurlu=${Store.okCount}, uğursuz=${Store.failCount}, " +
                        "keçilən=${Store.profiles.count { it.status == Store.SKIP }}, cins=${Store.gender}, " +
                        "açıq=${Store.allowOpen}, qapalı=${Store.allowPrivate}"
                    writeTo(uri, DiagLog.report("follow", Store.statusText, sum))
                    toast("Diaqnostika faylı saxlanıldı")
                }
                14 -> {
                    val sum = "siyahı=${ListStore.size()}, gözləyən=${ListStore.pendingCount(ListStore.mask())}, işlənmiş=${ListStore.doneCount()}, " +
                        "adam=${ListStore.sPeople}, follow=${ListStore.sFol}, stori=${ListStore.sSt}, post=${ListStore.sPost}, mesaj=${ListStore.sMsg}, şərh=${ListStore.sCm}, toplanan=${ListStore.sCollected}"
                    writeTo(uri, DiagLog.report("list", Store.statusText, sum) +
                        "\n\n######## ETKİLEŞİM/TOPLAMA jurnalı ########\n" + DiagLog.report("act", "", "") +
                        "\n\n######## STORİ bölməsinin jurnalı ########\n" + DiagLog.report("story", "", "") +
                        "\n\n######## FOLLOW jurnalı ########\n" + DiagLog.report("follow", "", "") +
                        "\n\n######## MESAJ jurnalı ########\n" + DiagLog.report("send", "", ""))
                    toast("Diaqnostika faylı saxlanıldı")
                }
                15 -> {
                    writeTo(uri, ListStore.csv(), true)
                    toast("Siyahı ixrac edildi (Excel-də açılır)")
                }
                13 -> {
                    val sum = "seans=${EngageStore.sessMin} dəq, fəaliyyət=${EngageStore.sActs}, bəyənmə=${EngageStore.sLikes}, şərh=${EngageStore.sCm}, " +
                        "follow=${EngageStore.sFol}, stori=${EngageStore.sSt}, link=${EngageStore.sLinks}, adam=${EngageStore.sPeople}, xəta=${EngageStore.sFails}, " +
                        "növbə: adam=${EngageStore.poolSize()} follow=${EngageStore.folSize()} link=${EngageStore.linksLeft()}"
                    writeTo(uri, DiagLog.report("act", Store.statusText, sum) +
                        "\n\n######## STORİ bölməsinin jurnalı (adamlarla iş) ########\n" + DiagLog.report("story", "", "") +
                        "\n\n######## FOLLOW bölməsinin jurnalı ########\n" + DiagLog.report("follow", "", ""))
                    toast("Diaqnostika faylı saxlanıldı")
                }
                12 -> {
                    val sum = "mətn=${StoryStore.tgText}, post=${StoryStore.tgPosts}, bəyənmə=${StoryStore.tgLiked}, " +
                        "şərh=${StoryStore.cmDone}/${StoryStore.cmFail}, stori=${StoryStore.tgStories}, toplanan ad=${StoryStore.tgNames}"
                    writeTo(uri, DiagLog.report("tag", Store.statusText, sum))
                    toast("Diaqnostika faylı saxlanıldı")
                }
                11 -> {
                    val sum = "göndərilən=${StoryStore.smDone}, keçilən=${StoryStore.smSkip}, problem=${StoryStore.smFail}, say=${StoryStore.smCount}, " +
                        "mənbə=${StoryStore.smSrc}, gecikmə=${StoryStore.smMin}-${StoryStore.smMax}, yadda=${StoryStore.smSentCount()}"
                    writeTo(uri, DiagLog.report("send", Store.statusText, sum))
                    toast("Diaqnostika faylı saxlanıldı")
                }
                10 -> {
                    val sum = "seçilmiş hesab var=${Accounts.selected.isNotEmpty()}, hesab sayı=${Accounts.list().size}"
                    writeTo(uri, DiagLog.report("account", Store.statusText, sum))
                    toast("Diaqnostika faylı saxlanıldı")
                }
                9 -> {
                    val sum = "geri çəkilən=${Requests.wdDone}, qəbul edən=${Requests.wdAccepted}, problem=${Requests.wdFail}, gözləyən=${Requests.count('P')}"
                    writeTo(uri, DiagLog.report("withdraw", Store.statusText, sum))
                    toast("Diaqnostika faylı saxlanıldı")
                }
                8 -> {
                    val sum = "silinən=${StoryStore.dmDone}, qorunan=${StoryStore.dmSkip}, problem=${StoryStore.dmFail}, say=${StoryStore.dmCount}, " +
                        "gecikmə=${StoryStore.dmMin}-${StoryStore.dmMax}"
                    writeTo(uri, DiagLog.report("dm", Store.statusText, sum))
                    toast("Diaqnostika faylı saxlanıldı")
                }
                7 -> {
                    val sum = "çıxarılan=${StoryStore.ufDone}, problem=${StoryStore.ufFail}, say=${StoryStore.ufCount}, " +
                        "gecikmə=${StoryStore.ufMin}-${StoryStore.ufMax}"
                    writeTo(uri, DiagLog.report("unfollow", Store.statusText, sum))
                    toast("Diaqnostika faylı saxlanıldı")
                }
                6 -> {
                    writeTo(uri, Recorder.report())
                    toast("Qeyd faylı saxlanıldı")
                }
                4 -> {
                    val sum = "mənbə=${StoryStore.source}, istifadəçi=${StoryStore.users}, " +
                        "baxılan=${StoryStore.seenTotal}, bəyənmə=${StoryStore.likedTotal}, " +
                        "şərh=${StoryStore.commentedTotal}, problem=${StoryStore.actionFails}, " +
                        "şərhbəyənmə=${StoryStore.commentLikesOk}/${StoryStore.commentLikesTried}, " +
                        "hashtag: post=${StoryStore.tgPosts}, bəyənmə=${StoryStore.tgLiked}, şərh=${StoryStore.cmDone}, " +
                        "şərhbəyənmə=${StoryStore.tgCmLiked}, ad=${StoryStore.tgNames}, storisiz=${StoryStore.tgNoStory}, " +
                        "sahibstori=${StoryStore.tgStories}, adamlaiş=${StoryStore.tgPeopleDone}"
                    writeTo(uri, DiagLog.report("story", Store.statusText, sum))
                    toast("Diaqnostika faylı saxlanıldı")
                }
                2 -> {
                    val sb = StringBuilder("istifadəçi,status,qeyd\n")
                    for (p in Store.profiles) {
                        val s = when (p.status) {
                            Store.OK -> "uğurlu"
                            Store.FAIL -> "uğursuz"
                            Store.SKIP -> "keçildi"
                            else -> "gözləyir"
                        }
                        sb.append(p.name).append(',').append(s).append(',')
                            .append('"').append(p.note.replace("\"", "\"\"")).append("\"\n")
                    }
                    writeTo(uri, sb.toString(), true)
                    toast("Nəticələr ixrac edildi (Excel-də açılır)")
                }
                5 -> {
                    val sb = StringBuilder("istifadəçi,status,baxılan,bəyənmə,şərh,qeyd\n")
                    for (t in StoryStore.targets) {
                        val s = when (t.status) {
                            StoryStore.DONE -> "baxıldı"
                            StoryStore.FAIL -> "uğursuz"
                            StoryStore.SKIP -> "keçildi"
                            else -> "gözləyir"
                        }
                        sb.append(t.name).append(',').append(s).append(',')
                            .append(t.seen).append(',').append(t.liked).append(',').append(t.commented).append(',')
                            .append('"').append(t.note.replace("\"", "\"\"")).append("\"\n")
                    }
                    writeTo(uri, sb.toString(), true)
                    toast("Stori nəticələri ixrac edildi (Excel-də açılır)")
                }
            }
        } catch (e: Exception) {
            toast("Fayl yazılmadı: ${e.message}")
        }
    }

    private fun clearMenu() {
        AlertDialog.Builder(this)
            .setTitle("Təmizlə")
            .setItems(arrayOf("Uğursuzları təkrar sına", "Bütün siyahını sil")) { _, which ->
                if (which == 0) {
                    toast("${Store.retryFailed()} profil yenidən növbəyə qoyuldu")
                } else {
                    AlertDialog.Builder(this)
                        .setMessage("Bütün siyahı və nəticələr silinsin?")
                        .setPositiveButton("Bəli") { _, _ -> Store.clear() }
                        .setNegativeButton("Xeyr", null)
                        .show()
                }
            }
            .show()
    }

    // ================= Follow parametrləri =================
    private fun showSettings() {
        val ll = LinearLayout(this)
        ll.orientation = LinearLayout.VERTICAL
        ll.setPadding(48, 24, 48, 0)

        fun field(label: String, value: Int): EditText {
            val tv = TextView(this)
            tv.text = label
            tv.textSize = 13f
            tv.setPadding(0, 16, 0, 0)
            ll.addView(tv)
            val e = EditText(this)
            e.setText(value.toString())
            e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            ll.addView(e)
            return e
        }

        val fCount = field("İşlənəcək profil sayı (0 = hamısı)", Store.limitCount)
        val fFrom = field("Başlama sırası (siyahıda neçənci profildən)", Store.startFrom)
        val fWait = field("Başlamazdan əvvəl gözləmə (dəqiqə)", Store.startDelayMin)
        val fEnd = field("Bitiş saatı: bu saatdan sonra dayan (0-23, -1 = yox)", Store.endHour)
        val fMin = field("Minimum interval (saniyə, ən az 5)", Store.minDelay)
        val fMax = field("Maksimum interval (saniyə)", Store.maxDelay)
        val fBe = field("Hər neçə profildən sonra uzun fasilə (0 = yox)", Store.breakEvery)
        val fBm = field("Uzun fasilənin müddəti (dəqiqə)", Store.breakMin)
        val fDay = field("Gündəlik limit (0 = limitsiz)", Store.dailyLimit)

        val cb = CheckBox(this)
        cb.text = "Tam avtomatik (söndürülsə, Follow-a özünüz basırsınız)"
        cb.isChecked = Store.auto
        cb.setPadding(0, 24, 0, 24)
        ll.addView(cb)

        val cb2 = CheckBox(this)
        cb2.text = "Hər profili axtarış bölməsinə adı yazaraq aç"
        cb2.isChecked = Store.useSearch
        cb2.setPadding(0, 0, 0, 24)
        ll.addView(cb2)

        val sv = ScrollView(this)
        sv.addView(ll)

        AlertDialog.Builder(this)
            .setTitle("Follow parametrləri")
            .setView(sv)
            .setPositiveButton("Yadda saxla") { _, _ ->
                fun n(e: EditText, d: Int) = e.text.toString().trim().toIntOrNull() ?: d
                Store.limitCount = maxOf(0, n(fCount, 50))
                Store.startFrom = maxOf(1, n(fFrom, 1))
                Store.startDelayMin = maxOf(0, n(fWait, 0))
                Store.endHour = n(fEnd, -1).coerceIn(-1, 23)
                val mn = maxOf(5, n(fMin, 30))
                Store.minDelay = mn
                Store.maxDelay = maxOf(mn, n(fMax, 90))
                Store.breakEvery = maxOf(0, n(fBe, 20))
                Store.breakMin = maxOf(1, n(fBm, 5))
                Store.dailyLimit = maxOf(0, n(fDay, 100))
                Store.auto = cb.isChecked
                Store.useSearch = cb2.isChecked
                toast("Parametrlər yadda saxlandı")
            }
            .setNegativeButton("Ləğv et", null)
            .show()
    }
}
