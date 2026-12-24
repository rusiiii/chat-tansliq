package az.audit.manager

import android.app.Activity
import android.view.ViewGroup

/** Story və Like tablarına əlavə olunan kartlar (təsadüfi follow, hashtag mənbəyi, şərh bəyənmə, 1-ci post). */
object TabExtras {
    private const val note = "#8A8A99"
    private const val head = "#B79CFF"

    /** Təsadüfi vaxtlarda follow kartı. [key] = "story" | "like". Növbəti kartın indeksi qaytarılır. */
    fun followCard(act: Activity, parent: ViewGroup, index: Int, key: String): Int {
        val c = Card(act, parent, 8, index = index)
        c.text("Təsadüfi vaxtlarda follow", 14f, head, bold = true, top = 0)
        c.check("Follow aktiv (iş gedərkən arabir follow edilsin)", { StoryStore.fgOn(key) }, { StoryStore.setFgOn(key, it) })
        c.pair("Saatda neçə nəfər follow (min / max)", StoryStore.fgMin(key), StoryStore.fgMax(key),
            { StoryStore.setFgMin(key, it.coerceAtLeast(1)) }, { StoryStore.setFgMax(key, it.coerceAtLeast(1)) })
        c.text("Cins:", 13f, "#D0D0DC", top = 10)
        c.radio(listOf("all" to "Hamısı", "male" to "Kişi", "female" to "Qadın"), StoryStore.fgGender(key)) { StoryStore.setFgGender(key, it) }
        c.check("Açıq profillər", { StoryStore.fgOpen(key) }, { StoryStore.setFgOpen(key, it) })
        c.check("Qapalı profillər", { StoryStore.fgPrivate(key) }, { StoryStore.setFgPrivate(key, it) })
        c.text(
            "Məsələn saatda 4–8: proqram stori/post işi gedərkən saatda təsadüfi vaxtlarda bu qədər nəfəri follow edir, qalan vaxt stori baxır/bəyənir. " +
                "Follow edilən adamlar işlədiyin adamlar arasından seçilir. \"İzlədiklərim\" mənbəyində adamlar artıq izlədiyin üçün follow işləmir. " +
                "Follow-a məhdudiyyət gələrsə yalnız follow dayanır, qalan iş davam edir (Bildiriş qutusuna yazılır).",
            11f, note
        )
        return index + 1
    }

    /** Hashtag mənbəyi kartı. [origin] = "story" | "like". */
    fun tagCard(act: Activity, parent: ViewGroup, index: Int, origin: String, onStart: () -> Unit): Int {
        val c = Card(act, parent, 8, index = index)
        fun b(k: String, d: Boolean) = StoryStore.tcB(origin, k, d)
        fun sb(k: String, v: Boolean) = StoryStore.setTcB(origin, k, v)
        fun i(k: String, d: Int) = StoryStore.tcI(origin, k, d)
        fun si(k: String, v: Int) = StoryStore.setTcI(origin, k, v)
        c.text("Hashtag mənbəyi", 14f, head, bold = true, top = 0)
        c.field("Hashtag (məs: baku). Bir neçəsi vergüllə", StoryStore.tcS(origin, "text", ""), { StoryStore.setTcS(origin, "text", it.trim()) })
        c.single("Neçə post/reels gəzilsin", i("count", 20)) { si("count", it.coerceAtLeast(1)) }
        c.pair("Postlar arası gözləmə, saniyə (min / max)", i("dMin", 20), i("dMax", 45), { si("dMin", it.coerceAtLeast(3)) }, { si("dMax", it.coerceAtLeast(3)) })
        c.text("Postda nə edilsin (hamısı sərbəst seçilir):", 13f, "#D0D0DC", top = 10)
        c.check("Postu/reels-i bəyən", { b("like", true) }, { sb("like", it) })
        c.check("Postun altına şərh yaz", { b("comment", false) }, { sb("comment", it) })
        c.check("Foto", { b("photo", true) }, { sb("photo", it) })
        c.check("Video", { b("video", true) }, { sb("video", it) })
        c.check("Reels", { b("reel", true) }, { sb("reel", it) })
        c.check("Postu bəyənənləri siyahıya al", { b("flLikers", true) }, { sb("flLikers", it) })
        c.check("Şərh yazanları siyahıya al", { b("flComm", true) }, { sb("flComm", it) })
        c.single("Hər postdan neçə nəfər", i("perPost", 10)) { si("perPost", it.coerceIn(1, 100)) }
        c.text("Siyahıdan hansı adamlar götürülsün:", 13f, "#D0D0DC", top = 10)
        c.radio(listOf("all" to "Fərq etməz, hamısı (storisi olan və olmayan)", "story" to "Yalnız storisi olanlar (storisizlər götürülmür)"),
            if (b("onlyStory", false)) "story" else "all") { sb("onlyStory", it == "story") }
        c.check("Şərhləri bəyən", { b("cmLike", false) }, { sb("cmLike", it) })
        c.check("Postdakı BÜTÜN şərhləri bəyən (hər kəsin, limitsiz, storisi olub-olmamasından asılı olmayaraq)", { b("cmLikeCol", false) }, { sb("cmLikeCol", it) })
        c.single("Neçə şərh bəyənilsin", i("cmLikes", 5)) { si("cmLikes", it.coerceIn(1, 30)) }
        c.text("Siyahıdakı hər adam üçün:", 13f, "#D0D0DC", top = 10)
        c.check("Storisinə bax", { b("pStory", true) }, { sb("pStory", it) })
        c.check("   Storisini bəyən", { b("pStoryLike", true) }, { sb("pStoryLike", it) })
        c.check("   Storisinə şərh yaz", { b("pStoryCmt", false) }, { sb("pStoryCmt", it) })
        c.check("1-ci postunu bəyən", { b("pPost", true) }, { sb("pPost", it) })
        c.check("   1-ci postuna şərh yaz", { b("pPostCmt", false) }, { sb("pPostCmt", it) })
        c.pair("Stori baxışı, saniyə (min / max)", i("wMin", 3), i("wMax", 7), { si("wMin", it.coerceAtLeast(1)) }, { si("wMax", it.coerceAtLeast(1)) })
        c.single("Ən çox neçə adamla işlənsin", i("pplMax", 30)) { si("pplMax", it.coerceAtLeast(1)) }
        c.text("Şərh yazmaq üçün Ayarlar-da şablon olmalıdır. Təsdiqlənmiş hesablar, sponsorlu postlar və qadağan yazılı hesablar keçilir. Təsadüfi follow aşağıdakı kartdan idarə olunur.", 11f, note)
        c.buttons("Hashtag ilə START" to onStart)
        return index + 1
    }

    /** Story tabı: hər istifadəçinin storisinə baxdıqdan sonra 1-ci postu. */
    fun firstPostCard(act: Activity, parent: ViewGroup, index: Int): Int {
        val c = Card(act, parent, 8, index = index)
        c.text("Stori baxdıqdan sonra 1-ci post", 14f, head, bold = true, top = 0)
        c.check("Hər istifadəçinin storisinə baxandan sonra 1-ci postunu bəyən", { StoryStore.stpOn }, { StoryStore.stpOn = it })
        c.check("   1-ci postuna şərh yaz", { StoryStore.stpComment }, { StoryStore.stpComment = it })
        c.check("   Foto", { StoryStore.stpPhoto }, { StoryStore.stpPhoto = it })
        c.check("   Video", { StoryStore.stpVideo }, { StoryStore.stpVideo = it })
        c.check("   Reels", { StoryStore.stpReel }, { StoryStore.stpReel = it })
        c.text("Rəqibin izləyiciləri, post bəyənənləri və şərh yazanları mənbələrində işləyir (hər adam üçün ayrıca). \"İzlədiklərim\" mənbəyində stori axını fasiləsiz getdiyi üçün işləmir. Şərh üçün Ayarlar-da şablon olmalıdır.", 11f, note)
        return index + 1
    }

    /** Like tabı: şərh bəyənmə kartı. */
    fun cmLikeCard(act: Activity, parent: ViewGroup, index: Int): Int {
        val c = Card(act, parent, 8, index = index)
        c.text("Şərhləri bəyən", 14f, head, bold = true, top = 0)
        c.check("Bəyənilən postun altındakı şərhləri də bəyən", { StoryStore.lkCmLike }, { StoryStore.lkCmLike = it })
        c.single("Hər postda neçə şərh bəyənilsin", StoryStore.lkCmLikes) { StoryStore.lkCmLikes = it.coerceIn(1, 30) }
        c.text("Post bəyənildikdən sonra şərh pəncərəsi tam açılır və şərhlər arasında bəyənmə düymələrinə basılır. Təsdiqlənmiş və qadağan yazılı hesabların şərhləri keçilir.", 11f, note)
        return index + 1
    }
}
