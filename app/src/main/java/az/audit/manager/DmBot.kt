package az.audit.manager

import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Mesaj silmə: Mesajlar (DM) gələn qutusunu açır, söhbətin üstünə uzun basır, menyudan "Sil" seçir,
 * təsdiq pəncərəsində təsdiq düyməsinə basır. Silinmə yalnız sizin gələn qutunuzdan olur.
 * Qeydə əsaslanır (Türk dili): uzun basış → [Hatırlatma koy, Organize et, ..., Sil, Sessize al] → "Kaldır".
 * Mətn diaqnostikaya düşmür: ekran qeydləri yalnız interfeys sözləri ilə, ad və mesajlar maskalanır.
 */
class DmBot(private val svc: FollowService) {
    private val sec = "dm"
    private var resumer: () -> Unit = {}
    private val skipKeys = HashSet<String>()
    private var openTaps = 0
    private var firstDump = true

    private val messageTabWords = setOf("message", "messages", "mesaj", "mesajlar", "messenger", "direct", "сообщения", "сообщение", "nachrichten", "messaggi", "mensajes", "mensagens")
    private val newMsgWords = setOf("new message", "yeni mesaj", "новое сообщение", "neue nachricht", "nuovo messaggio", "nuevo mensaje")
    private val deleteWords = setOf("delete", "sil", "удалить", "löschen", "supprimer", "eliminar", "elimina", "excluir", "verwijderen", "usuń")
    private val confirmWords = setOf("kaldır", "remove", "delete", "sil", "удалить", "entfernen", "löschen", "supprimer", "eliminar", "remover", "rimuovi", "elimina", "excluir")
    private val cancelWords = setOf("iptal", "cancel", "отмена", "ləğv et", "ləğv", "cancelar", "annuler", "abbrechen", "annulla", "not now", "vazgeç")

    private val vocab: Set<String> = messageTabWords + newMsgWords + deleteWords + confirmWords + cancelWords + setOf(
        "mute", "block", "report", "mark as unread", "add label", "organize", "remind me", "all", "primary", "general", "requests",
        "tümü", "birincil", "genel", "i̇stekler", "istekler", "hatırlatma koy", "organize et", "okunmadı olarak işaretle",
        "etiket ekle", "engelle", "sessize al", "home", "reels", "search and explore", "profile", "ana sayfa", "profil", "ara ve keşfet",
        "back", "options", "seçenekler", "geri"
    )

    private fun running() = Store.state == "running" && Store.mode == "dm"
    private fun log(m: String) = DiagLog.log(sec, m)

    private fun later(ms: Long, r: () -> Unit) {
        resumer = r
        svc.schedule(ms) {
            try { r() } catch (e: Exception) {
                log("XƏTA: ${e.javaClass.simpleName}: ${e.message}")
                svc.finish("Xəta: ${e.javaClass.simpleName}. Diaqnostika düyməsinə basıb faylı göndərin.")
            }
        }
    }

    private fun status(s: String) { Store.statusText = s; Store.version++ }

    private fun delayMs(): Long {
        val lo = StoryStore.dmMin.coerceAtLeast(2)
        val hi = maxOf(lo, StoryStore.dmMax)
        return (lo + Math.random() * (hi - lo)).toLong() * 1000L
    }

    // ----- ekran oxuma (bütün pəncərələr: menyu ayrı pəncərə ola bilər) -----
    private fun allRoots(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        svc.rootInActiveWindow?.let { out.add(it) }
        try {
            for (w in svc.windows) {
                val r = w.root ?: continue
                if (out.none { it == r }) out.add(r)
            }
        } catch (e: Exception) { }
        return out
    }

    private val tokRe = Regex("(t|d|hint)=\"([^\"]*)\"")
    private fun safeDump(roots: List<AccessibilityNodeInfo>, name: String) {
        val sb = StringBuilder()
        for (r in roots) sb.append(Screen.dump(r, 400)).append("--- pəncərə ---\n")
        val clean = tokRe.replace(sb.toString()) { m ->
            val v = m.groupValues[2]
            if (v.trim().lowercase() in vocab) m.value else "${m.groupValues[1]}=\"<…>\""
        }
        DiagLog.setNamed(sec, name, clean)
        DiagLog.setDump(sec, clean)
    }

    private fun isClickableUp(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var x: AccessibilityNodeInfo? = n
        var k = 0
        while (x != null && !x.isClickable && k < 4) { x = x.parent; k++ }
        return if (x != null && x.isClickable) x else null
    }

    private fun tap(n: AccessibilityNodeInfo, alt: Boolean) {
        if (alt) { val c = isClickableUp(n); if (c != null) { svc.clickNode(c); return } }
        svc.tapAt(n)
    }

    private fun longPress(n: AccessibilityNodeInfo, alt: Boolean) {
        if (!alt && n.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return
        val r = Rect(); n.getBoundsInScreen(r)
        val p = Path(); p.moveTo(r.exactCenterX(), r.exactCenterY())
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 900)).build()
        svc.dispatchGesture(g, null, null)
    }

    // ----- gələn qutusunun sətirləri -----
    private class Row(val node: AccessibilityNodeInfo, val name: String, val top: Int)

    private fun rows(roots: List<AccessibilityNodeInfo>): List<Row> {
        val dm = svc.resources.displayMetrics
        val w = dm.widthPixels; val h = dm.heightPixels
        val r = Rect()
        val out = ArrayList<Row>()
        for (root in roots) for (n in Screen.ordered(root)) {
            if (!n.isClickable || !n.isLongClickable) continue
            n.getBoundsInScreen(r)
            if (r.width() < w * 0.85 || r.height() < 140 || r.height() > 460) continue
            if (r.top < h * 0.15 || r.centerY() > h * 0.88 || r.bottom <= r.top) continue
            val name = rowName(n) ?: continue
            out.add(Row(n, name, r.top))
        }
        return out.sortedBy { it.top }
    }

    private fun rowName(n: AccessibilityNodeInfo): String? {
        for (x in Screen.ordered(n)) {
            val t = x.text?.toString()?.trim() ?: ""
            if (t.isNotEmpty() && x.className?.toString()?.endsWith("TextView") == true) return t
        }
        val d = n.contentDescription?.toString()?.trim() ?: ""
        if (d.isNotEmpty()) return d.substringBefore(",").trim().ifEmpty { null }
        return null
    }

    private fun messageTab(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val h = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        for (root in roots) for (n in Screen.ordered(root)) {
            val d = Screen.norm(n.contentDescription)
            if (d !in messageTabWords) continue
            n.getBoundsInScreen(r)
            if (r.width() > 0 && r.centerY() > h * 0.80) return n
        }
        return null
    }

    private fun inInbox(roots: List<AccessibilityNodeInfo>): Boolean {
        if (rows(roots).isNotEmpty()) return true
        val tab = messageTab(roots)
        if (tab != null && tab.isSelected) return true
        return roots.any { root -> Screen.ordered(root).any { Screen.norm(it.contentDescription) in newMsgWords || Screen.norm(it.text) in newMsgWords } }
    }

    // ----- başlat -----
    fun start(): String? {
        skipKeys.clear(); openTaps = 0; firstDump = true
        StoryStore.dmDone = 0; StoryStore.dmFail = 0; StoryStore.dmSkip = 0
        Store.mode = "dm"
        Store.state = "running"
        status("Instagram açılır")
        log("START say=${StoryStore.dmCount} gecikmə=${StoryStore.dmMin}-${StoryStore.dmMax}s qoruma=${StoryStore.dmKeep.split(',', '\n').count { it.isNotBlank() }} ad")
        val li = svc.packageManager.getLaunchIntentForPackage("com.instagram.android")
        if (li == null) { svc.finish("Instagram tətbiqi quraşdırılmayıb"); return null }
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        svc.startActivity(li)
        later(5000) { openInbox(0) }
        return null
    }

    private fun openInbox(tries: Int) {
        if (!running()) return
        val roots = allRoots()
        if (roots.isNotEmpty() && inInbox(roots)) {
            log("mesajlar açıqdır")
            later(1200) { loop(0, 0) }
            return
        }
        if (tries >= 10) {
            if (roots.isNotEmpty()) safeDump(roots, "dm-acilmadi")
            svc.finish("Mesajlar bölməsi açılmadı. Diaqnostika düyməsinə basıb faylı göndərin. Mesajları özünüz açıb da START basa bilərsiniz.")
            return
        }
        status("Mesajlar açılır (${tries + 1}/10)")
        val tab = messageTab(roots)
        if (tab != null) {
            log("Mesaj tabı basılır")
            tap(tab, openTaps % 2 == 1); openTaps++
            later(3000) { openInbox(tries + 1) }
            return
        }
        if (tries == 3 || tries == 6) svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        later(2500) { openInbox(tries + 1) }
    }

    // ----- əsas dövr -----
    private fun protectedName(name: String): Boolean {
        val l = name.lowercase()
        return StoryStore.dmKeep.split(',', '\n').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.any { l.contains(it) }
    }

    private fun loop(scrolls: Int, stall: Int) {
        if (!running()) return
        if (StoryStore.dmCount > 0 && StoryStore.dmDone >= StoryStore.dmCount) {
            svc.finish("Bitdi: ${StoryStore.dmDone} söhbət silindi"); return
        }
        val roots = allRoots()
        if (roots.isEmpty()) { later(2000) { loop(scrolls, stall) }; return }
        if (!inInbox(roots)) {
            if (stall >= 3) {
                safeDump(roots, "dm-siyahi-itdi")
                svc.finish("Mesaj siyahısı itdi (${StoryStore.dmDone} silindi). Diaqnostika faylını göndərin."); return
            }
            svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            later(1800) { openInbox(5); }
            return
        }
        val list = rows(roots)
        if (firstDump && list.isNotEmpty()) { firstDump = false; safeDump(roots, "dm-siyahi") }
        if (list.isEmpty()) {
            if (stall >= 3) { svc.finish("Silinəcək söhbət qalmadı: ${StoryStore.dmDone} silindi"); return }
            later(2000) { loop(scrolls, stall + 1) }
            return
        }
        var next: Row? = null
        for (rw in list) {
            val key = rw.name
            if (key in skipKeys) continue
            if (protectedName(rw.name)) {
                skipKeys.add(key); StoryStore.dmSkip++; StoryStore.version++
                log("qorunur, keçilir: <ad>")
                continue
            }
            next = rw; break
        }
        if (next == null) {
            // görünənlərin hamısı keçilənlərdir: aşağı sürüşdürüb davam
            if (stall >= 4 || scrolls >= 120) {
                svc.finish("Silinəcək söhbət qalmadı: ${StoryStore.dmDone} silindi, ${StoryStore.dmSkip} qorunan/keçilən"); return
            }
            svc.swipeFrac(0.80f, 0.34f, 550)
            later(2000) { loop(scrolls + 1, stall + 1) }
            return
        }
        val target: Row = next
        val before = list.count { it.name == target.name }
        status("Silinir: ${StoryStore.dmDone + 1}${if (StoryStore.dmCount > 0) "/${StoryStore.dmCount}" else ""}")
        log("silmə cəhdi (${StoryStore.dmDone + 1})")
        longPress(target.node, false)
        later(1700) { menuStep(target.name, before, 0, scrolls) }
    }

    private fun findDelete(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val r = Rect()
        for (root in roots) {
            if (findCancel(listOf(root)) != null) continue // bu təsdiq pəncərəsidir
            for (n in Screen.ordered(root)) {
                val d = Screen.norm(n.contentDescription); val t = Screen.norm(n.text)
                if (d !in deleteWords && t !in deleteWords) continue
                n.getBoundsInScreen(r)
                if (r.width() > 30 && r.height() > 30 && (isClickableUp(n) != null)) return n
            }
        }
        return null
    }

    private fun findCancel(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val r = Rect()
        for (root in roots) for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
            if ((t in cancelWords || d in cancelWords) && n.isClickable) {
                n.getBoundsInScreen(r)
                if (r.width() > 30 && r.height() > 30) return n
            }
        }
        return null
    }

    private fun findConfirm(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val r = Rect()
        for (root in roots) {
            if (findCancel(listOf(root)) == null) continue
            for (n in Screen.ordered(root)) {
                val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
                if (!(t in confirmWords || d in confirmWords) || !n.isClickable) continue
                n.getBoundsInScreen(r)
                if (r.width() > 30 && r.height() > 30) return n
            }
        }
        return null
    }

    private fun menuStep(name: String, before: Int, tries: Int, scrolls: Int) {
        if (!running()) return
        val roots = allRoots()
        val del = findDelete(roots)
        if (del == null) {
            if (tries < 2) {
                if (tries == 1) { // uzun basış alınmayıb: jestlə yenidən
                    val rw = rows(roots).firstOrNull { it.name == name }
                    if (rw != null) longPress(rw.node, true)
                }
                later(1500) { menuStep(name, before, tries + 1, scrolls) }
                return
            }
            fail("Menyuda Sil tapılmadı", name, roots, "dm-menyu-yox", scrolls)
            return
        }
        if (tries >= 0 && StoryStore.dmDone == 0) safeDump(roots, "dm-menyu")
        tap(del, false)
        later(1500) { confirmStep(name, before, 0, scrolls) }
    }

    private fun confirmStep(name: String, before: Int, tries: Int, scrolls: Int) {
        if (!running()) return
        val roots = allRoots()
        val conf = findConfirm(roots)
        if (conf != null) {
            if (StoryStore.dmDone == 0 && tries == 0) safeDump(roots, "dm-tesdiq")
            log("təsdiq basılır")
            tap(conf, tries % 2 == 1)
            later(2000) { verifyStep(name, before, 0, scrolls) }
            return
        }
        if (tries < 2) { later(1200) { confirmStep(name, before, tries + 1, scrolls) }; return }
        // təsdiq pəncərəsi görünmədi: bəlkə birbaşa silinib
        verifyStep(name, before, 0, scrolls)
    }

    private fun verifyStep(name: String, before: Int, tries: Int, scrolls: Int) {
        if (!running()) return
        val roots = allRoots()
        val still = findCancel(roots) != null
        val now = rows(roots).count { it.name == name }
        if (!still && roots.isNotEmpty() && now < before) {
            StoryStore.dmDone++
            StoryStore.version++
            log("söhbət silindi (${StoryStore.dmDone})")
            if (StoryStore.dmDone == 1) safeDump(roots, "dm-sonra")
            if (StoryStore.dmCount > 0 && StoryStore.dmDone >= StoryStore.dmCount) {
                svc.finish("Bitdi: ${StoryStore.dmDone} söhbət silindi"); return
            }
            later(delayMs()) { loop(scrolls, 0) }
            return
        }
        if (tries < 2) { later(1500) { verifyStep(name, before, tries + 1, scrolls) }; return }
        fail("Silinmə təsdiqlənmədi", name, roots, "dm-fail", scrolls)
    }

    private fun fail(msg: String, name: String, roots: List<AccessibilityNodeInfo>, dumpName: String, scrolls: Int) {
        StoryStore.dmFail++
        StoryStore.version++
        skipKeys.add(name)
        log("PROBLEM: $msg")
        if (roots.isNotEmpty()) safeDump(roots, dumpName)
        svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        if (StoryStore.dmFail >= 6 && StoryStore.dmFail > StoryStore.dmDone) {
            svc.finish("Çox xəta: söhbət silinmir. Diaqnostika faylını göndərin."); return
        }
        later(delayMs()) { loop(scrolls, 0) }
    }

    fun resume() {
        log("DAVAM edildi")
        val r = resumer
        svc.schedule(600) { r() }
    }
}
