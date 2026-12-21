package az.audit.manager

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Hashtag / Lokasiya bölməsi.
 *  1) Hashtag səhifəsi (və ya axtarışla tapılan lokasiya səhifəsi) açılır, ilk post açılır.
 *  2) Hər post üçün (ayrı-ayrılıqda seçilir): bəyən, şərh yaz, bəyənən / şərh yazanları topla.
 *  3) Sonda: postların sahiblərinin storisinə bax, toplanan adları (və sahibləri) Follow mühərriki ilə follow et.
 * Təsdiqlənmiş (mavi qalıq) hesablara, sponsorlu postlara və Ərəb/Fars/Rus/Erməni yazılı hesablara toxunulmur.
 */
class TagBot(private val svc: FollowService) {

    private val sec = "tag"
    private val st get() = svc.storyBot
    private var items: List<String> = emptyList()
    private var idx = 0
    private var postsDone = 0
    private val keys = HashSet<String>()
    private val owners = LinkedHashSet<String>()
    private val names = LinkedHashSet<String>()
    private val tileRe = Regex("row (\\d+), column (\\d+)")
    private val headerRe = Regex("^([a-z0-9._]+) posted ", RegexOption.IGNORE_CASE)
    private val picRe = Regex("profile picture of ([a-z0-9._]+)", RegexOption.IGNORE_CASE)
    private val likesRe = Regex("^[\\d.,]+\\s?[kmKM]?\\s+(likes?|beğenme|bəyənmə).*", RegexOption.IGNORE_CASE)

    private fun running() = Store.state == "running" && Store.mode == "tag"
    private fun log(m: String) = DiagLog.log(sec, m)
    private fun status(s: String) { Store.statusText = s; Store.version++ }
    private fun hh() = svc.resources.displayMetrics.heightPixels
    private fun rnd(lo: Int, hi: Int): Int { val a = lo.coerceAtLeast(0); return (a..maxOf(a, hi)).random() }

    private fun later(ms: Long, r: () -> Unit) {
        svc.schedule(ms) {
            try { if (running()) r() } catch (e: Exception) {
                log("XƏTA: ${e.javaClass.simpleName}: ${e.message}")
                svc.finish("Xəta: ${e.javaClass.simpleName}. Diaqnostika düyməsinə basıb faylı göndərin.")
            }
        }
    }

    private fun delayMs(): Long = rnd(StoryStore.tgMin.coerceAtLeast(5), maxOf(StoryStore.tgMin.coerceAtLeast(5), StoryStore.tgMax)) * 1000L

    private fun dump(root: AccessibilityNodeInfo?, name: String) {
        if (root != null) { DiagLog.setNamed(sec, name, Screen.dump(root)); DiagLog.setDump(sec, Screen.dump(root)) }
    }

    // ---------- başlatma ----------
    fun start(): String? {
        items = StoryStore.tgText.split(',', '\n', ';').map { it.trim().removePrefix("#").trim() }.filter { it.isNotEmpty() }
        if (items.isEmpty()) return if (StoryStore.tgKind == "tag") "Hashtag yazın (məs: baku)" else "Lokasiya adını yazın (məs: Baku)"
        if (!(StoryStore.tgLike || StoryStore.tgStory || StoryStore.tgFollow || StoryStore.tgComment || StoryStore.tgFlLikers || StoryStore.tgFlComm)) {
            return "Ən azı bir əməliyyat seçin"
        }
        if (StoryStore.tgComment && StoryStore.cmList().isEmpty()) return "Şərh üçün Ayarlar-da ən azı bir şablon yazın"
        idx = 0; postsDone = 0
        keys.clear(); owners.clear(); names.clear()
        StoryStore.tgPosts = 0; StoryStore.tgLiked = 0; StoryStore.tgStories = 0; StoryStore.tgNames = 0
        StoryStore.cmDone = 0; StoryStore.cmFail = 0
        Recorder.stop()
        svc.keepAwake(true)
        Store.mode = "tag"
        Store.state = "running"
        status("Başlayır")
        log("START ${StoryStore.tgKind} ${items.joinToString(",")} say=${StoryStore.tgCount} " +
            "like=${StoryStore.tgLike} stori=${StoryStore.tgStory} follow=${StoryStore.tgFollow} şərh=${StoryStore.tgComment} " +
            "bəyənənlər=${StoryStore.tgFlLikers} şərh-yazanlar=${StoryStore.tgFlComm}")
        openItem()
        return null
    }

    fun resume() { svc.resume() }

    // ---------- hashtag / lokasiya səhifəsi ----------
    private fun openItem() {
        if (!running()) return
        if (idx >= items.size) { afterPosts(); return }
        postsDone = 0
        keys.clear()
        val item = items[idx]
        if (StoryStore.tgKind == "tag") {
            status("#$item açılır")
            val enc = Uri.encode(item.replace(" ", ""))
            if (!svc.viewUri("https://www.instagram.com/explore/tags/$enc/")) { svc.finish("Instagram tətbiqi quraşdırılmayıb"); return }
            later(7000) { gridStep(0) }
        } else {
            status("Lokasiya axtarılır: $item")
            val li = svc.packageManager.getLaunchIntentForPackage("com.instagram.android")
            if (li == null) { svc.finish("Instagram tətbiqi quraşdırılmayıb"); return }
            li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            svc.startActivity(li)
            later(4500) { locStep(0, 0, item) }
        }
    }

    private fun nextItem(why: String) {
        log("bölmə bitdi: ${items.getOrNull(idx)} — $why")
        idx++
        later(3000) { openItem() }
    }

    // ---------- lokasiya: axtarış → Places → ilk nəticə ----------
    private fun isEdit(n: AccessibilityNodeInfo): Boolean {
        val c = n.className?.toString() ?: ""
        return c.contains("EditText") || c.contains("AutoCompleteTextView") || n.isEditable
    }

    private fun locStep(stage: Int, tries: Int, q: String) {
        val root = svc.rootInActiveWindow
        if (root == null) { later(1500) { locStep(stage, tries, q) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        val r = Rect()
        when (stage) {
            0 -> { // axtarış (kəşf) tabı
                val tab = Screen.ordered(root).firstOrNull { Screen.norm(it.contentDescription) == "search and explore" }
                if (tab != null) { svc.tapAt(tab); later(2500) { locStep(1, 0, q) } }
                else if (tries < 4) { svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); later(1800) { locStep(0, tries + 1, q) } }
                else { dump(root, "tag-loc-0"); failLoc("Axtarış tabı tapılmadı") }
            }
            1 -> { // axtarış sahəsi
                var et = Screen.ordered(root).firstOrNull { isEdit(it) }
                if (et == null) {
                    val bar = Screen.ordered(root).firstOrNull {
                        val t = Screen.norm(it.text); val d = Screen.norm(it.contentDescription); val h = Screen.norm(it.hintText)
                        it.getBoundsInScreen(r)
                        (t == "search" || d == "search" || h == "search" || h.startsWith("search")) && r.top < hh() * 0.25 && r.width() > 0
                    }
                    if (bar != null && tries < 3) { svc.tapAt(bar); later(1800) { locStep(1, tries + 1, q) }; return }
                    if (tries < 3) { later(1500) { locStep(1, tries + 1, q) }; return }
                    dump(root, "tag-loc-1"); failLoc("Axtarış sahəsi tapılmadı"); return
                }
                et.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                et.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                val a = android.os.Bundle()
                a.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, q)
                et.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a)
                later(3000) { locStep(2, 0, q) }
            }
            2 -> { // "Places" tabı
                val tab = Screen.ordered(root).firstOrNull {
                    val t = Screen.norm(it.text); val d = Screen.norm(it.contentDescription)
                    t == "places" || d == "places" || t == "məkanlar" || t == "yerlər" || t == "lokasiyalar"
                }
                if (tab == null) {
                    if (tries < 3) { later(1800) { locStep(2, tries + 1, q) }; return }
                    dump(root, "tag-loc-2"); failLoc("\"Places\" tabı tapılmadı"); return
                }
                svc.tapAt(tab)
                later(3000) { locStep(3, 0, q) }
            }
            else -> { // ilk nəticə
                var tabBottom = 0
                for (n in Screen.ordered(root)) {
                    val t = Screen.norm(n.text)
                    if (t == "places" || t == "məkanlar" || t == "yerlər") { n.getBoundsInScreen(r); tabBottom = maxOf(tabBottom, r.bottom) }
                }
                var best: AccessibilityNodeInfo? = null
                var bestTop = Int.MAX_VALUE
                for (n in Screen.ordered(root)) {
                    if (!n.isClickable) continue
                    n.getBoundsInScreen(r)
                    if (r.top <= tabBottom || r.width() < svc.resources.displayMetrics.widthPixels * 0.5 || r.top > hh() * 0.8) continue
                    val hasText = Screen.ordered(n).any { !(it.text?.toString() ?: "").isBlank() } || !(n.text?.toString() ?: "").isBlank()
                    if (!hasText) continue
                    if (r.top < bestTop) { bestTop = r.top; best = n }
                }
                if (best == null) {
                    if (tries < 3) { later(1800) { locStep(3, tries + 1, q) }; return }
                    dump(root, "tag-loc-3"); failLoc("Lokasiya nəticəsi tapılmadı"); return
                }
                dump(root, "tag-loc-nəticə")
                svc.tapAt(best)
                later(6000) { gridStep(0) }
            }
        }
    }

    private fun failLoc(msg: String) {
        log("LOKASİYA: $msg")
        svc.finish("$msg. Diaqnostika faylını göndərin; mümkünsə QEYD ilə lokasiya axtarışını yazın.")
    }

    // ---------- şəbəkədən ilk post ----------
    private fun gridStep(tries: Int) {
        val root = svc.rootInActiveWindow
        if (root == null) { later(2000) { gridStep(tries) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        val r = Rect()
        val tiles = Screen.ordered(root).mapNotNull { n ->
            val d = Screen.norm(n.contentDescription)
            val m = tileRe.find(d) ?: return@mapNotNull null
            n.getBoundsInScreen(r)
            if (r.width() <= 50 || r.height() <= 50 || r.top < hh() * 0.12 || r.bottom > hh() * 0.97) return@mapNotNull null
            Triple(m.groupValues[1].toInt() * 10 + m.groupValues[2].toInt(), n, d)
        }.sortedBy { it.first }
        val w = svc.resources.displayMetrics.widthPixels
        val tile = tiles.firstOrNull()?.second ?: Screen.ordered(root).firstOrNull { n ->
            n.getBoundsInScreen(r)
            n.isClickable && r.width() in (w / 4)..(w / 2) && r.height() in (w / 4)..(w / 2) && r.top > hh() * 0.2 && r.bottom < hh() * 0.97
        }
        if (tile == null) {
            if (tries >= 8) {
                dump(root, "tag-grid-yox")
                nextItem("şəbəkə tapılmadı")
                return
            }
            if (tries == 2) dump(root, "tag-grid-yox")
            if (tries % 2 == 1) svc.swipeFrac(0.72f, 0.45f, 400)
            later(2000) { gridStep(tries + 1) }
            return
        }
        dump(root, "tag-grid")
        log("ilk post açılır")
        if (tries % 2 == 0) svc.tapAt(tile) else svc.clickNode(tile)
        later(4000) { postLoop(0, 0) }
    }

    // ---------- postlar arasında gəzmə ----------
    private fun heartNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val r = Rect()
        return Screen.ordered(root).filter {
            val d = Screen.norm(it.contentDescription)
            (d == "like" || d == "liked" || d == "unlike") && it.isVisibleToUser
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

    private fun swipeNext(n: Int, stall: Int) {
        svc.swipeFrac(0.82f, 0.22f, 500 + rnd(0, 250).toLong())
        later(2500L + rnd(0, 1500)) { postLoop(n + 1, stall) }
    }

    private fun postLoop(n: Int, stall: Int) {
        val root = svc.rootInActiveWindow
        if (root == null) { later(2000) { postLoop(n, stall) }; return }
        if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
        if (StoryStore.tgCount > 0 && postsDone >= StoryStore.tgCount) { nextItem("say tamamlandı ($postsDone post)"); return }
        if (n > StoryStore.tgCount.coerceAtLeast(5) * 4 + 20 || stall >= 4) { nextItem("postlar bitdi ($postsDone post)"); return }
        val hearts = heartNodes(root)
        if (n == 0) dump(root, "tag-post-0")
        val heart = hearts.firstOrNull()
        if (heart == null) { swipeNext(n, stall + 1); return }
        val media = st.feedMedia(root, heart)
        if (media == null) { swipeNext(n, stall + 1); return }
        val key = media.substringBefore(",").trim()
        if (!keys.add(key)) { swipeNext(n, stall + 1); return }
        if (st.feedBlocked(root, heart, media)) { log("post keçildi (qadağa qaydası): $key"); swipeNext(n, 0); return }
        val owner = ownerOf(root, heart)
        if (owner != null && Rules.hasBlockedScript(owner)) { swipeNext(n, 0); return }
        postsDone++
        StoryStore.tgPosts++
        StoryStore.version++
        status("${items[idx]}: post $postsDone/${StoryStore.tgCount}")
        log("post $postsDone: ${owner ?: "?"} — $key")
        val r = Rect(); heart.getBoundsInScreen(r)
        val y = r.centerY()

        fun finishPost() {
            if (owner != null) {
                if (StoryStore.tgStory) owners.add(owner)
                if (StoryStore.tgFollow) names.add(owner)
            }
            StoryStore.tgNames = names.size
            later(delayMs()) { swipeNext(n, 0) }
        }
        fun collect() {
            if (!StoryStore.tgFlLikers && !StoryStore.tgFlComm) { finishPost(); return }
            collectNames(y, StoryStore.tgFlLikers, StoryStore.tgFlComm) { finishPost() }
        }
        fun comment() {
            if (!StoryStore.tgComment) { collect(); return }
            val rt = svc.rootInActiveWindow
            if (rt == null) { collect(); return }
            val rr = Rect()
            val anchor = Screen.ordered(rt).firstOrNull {
                val d = Screen.norm(it.contentDescription)
                if (d != "unlike" && d != "liked" && d != "like") false else { it.getBoundsInScreen(rr); Math.abs(rr.centerY() - y) < 260 }
            }
            val btn = svc.commentWriter.commentButtonNear(rt, anchor)
            svc.commentWriter.write(btn) { ok -> log(if (ok) "şərh yazıldı" else "şərh yazılmadı"); later(1000) { collect() } }
        }
        if (StoryStore.tgLike && Screen.norm(heart.contentDescription) == "like") {
            svc.tapAt(heart)
            StoryStore.tgLiked++
            later(1900) { comment() }
        } else comment()
    }

    /** Postun bəyənənlərini və/və ya şərh yazanlarını [names]-ə toplayır, sonra post ekranına qayıdır. */
    private fun collectNames(y: Int, likers: Boolean, commenters: Boolean, done: () -> Unit) {
        fun readList(isComments: Boolean, tries: Int, after: () -> Unit) {
            val root = svc.rootInActiveWindow
            if (root == null) { later(1500) { readList(isComments, tries, after) }; return }
            if (svc.containsAny(root, FollowService.BLOCK)) { svc.safetyStop(); return }
            if (tries == 0 && svc.expandSheet(root)) { later(1600) { readList(isComments, 0, after) }; return }
            val u = if (isComments) Screen.commentUsers(root, hh()) else Screen.users(root, hh())
            var added = 0
            for (nm in u.all) {
                if (Rules.hasBlockedScript(nm)) continue
                if (names.size >= 5000) break
                if (names.add(nm)) added++
            }
            StoryStore.tgNames = names.size
            val got = u.all.size
            if (tries == 0) dump(root, if (isComments) "tag-serh-siyahi" else "tag-beyenen-siyahi")
            if (added < StoryStore.tgPerPost && tries < 3 && got > 0) {
                svc.swipeFrac(0.75f, 0.42f, 450)
                later(2000) { readList(isComments, tries + 1, after) }
                return
            }
            log("${if (isComments) "şərh yazanlar" else "bəyənənlər"}: toplanan ad ${names.size}")
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            later(1500) { after() }
        }
        fun doComments() {
            if (!commenters) { done(); return }
            val rt = svc.rootInActiveWindow
            val rr = Rect()
            val anchor = rt?.let { r0 -> Screen.ordered(r0).firstOrNull {
                val d = Screen.norm(it.contentDescription)
                if (d != "unlike" && d != "liked" && d != "like") false else { it.getBoundsInScreen(rr); Math.abs(rr.centerY() - y) < 260 }
            } }
            val btn = if (rt != null) svc.commentWriter.commentButtonNear(rt, anchor) else null
            if (btn == null) { log("şərh düyməsi tapılmadı (adlar üçün)"); done(); return }
            svc.tapAt(btn)
            later(2600) { readList(true, 0) { done() } }
        }
        if (!likers) { doComments(); return }
        val rt = svc.rootInActiveWindow
        val r = Rect()
        val lk = rt?.let { r0 -> Screen.ordered(r0).firstOrNull {
            val t = it.text?.toString() ?: ""; val d = it.contentDescription?.toString() ?: ""
            if (!(likesRe.matches(t.trim()) || likesRe.matches(d.trim()) || d.lowercase().startsWith("liked by"))) false
            else { it.getBoundsInScreen(r); r.top >= y - 40 && r.top <= y + 500 }
        } }
        if (lk == null) { log("bəyənənlər düyməsi tapılmadı"); doComments(); return }
        svc.tapAt(lk)
        later(2600) { readList(false, 0) { later(500) { doComments() } } }
    }

    // ---------- postlardan sonra: storilər, follow ----------
    private fun afterPosts() {
        log("postlar bitdi: post=${StoryStore.tgPosts} bəyənmə=${StoryStore.tgLiked} toplanan=${names.size} sahib=${owners.size}")
        storiesPass(0, owners.toList())
    }

    private fun storiesPass(i: Int, list: List<String>) {
        if (!running()) return
        if (!StoryStore.tgStory || i >= list.size) { followPass(); return }
        val name = list[i]
        status("@$name storisi (${i + 1}/${list.size})")
        st.engageUser(name, true, false, false, false, true, rnd(3, 7)) {
            StoryStore.tgStories++
            later(delayMs()) { storiesPass(i + 1, list) }
        }
    }

    private fun followPass() {
        val list = names.toList()
        val summary = "Bitdi: ${StoryStore.tgPosts} post, ${StoryStore.tgLiked} bəyənmə, ${StoryStore.cmDone} şərh, ${StoryStore.tgStories} stori"
        if (list.isEmpty()) { svc.finish(summary); return }
        log("follow mərhələsi: ${list.size} ad")
        DiagLog.log(sec, summary + ", follow: ${list.size}")
        svc.startFollowNames(list)
    }
}
