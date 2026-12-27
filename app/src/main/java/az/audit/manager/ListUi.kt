package az.audit.manager

import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** "Siyahı" tabının interfeysi. Bütün dəyərlər ListStore-a dərhal yazılır. */
class ListUi(
    private val act: MainActivity,
    private val root: LinearLayout,
    private val onStart: (onlyCollect: Boolean) -> Unit,
    private val onStop: () -> Unit,
    private val onPause: () -> Unit,
    private val onResume: () -> Unit,
    private val onDiag: () -> Unit,
    private val onCsv: () -> Unit
) {
    private lateinit var tvStatus: TextView
    private lateinit var tvStats: TextView
    private lateinit var tvInfo: TextView
    private lateinit var tvTable: TextView
    private lateinit var tvSrc: TextView
    private var filterText = ""
    private var srcFilter = ""
    private var onlyPending = false
    private var shownVersion = -1

    /** Təhlükəli (spam riski yüksək) əməliyyatı yandırarkən təsdiq soruşan açar. */
    private fun riskyCheck(c: Card, label: String, warn: String, get: () -> Boolean, set: (Boolean) -> Unit) {
        lateinit var cb: CheckBox
        var mute = false
        cb = c.check(label, get, { on ->
            if (mute) return@check
            if (!on) { set(false); return@check }
            AlertDialog.Builder(act)
                .setTitle("Əminsiniz?")
                .setMessage(warn)
                .setNegativeButton("Ləğv et") { _, _ -> mute = true; cb.isChecked = false; mute = false }
                .setPositiveButton("Yandır") { _, _ -> set(true) }
                .setOnCancelListener { mute = true; cb.isChecked = false; mute = false }
                .show()
        })
    }

    fun build() {
        val note = "#8A8A99"
        val head = "#B79CFF"

        // 0) İdarəetmə
        val c0 = Card(act, root, 6)
        tvStatus = c0.text("", 14f, "#FFFFFF", bold = true, top = 0)
        tvStats = c0.text("", 12f, "#D0D0DC")
        tvInfo = c0.text("", 12f, "#B4AACF")
        c0.buttons(
            "START" to { onStart(false) },
            "STOP" to { onStop() },
            "Fasilə" to { onPause() },
            "Davam" to { onResume() }
        )
        c0.buttons("Yalnız ad topla" to { onStart(true) }, "Diaqnostika" to { onDiag() })
        c0.text("START: aşağıda yandırdığın əməliyyatları siyahıdakı hər adamda ardıcıllıqla edir (hər adam bir dəfə). Heç nə yandırmasan START işləməz.", 11f, note)

        // 1) Əməliyyatlar
        val c1 = Card(act, root, 8)
        c1.text("1) Siyahıdakı adamlarla nə edilsin? (hər biri ayrı açardır)", 13f, head)
        c1.check("Follow", { ListStore.aFollow }, { ListStore.aFollow = it })
        c1.text("Follow filtri: cins", 12f, "#D0D0DC", top = 4)
        c1.radio(listOf("all" to "Hamısı", "male" to "Kişi", "female" to "Qadın"), ListStore.fGender) { ListStore.fGender = it }
        c1.check("Açıq hesablar", { ListStore.fOpen }, { ListStore.fOpen = it })
        c1.check("Qapalı hesablar", { ListStore.fPrivate }, { ListStore.fPrivate = it })
        c1.check("1-ci postu / videonu / reels-i bəyən", { ListStore.aPost }, { ListStore.aPost = it })
        c1.check("Storisini izlə", { ListStore.aStory }, { ListStore.aStory = it })
        c1.check("Storisini bəyən", { ListStore.aStoryLike }, { ListStore.aStoryLike = it })
        riskyCheck(
            c1, "Mesaj göndər (MESAJ tabındakı mətnlərlə)",
            "Tanımadığın adamlara kütləvi mesaj Instagram-da ən çox spam sayılan hərəkətdir və hesaba məhdudiyyət qoyula bilər. Limitlər bölməsində \"Mesaj\" üçün kiçik saatlıq/günlük say qoyun (məs. 20). Yandırılsın?",
            { ListStore.aMsg }, { ListStore.aMsg = it }
        )
        riskyCheck(
            c1, "Şərh yaz (Ayarlar-dakı şablonlarla, 1-ci postuna)",
            "Tanımadığın adamların postuna təkrarlanan şərh yazmaq spam sayılır və hesaba məhdudiyyət qoyula bilər. Limitlər bölməsində \"Şərh\" üçün kiçik say qoyun (məs. 30/gün). Yandırılsın?",
            { ListStore.aComment }, { ListStore.aComment = it }
        )
        c1.pair("Stori izləmə müddəti, saniyə (min / max)", ListStore.wMin, ListStore.wMax, { ListStore.wMin = it }, { ListStore.wMax = it })
        c1.pair("Adamlar arası gözləmə, saniyə (min / max)", ListStore.gapMin, ListStore.gapMax, { ListStore.gapMin = it }, { ListStore.gapMax = it })
        c1.text("Ardıcıllıq hər adamda: stori izlə → stori bəyən → post bəyən → şərh → follow → mesaj. Limitlər, Yeni hesab və İş saatı rejimləri avtomatik tətbiq olunur; limit dolan əməliyyat atlanır, qalanları davam edir. Əməliyyatı sonradan yandırsan, əvvəl işlənmiş adamlarda yalnız onun payı edilir.", 11f, note)

        // 2) Toplayıcılar
        val c2 = Card(act, root, 8)
        c2.text("2) Siyahıya ad toplama", 13f, head)
        c2.text("Hashtaglar (vergül və ya yeni sətirlə, # olmadan; çoxlu yaza bilərsən)", 12f, "#D0D0DC", top = 6)
        c2.area("baku, azerbaijan, travel", ListStore.cTags, { ListStore.cTags = it }, 3)
        c2.text("Post linkləri (hər sətirdə bir link)", 12f, "#D0D0DC", top = 8)
        c2.area("https://www.instagram.com/p/....", ListStore.cLinks, { ListStore.cLinks = it }, 3)
        c2.single("Hər hashtagdan neçə post açılsın", ListStore.cPosts) { ListStore.cPosts = it.coerceIn(1, 30) }
        c2.single("Hər postdan ən çox neçə ad götürülsün", ListStore.cPerPost) { ListStore.cPerPost = it.coerceIn(5, 300) }
        c2.check("Bəyənənləri götür", { ListStore.cLikers }, { ListStore.cLikers = it })
        c2.check("Şərh yazanları götür", { ListStore.cCommenters }, { ListStore.cCommenters = it })
        c2.check("Yalnız storisi olanlar (stori yoxdursa siyahıya düşmür)", { ListStore.cOnlyStory }, { ListStore.cOnlyStory = it })
        c2.buttons("İndi topla" to { onStart(true) }, "Linkləri yenidən aç" to { ListStore.linksReset(); act.toast("Linklər yenidən işlənəcək") })
        c2.text("Təsdiqlənmiş (mavi) hesablara və Ərəb/Fars/Rus/Erməni yazılı hesablara əməliyyat edilmir. Hashtagda eyni post təkrar açılmır.", 11f, note)

        // 3) Avtomatik yeniləmə
        val c3 = Card(act, root, 8)
        c3.text("3) Avtomatik yeniləmə", 13f, head)
        c3.check("Siyahı azaldıqda özü təzə ad toplasın (yuxarıdakı hashtag/linklərdən)", { ListStore.rOn }, { ListStore.rOn = it })
        c3.single("İşlənməmiş ad bu saydan az olanda yenilə", ListStore.rBelow) { ListStore.rBelow = it.coerceIn(1, 4000) }
        c3.single("Gündə ən çox neçə dəfə yenilənsin (2-3 məsləhətdir)", ListStore.rMaxDay) { ListStore.rMaxDay = it.coerceIn(1, 20) }

        // 4) Digər bölmələrdən
        val c4 = Card(act, root, 8)
        c4.text("4) Digər bölmələrdə tapılan adları siyahıya at (hamısı söndürülüb)", 13f, head)
        c4.check("Hashtag tabı: toplanan adlar", { ListStore.feedTag }, { ListStore.feedTag = it })
        c4.check("Story tabı (hashtag mənbəyi): toplanan adlar", { ListStore.feedStory }, { ListStore.feedStory = it })
        c4.check("Like tabı (hashtag mənbəyi): toplanan adlar", { ListStore.feedLike }, { ListStore.feedLike = it })
        c4.check("Etkileşim: link/hashtag postlarından toplananlar", { ListStore.feedAct }, { ListStore.feedAct = it })
        c4.check("Etkileşim: storimə baxanlar və mesaj yazdıqlarım", { ListStore.feedViewers }, { ListStore.feedViewers = it })
        c4.text("Seçilən yerlər işləyəndə tapdığı adlar avtomatik bu siyahıya da yazılır. Təkrar adlar bir dəfə saxlanılır.", 11f, note)

        // 5) Siyahı (cədvəl)
        val c5 = Card(act, root, 8)
        c5.text("5) Ad siyahısı", 13f, head)
        c5.field("Axtar (ad)", "", { filterText = it.trim().lowercase(); renderTable() })
        val b = c5.buttons("Mənbə: hamısı" to { }, "Yalnız işlənməmiş: söndürülüb" to { })
        tvSrc = b[0]
        b[0].setOnClickListener { cycleSource(b[0]) }
        b[1].setOnClickListener { onlyPending = !onlyPending; b[1].text = "Yalnız işlənməmiş: " + (if (onlyPending) "yandırılıb" else "söndürülüb"); renderTable() }
        tvTable = c5.text("", 11f, "#D0D0DC", top = 8)
        tvTable.typeface = Typeface.MONOSPACE
        tvTable.setTextIsSelectable(true)
        c5.text("Hərflər: F=follow, S=stori izlənib, L=stori bəyənilib, P=post bəyənilib, M=mesaj, C=şərh. İlk 80 sətir göstərilir.", 11f, note)
        var delName = ""
        c5.field("Silinəcək ad", "", { delName = it })
        c5.buttons(
            "Bu adı sil" to {
                if (ListStore.remove(delName)) act.toast("Silindi") else act.toast("Belə ad siyahıda yoxdur")
                renderTable(); refresh()
            },
            "CSV ixrac" to { onCsv() }
        )
        var manual = ""
        c5.text("Adları özün əlavə et (yapışdır: sətir və ya vergüllə)", 12f, "#D0D0DC", top = 10)
        val area: EditText = c5.area("ad1, ad2, ad3", "", { manual = it }, 3)
        c5.buttons(
            "Siyahıya əlavə et" to {
                val l = ListStore.parseNames(manual)
                if (l.isEmpty()) act.toast("Düzgün ad tapılmadı")
                else { val n = ListStore.add(l, "əl ilə"); act.toast("+$n yeni ad"); area.setText(""); renderTable(); refresh() }
            },
            "Buferdən yapışdır" to {
                try {
                    val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val t = cm.primaryClip?.getItemAt(0)?.coerceToText(act)?.toString() ?: ""
                    if (t.isNotBlank()) area.setText(t)
                } catch (e: Exception) { }
            }
        )

        // 6) Təmizləmə
        val c6 = Card(act, root, 8)
        c6.text("6) Adları təmizlə", 13f, head)
        fun confirm(msg: String, run: () -> Int) {
            if (Store.state != "idle" && Store.mode == "act") { act.toast("İş gedərkən təmizləmək olmaz. Əvvəl STOP basın"); return }
            AlertDialog.Builder(act).setTitle("Təmizlənsin?").setMessage(msg)
                .setNegativeButton("Ləğv et", null)
                .setPositiveButton("Təmizlə") { _, _ -> val n = run(); act.toast("$n ad silindi"); renderTable(); refresh() }
                .show()
        }
        c6.buttons(
            "Hamısını sil" to { confirm("Siyahıdakı bütün ${ListStore.size()} ad silinəcək.") { ListStore.clearAll() } },
            "İşlənmişləri sil" to { confirm("Adamla işi tam bitmiş ${ListStore.doneCount()} ad silinəcək, işlənməmişlər qalacaq.") { ListStore.clearProcessed() } }
        )
        c6.buttons("Bir mənbəni sil" to {
            val src = ListStore.sources()
            if (src.isEmpty()) act.toast("Siyahı boşdur")
            else {
                val labels = src.map { "${it.first} (${it.second})" }.toTypedArray()
                AlertDialog.Builder(act).setTitle("Hansı mənbə silinsin?")
                    .setItems(labels) { _, i ->
                        val s = src[i].first
                        confirm("\"$s\" mənbəsindən gələn ${src[i].second} ad silinəcək.") { ListStore.clearSource(s) }
                    }
                    .setNegativeButton("Ləğv et", null).show()
            }
        }, "Statistikanı sıfırla" to { ListStore.resetStats(); refresh() })
        c6.text("Siyahıda ən çox ${ListStore.CAP} ad saxlanılır. Dolanda yeni adlar əlavə olunmur və Bildiriş qutusuna xəbər düşür. Təmizlənən ad sonradan yenidən toplanıla bilər.", 11f, note)

        renderTable()
        refresh()
    }

    private fun cycleSource(btn: TextView) {
        val src = ListStore.sources().map { it.first }
        val all = listOf("") + src
        val i = all.indexOf(srcFilter)
        srcFilter = all[(i + 1) % all.size]
        btn.text = "Mənbə: " + (if (srcFilter.isEmpty()) "hamısı" else srcFilter.take(22))
        renderTable()
    }

    fun renderTable() {
        if (!::tvTable.isInitialized) return
        val m = ListStore.mask()
        var rows = ListStore.all()
        if (srcFilter.isNotEmpty()) rows = rows.filter { it.src == srcFilter }
        if (filterText.isNotEmpty()) rows = rows.filter { it.name.contains(filterText) }
        if (onlyPending) rows = rows.filter { (m and it.f.inv()) != 0 || (m == 0 && (it.f and ListStore.DONE) == 0) }
        val sb = StringBuilder()
        sb.append("Göstərilən: ${rows.size} / ${ListStore.size()}\n")
        for (e in rows.take(80)) {
            sb.append(e.name.padEnd(22).take(22)).append(' ').append(ListStore.flagText(e.f).padEnd(6)).append(' ')
                .append(ListStore.dateText(e.at)).append(' ').append(e.src.take(18)).append('\n')
        }
        if (rows.size > 80) sb.append("… və daha ${rows.size - 80} ad (axtarışla və ya CSV ilə bax)")
        tvTable.text = sb.toString()
        shownVersion = ListStore.version
    }

    fun refresh() {
        if (!::tvStatus.isInitialized) return
        val mine = Store.mode == "act"
        val running = Store.state != "idle"
        tvStatus.text = if (mine || !running) Store.statusText else "Başqa bölmə işləyir"
        tvStats.text = "İşlənən adam: ${ListStore.sPeople} · follow: ${ListStore.sFol} · stori: ${ListStore.sSt} · post: ${ListStore.sPost} · " +
            "mesaj: ${ListStore.sMsg} · şərh: ${ListStore.sCm} · toplanan: ${ListStore.sCollected}"
        val m = ListStore.mask()
        tvInfo.text = "Siyahı: ${ListStore.size()}/${ListStore.CAP} · gözləyən: ${ListStore.pendingCount(m)} · işlənmiş: ${ListStore.doneCount()} · " +
            "bu gün yeniləmə: ${ListStore.refillsToday()}/${ListStore.rMaxDay}"
        if (ListStore.version != shownVersion && tvTable.visibility == android.view.View.VISIBLE && Store.state != "running") renderTable()
    }
}
