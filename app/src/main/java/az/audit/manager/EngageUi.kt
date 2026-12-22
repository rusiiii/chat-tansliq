package az.audit.manager

import android.widget.LinearLayout
import android.widget.TextView

/**
 * "Etkileşim" tabının interfeysi (ayrıca komponent). Bütün dəyərlər EngageStore-a dərhal yazılır.
 * MainActivity yalnız düymələrin geri çağırışlarını verir.
 */
class EngageUi(
    private val act: MainActivity,
    private val root: LinearLayout,
    private val onStart: (resume: Boolean, once: String?) -> Unit,
    private val onStop: () -> Unit,
    private val onPause: () -> Unit,
    private val onResume: () -> Unit,
    private val onDiag: () -> Unit
) {
    private lateinit var tvStatus: TextView
    private lateinit var tvStats: TextView
    private lateinit var tvQueue: TextView

    fun build() {
        val note = "#8A8A99"
        val head = "#B79CFF"

        // 1) Seans
        val c1 = Card(act, root, 6)
        c1.text("1) Seans: nə qədər işləsin?", 13f, head)
        c1.single("Seans müddəti, dəqiqə (məs. 60, 120, 240)", EngageStore.sessMin) { EngageStore.sessMin = it.coerceIn(1, 1440) }
        c1.pair("Addımlar arası gözləmə, saniyə (min / max)", EngageStore.gapMin, EngageStore.gapMax, { EngageStore.gapMin = it }, { EngageStore.gapMax = it })
        c1.single("Qızınma: ilk neçə dəqiqə iki dəfə yavaş işləsin (0 = söndür)", EngageStore.warmMin) { EngageStore.warmMin = it.coerceAtLeast(0) }
        c1.check("Fasilələr olsun (insan kimi arada dayansın)", { EngageStore.brkOn }, { EngageStore.brkOn = it })
        c1.pair("Fasilə hər neçə dəqiqədən bir (min / max)", EngageStore.brkEveryMin, EngageStore.brkEveryMax, { EngageStore.brkEveryMin = it }, { EngageStore.brkEveryMax = it })
        c1.pair("Fasilənin uzunluğu, dəqiqə (min / max)", EngageStore.brkLenMin, EngageStore.brkLenMax, { EngageStore.brkLenMin = it }, { EngageStore.brkLenMax = it })
        c1.single("İnternet kəsilsə neçə dəqiqə gözləsin, sonra təhlükəsiz dayansın", EngageStore.offMin) { EngageStore.offMin = it.coerceIn(1, 60) }
        c1.text("Seans vaxtı bitəndə proqram özü dayanır. Fasilələri söndürsən fasiləsiz işləyər. Addımlar təsadüfi seçilir və təkrarlanmır.", 11f, note)

        // 2) Linklər (10 ayrı xana) və hashtag
        val c2 = Card(act, root, 8)
        c2.text("2) Post linkləri (hər xanaya bir link)", 13f, head)
        for (i in 0 until EngageStore.LINK_SLOTS) {
            c2.linkRow("${i + 1}) https://www.instagram.com/p/....", EngageStore.linkSlot(i), { EngageStore.setLinkSlot(i, it) }, if (i == 0) 8 else 4)
        }
        c2.text("Linklər növbə ilə işlənir; işlənən link təkrar açılmır. \"Sil\" xananı təmizləyir, \"Yapışdır\" kopyaladığın linki yazır.", 11f, note)
        c2.text("Hashtag (yalnız 1 dənə, # olmadan)", 13f, head, top = 12)
        c2.field("məs: baku", EngageStore.htTag, { EngageStore.htTag = it.trim() })
        c2.check("Hashtag aktiv (post/reels tapılıb linklərlə eyni əməliyyatlar edilir)", { EngageStore.htOn }, { EngageStore.htOn = it })
        c2.single("Hashtag seçilmə çəkisi (1-10)", EngageStore.htW) { EngageStore.htW = it.coerceIn(1, 10) }
        c2.text("Hər dəfə hashtag səhifəsindən hələ işlənməmiş növbəti post/reels açılır; əməliyyatlar \"Link postları\" blokundakı seçimlərlə eynidir.", 11f, note)
        c2.buttons("Hashtagı bir dəfə sına" to { onStart(false, "tag") })

        // 3) Ana lent
        val c3 = Card(act, root, 8)
        c3.text("3) Ana səhifə lenti", 13f, head)
        c3.check("Aktiv", { EngageStore.fdOn }, { EngageStore.fdOn = it })
        c3.single("Seçilmə çəkisi (1-10, böyük = tez-tez)", EngageStore.fdW) { EngageStore.fdW = it.coerceIn(1, 10) }
        c3.pair("Bir dəfə lentdə qalma, saniyə (min / max)", EngageStore.fdDurMin, EngageStore.fdDurMax, { EngageStore.fdDurMin = it }, { EngageStore.fdDurMax = it })
        c3.check("Postları bəyən", { EngageStore.fdLike }, { EngageStore.fdLike = it })
        c3.pair("Bir dəfəyə neçə bəyənmə (min / max)", EngageStore.fdLkMin, EngageStore.fdLkMax, { EngageStore.fdLkMin = it }, { EngageStore.fdLkMax = it })
        c3.single("Rast gələn postu bəyənmə ehtimalı, %", EngageStore.fdProb) { EngageStore.fdProb = it.coerceIn(0, 100) }
        c3.check("Şərh yaz (Ayarlar-dakı şablonlardan)", { EngageStore.fdComment }, { EngageStore.fdComment = it })
        c3.buttons("Bir dəfə sına" to { onStart(false, "feed") })

        // 4) Storilər
        val c4 = Card(act, root, 8)
        c4.text("4) Ana səhifə storiləri", 13f, head)
        c4.check("Aktiv", { EngageStore.stOn }, { EngageStore.stOn = it })
        c4.single("Seçilmə çəkisi (1-10)", EngageStore.stW) { EngageStore.stW = it.coerceIn(1, 10) }
        c4.pair("Bir dəfəyə neçə stori izlənsin (min / max)", EngageStore.stMin, EngageStore.stMax, { EngageStore.stMin = it }, { EngageStore.stMax = it })
        c4.pair("Hər storiyə baxma, saniyə (min / max)", EngageStore.stFrMin, EngageStore.stFrMax, { EngageStore.stFrMin = it }, { EngageStore.stFrMax = it })
        c4.check("Storiləri bəyən", { EngageStore.stLike }, { EngageStore.stLike = it })
        c4.single("Bəyənmə ehtimalı, %", EngageStore.stProb) { EngageStore.stProb = it.coerceIn(0, 100) }
        c4.buttons("Bir dəfə sına" to { onStart(false, "story") })

        // 5) Link postları
        val c5 = Card(act, root, 8)
        c5.text("5) Link və hashtag postlarında əməliyyatlar", 13f, head)
        c5.check("Aktiv", { EngageStore.lnOn }, { EngageStore.lnOn = it })
        c5.single("Seçilmə çəkisi (1-10)", EngageStore.lnW) { EngageStore.lnW = it.coerceIn(1, 10) }
        c5.check("Postu bəyən", { EngageStore.lnLike }, { EngageStore.lnLike = it })
        c5.check("Postun altına şərh yaz", { EngageStore.lnComment }, { EngageStore.lnComment = it })
        c5.check("Postu bəyənənləri siyahıya al", { EngageStore.lnLikers }, { EngageStore.lnLikers = it })
        c5.check("Şərh yazanları siyahıya al", { EngageStore.lnCommenters }, { EngageStore.lnCommenters = it })
        c5.single("Hər postdan neçə nəfər toplansın", EngageStore.lnPerPost) { EngageStore.lnPerPost = it.coerceIn(1, 100) }
        c5.check("Şərh yazanların şərhlərini bəyən", { EngageStore.lnCmLike }, { EngageStore.lnCmLike = it })
        c5.single("Neçə şərh bəyənilsin", EngageStore.lnCmLikes) { EngageStore.lnCmLikes = it.coerceIn(1, 30) }
        c5.check("Post sahibini follow növbəsinə əlavə et", { EngageStore.lnFollowOwner }, { EngageStore.lnFollowOwner = it })
        c5.buttons("Bir dəfə sına" to { onStart(false, "link") })

        // 6) Adamlar
        val c6 = Card(act, root, 8)
        c6.text("6) Adamlar (siyahıya düşənlər və follow etdiklərin)", 13f, head)
        c6.check("Aktiv", { EngageStore.ppOn }, { EngageStore.ppOn = it })
        c6.single("Seçilmə çəkisi (1-10)", EngageStore.ppW) { EngageStore.ppW = it.coerceIn(1, 10) }
        c6.check("Storisinə bax", { EngageStore.ppStory }, { EngageStore.ppStory = it })
        c6.check("   Storisini bəyən", { EngageStore.ppStoryLike }, { EngageStore.ppStoryLike = it })
        c6.check("   Storisinə şərh yaz", { EngageStore.ppStoryCmt }, { EngageStore.ppStoryCmt = it })
        c6.check("1-ci postunu bəyən", { EngageStore.ppPost }, { EngageStore.ppPost = it })
        c6.check("   1-ci postuna şərh yaz", { EngageStore.ppPostCmt }, { EngageStore.ppPostCmt = it })
        c6.check("Bu adamları follow növbəsinə əlavə et", { EngageStore.ppFollow }, { EngageStore.ppFollow = it })
        c6.buttons("Bir dəfə sına" to { onStart(false, "people") })

        // 7) Follow
        val c7 = Card(act, root, 8)
        c7.text("7) Follow", 13f, head)
        c7.check("Aktiv (növbədəki adamları follow et)", { EngageStore.flOn }, { EngageStore.flOn = it })
        c7.single("Seçilmə çəkisi (1-10)", EngageStore.flW) { EngageStore.flW = it.coerceIn(1, 10) }
        c7.pair("Bir dəfəyə neçə nəfər (min / max)", EngageStore.flMin, EngageStore.flMax, { EngageStore.flMin = it }, { EngageStore.flMax = it })
        c7.text("Cins:", 13f, "#D0D0DC", top = 10)
        c7.radio(listOf("all" to "Hamısı", "male" to "Kişi", "female" to "Qadın"), EngageStore.flGender) { EngageStore.flGender = it }
        c7.check("Açıq profillər", { EngageStore.flOpen }, { EngageStore.flOpen = it })
        c7.check("Qapalı profillər", { EngageStore.flPrivate }, { EngageStore.flPrivate = it })
        c7.text("İkisi də seçilibsə hər iki növ follow edilir. Bu filtr yalnız Etkileşim follow-u üçündür, Follow tabının ayarları dəyişmir. Gecikmələr Follow tabından götürülür.", 11f, note)
        c7.buttons("Bir dəfə sına" to { onStart(false, "follow") })

        // 7b) Mənbələr
        val c7b = Card(act, root, 8)
        c7b.text("7b) Mənbələr: mənim stori baxanlarım və mesaj göndərdiklərim", 13f, head)
        c7b.check("Aktiv", { EngageStore.hvOn }, { EngageStore.hvOn = it })
        c7b.single("Seçilmə çəkisi (1-10)", EngageStore.hvW) { EngageStore.hvW = it.coerceIn(1, 10) }
        c7b.check("Storilərimə baxanlar (öz storim aktiv olmalıdır)", { EngageStore.hvViewers }, { EngageStore.hvViewers = it })
        c7b.check("Mesaj göndərdiyim adamlar", { EngageStore.hvDm }, { EngageStore.hvDm = it })
        c7b.single("Bir yığımda ən çox neçə ad", EngageStore.hvMax) { EngageStore.hvMax = it.coerceIn(5, 300) }
        c7b.single("Yığım arası, dəqiqə", EngageStore.hvEveryMin) { EngageStore.hvEveryMin = it.coerceAtLeast(5) }
        c7b.check("Bu adamları follow növbəsinə də əlavə et", { EngageStore.hvFollow }, { EngageStore.hvFollow = it })
        c7b.text("Əl ilə mesaj yazdığın adlar (hər sətirə bir istifadəçi adı; MESAJ bölməsi ilə göndərilənlər avtomatik gəlir):", 12f, "#D0D0DC", top = 10)
        c7b.area("istifadəçi_adı", EngageStore.hvDmManual, { EngageStore.hvDmManual = it }, 3)
        c7b.text("Yığılan adlar \"Adamlar\" növbəsinə düşür. Orada seçdiyin əməliyyatlar tətbiq olunur: storisinə baxmaq/bəyənmək/şərh, 1-ci postunu bəyənmək/şərh. \"Adamlar\" bloku aktiv olmalıdır. Təsdiqlənmiş və qadağan yazılı hesablar keçilir.", 11f, note)
        c7b.buttons("Mənbələri bir dəfə yığ" to { onStart(false, "harvest") })

        // 8) Limitlər
        val c8 = Card(act, root, 8)
        c8.text("8) Spamdan qorunma limitləri (aşılsa həmin fəaliyyət gözləyir)", 13f, head)
        c8.pair("Saatda bəyənmə / gündə bəyənmə", EngageStore.capLikeH, EngageStore.capLikeD, { EngageStore.capLikeH = it }, { EngageStore.capLikeD = it })
        c8.pair("Saatda şərh / gündə şərh", EngageStore.capCmH, EngageStore.capCmD, { EngageStore.capCmH = it }, { EngageStore.capCmD = it })
        c8.pair("Saatda follow / gündə follow", EngageStore.capFolH, EngageStore.capFolD, { EngageStore.capFolH = it }, { EngageStore.capFolD = it })
        c8.single("Saatda stori baxışı", EngageStore.capStH) { EngageStore.capStH = it }
        c8.text("Limitlər seanslar arasında da hesablanır (son 1 saat / son 24 saat). Instagram məhdudiyyət göstərsə proqram avtomatik dayanır.", 11f, note)

        // 9) İdarəetmə
        val c9 = Card(act, root, 8)
        tvStatus = c9.text("", 14f, "#FFFFFF", bold = true, top = 0)
        tvStats = c9.text("", 12f, "#D0D0DC")
        tvQueue = c9.text("", 12f, "#B4AACF")
        c9.buttons(
            "START" to { onStart(false, null) },
            "STOP" to { onStop() },
            "Fasilə" to { onPause() },
            "Davam" to { onResume() }
        )
        c9.buttons(
            "Yarımçıq seansı davam et" to { onStart(true, null) },
            "Diaqnostika" to { onDiag() }
        )
        c9.buttons("Növbələri sıfırla" to {
            if (Store.state == "idle") {
                EngageStore.clearPools(); EngageStore.linkReset(); EngageStore.resetStats()
                act.runOnUiThread { refresh() }
            }
        })
    }

    fun refresh() {
        if (!::tvStatus.isInitialized) return
        val mine = Store.mode == "act"
        val running = Store.state != "idle"
        var st = if (mine || !running) Store.statusText else "Başqa bölmə işləyir"
        if (!running && EngageStore.resumable && EngageStore.endAt > System.currentTimeMillis()) {
            val m = (EngageStore.endAt - System.currentTimeMillis()) / 60000
            st += " · yarımçıq seans var (qalan $m dəq)"
        }
        tvStatus.text = st
        tvStats.text = "Fəaliyyət: ${EngageStore.sActs} · bəyənmə: ${EngageStore.sLikes} · şərh: ${EngageStore.sCm} · follow: ${EngageStore.sFol} · " +
            "stori: ${EngageStore.sSt} · link: ${EngageStore.sLinks} · adam: ${EngageStore.sPeople} · xəta: ${EngageStore.sFails}"
        val h = 3600_000L
        tvQueue.text = "Növbə: adam ${EngageStore.poolSize()}, follow ${EngageStore.folSize()}, linklər ${EngageStore.linksLeft()} · " +
            "son 1 saat: bəyənmə ${EngageStore.tsCount("tsLike", h)}/${EngageStore.capLikeH}, şərh ${EngageStore.tsCount("tsCm", h)}/${EngageStore.capCmH}, " +
            "follow ${EngageStore.tsCount("tsFol", h)}/${EngageStore.capFolH}"
    }
}
