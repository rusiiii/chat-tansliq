package az.audit.manager

import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Post linkindən toplanmış istifadəçilərə (bəyənən / şərh yazan) şəxsi mesaj göndərir.
 * Hər istifadəçi: profil açılır → "Message" düyməsi → yazı sahəsinə mətn → Send düyməsi.
 * Qeyd faylındakı ardıcıllığa uyğundur. Bir istifadəçiyə yalnız bir dəfə yazılır (yadda saxlanır).
 */
class SendBot(private val svc: FollowService) {
    private val sec = "send"
    private var queue: List<String> = emptyList()
    private var idx = 0
    private var resumer: () -> Unit = {}
    private var firstDump = true
    private var dumpedOpenNoBtn = false
    private var skipPriv = 0
    private var skipGender = 0
    private var skipNoBtn = 0
    private var skipOther = 0

    private val msgWords = setOf("message", "mesaj", "mesaj göndər", "mesaj gönder", "mesaj yaz", "сообщение", "nachricht", "enviar mensaje", "message ")
    private val sendWords = setOf("send", "göndər", "gönder", "отправить", "senden", "enviar", "envoyer")
    private val optionWords = setOf("options", "more options", "seçimlər", "seçenekler", "daha çox", "параметры", "ещё", "more")
    private val menuSendWords = listOf("send message", "mesaj göndər", "mesaj gönder", "отправить сообщение", "nachricht senden", "enviar mensaje")
    private val privWords = listOf("this account is private", "this profile is private", "bu hesab gizlidir", "bu profil gizlidir", "hesab gizlidir", "bu hesap gizli", "закрытый")
    private val vocab = setOf(
        "message", "message…", "send", "back", "camera", "gallery", "stickers", "follow", "following", "requested",
        "video call", "audio call", "options", "posts", "followers", "grid view", "reels", "reposted", "photos of you",
        "profile picture", "share profile", "about this account", "hide your story", "copy profile url", "share this profile",
        "qr code", "send message", "restrict", "block", "report", "unfollow", "mute", "mesaj", "göndər", "izlə", "geri", "sticker"
    )
    private val tokRe = Regex("(t|d|hint)=\"([^\"]*)\"")

    private fun running() = Store.state == "running" && Store.mode == "send"
    private fun log(m: String) = DiagLog.log(sec, m)
    private fun status(s: String) { Store.statusText = s; Store.version++ }

    private fun later(ms: Long, r: () -> Unit) {
        resumer = r
        svc.schedule(ms) {
            try { r() } catch (e: Exception) {
                log("XƏTA: ${e.javaClass.simpleName}: ${e.message}")
                svc.finish("Xəta: ${e.javaClass.simpleName}. Diaqnostika düyməsinə basıb faylı göndərin.")
            }
        }
    }

    private fun delayMs(): Long {
        val lo = StoryStore.smMin.coerceAtLeast(10)
        val hi = maxOf(lo, StoryStore.smMax)
        return (lo + Math.random() * (hi - lo)).toLong() * 1000L
    }

    private fun allRoots(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        svc.rootInActiveWindow?.let { out.add(it) }
        try { for (w in svc.windows) { val r = w.root ?: continue; if (out.none { it == r }) out.add(r) } } catch (e: Exception) { }
        return out
    }

    /** Diaqnostika üçün ekran: yalnız interfeys sözləri qalır, istifadəçi adları/mətnlər gizlədilir. */
    private fun safeDump(roots: List<AccessibilityNodeInfo>, name: String) {
        if (roots.isEmpty()) return
        val sb = StringBuilder()
        for (r in roots) sb.append(Screen.dump(r, 400)).append("--- pəncərə ---\n")
        val clean = tokRe.replace(sb.toString()) { m ->
            val v = m.groupValues[2]
            if (v.trim().lowercase() in vocab) m.value else "${m.groupValues[1]}=\"<…>\""
        }
        DiagLog.setNamed(sec, name, clean); DiagLog.setDump(sec, clean)
    }

    fun start(names: List<String>): String? {
        val fresh = names.filter { !StoryStore.smWas(it) }
        if (fresh.isEmpty()) {
            svc.finish("Mesaj göndəriləcək yeni istifadəçi tapılmadı (${names.size} nəfərin hamısına əvvəl yazılıb)")
            return null
        }
        queue = fresh; idx = 0; firstDump = true; dumpedOpenNoBtn = false
        skipPriv = 0; skipGender = 0; skipNoBtn = 0; skipOther = 0
        StoryStore.smDone = 0; StoryStore.smFail = 0; StoryStore.smSkip = 0
        Store.mode = "send"
        Store.state = "running"
        log("START toplanan=${names.size} yeni=${fresh.size} say=${StoryStore.smCount} gecikmə=${StoryStore.smMin}-${StoryStore.smMax}s")
        status("Mesaj göndərilir: ${fresh.size} nəfər")
        later(1500) { nextUser() }
        return null
    }

    private fun finishUp() {
        svc.finish(
            "Bitdi: ${StoryStore.smDone} mesaj göndərildi, ${StoryStore.smSkip} keçildi " +
                "(qapalı/Message yox: ${skipPriv + skipNoBtn}, cins: $skipGender, digər: $skipOther), ${StoryStore.smFail} problem"
        )
    }

    private fun nextUser() {
        if (!running()) return
        if (StoryStore.smCount > 0 && StoryStore.smDone >= StoryStore.smCount) { finishUp(); return }
        if (Limits.full("dm")) { Limits.report("dm"); log("mesaj limiti doldu, dayanır"); finishUp(); return }
        if (idx >= queue.size) { finishUp(); return }
        val name = queue[idx++]
        status("Mesaj: ${StoryStore.smDone}/${StoryStore.smCount} (@$name)")
        log("profil: @$name (${idx}/${queue.size})")
        if (!svc.viewUri("https://www.instagram.com/_u/$name")) { svc.finish("Instagram tətbiqi quraşdırılmayıb"); return }
        later(6000) { profileStep(name, 0) }
    }

    private fun skip(name: String, why: String) {
        StoryStore.smSkip++; Store.version++
        log("keçildi @$name: $why")
        later(2500) { nextUser() }
    }

    private fun fail(name: String, why: String, roots: List<AccessibilityNodeInfo>, dumpName: String) {
        StoryStore.smFail++; Store.version++
        log("PROBLEM @$name: $why")
        safeDump(roots, dumpName)
        if (svc.imeVisible()) svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        if (StoryStore.smFail >= 5 && StoryStore.smFail > StoryStore.smDone) {
            svc.finish("Çox xəta: mesaj göndərilmir. Diaqnostika faylını göndərin."); return
        }
        later(5000) { nextUser() }
    }

    /** Daimi qayda: Ərəb/Fars, Kiril, Erməni yazısı profilin yuxarı hissəsində varsa. */
    private fun blocked(roots: List<AccessibilityNodeInfo>): Boolean {
        val hh = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        for (root in roots) for (n in Screen.ordered(root)) {
            val t = n.text?.toString(); val d = n.contentDescription?.toString()
            if (!Rules.hasBlockedScript(t) && !Rules.hasBlockedScript(d)) continue
            n.getBoundsInScreen(r)
            if (r.top < hh * 0.45) return true
        }
        return false
    }

    private fun textsAbove(roots: List<AccessibilityNodeInfo>, btn: AccessibilityNodeInfo?): List<String> {
        val br = Rect()
        if (btn != null) btn.getBoundsInScreen(br) else br.top = (svc.resources.displayMetrics.heightPixels * 0.5).toInt()
        val r = Rect()
        val out = ArrayList<String>()
        for (root in roots) for (n in Screen.ordered(root)) {
            val t = n.text?.toString() ?: continue
            if (t.isBlank()) continue
            n.getBoundsInScreen(r)
            if (r.top < br.top) out.add(t)
        }
        return out
    }

    private fun isPrivate(roots: List<AccessibilityNodeInfo>): Boolean =
        roots.any { root -> Screen.ordered(root).any { n -> val t = Screen.norm(n.text); privWords.any { t.startsWith(it) } } }

    /** Profilin başlığındakı "Message" düyməsi (aşağıdakı Message tabı ilə qarışmasın). */
    private fun messageButton(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val dm = svc.resources.displayMetrics
        val r = Rect()
        for (root in roots) for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
            if (t !in msgWords && d !in msgWords) continue
            var c: AccessibilityNodeInfo = n
            var up = 0
            while (!c.isClickable && up < 3) { c = c.parent ?: break; up++ }
            if (!c.isClickable) continue
            c.getBoundsInScreen(r)
            if (r.top > dm.heightPixels * 0.6 || r.width() < dm.widthPixels * 0.2 || r.height() <= 0) continue
            return c
        }
        return null
    }

    /** Profilin yuxarı sağındakı ⋮ (Options) düyməsi. */
    private fun optionsButton(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val dm = svc.resources.displayMetrics
        val r = Rect()
        for (root in roots) for (n in Screen.ordered(root)) {
            val d = Screen.norm(n.contentDescription); val t = Screen.norm(n.text)
            if (d !in optionWords && t !in optionWords) continue
            var c: AccessibilityNodeInfo = n
            var up = 0
            while (!c.isClickable && up < 3) { c = c.parent ?: break; up++ }
            if (!c.isClickable) continue
            c.getBoundsInScreen(r)
            if (r.top > dm.heightPixels * 0.2 || r.centerX() < dm.widthPixels * 0.75 || r.width() <= 0) continue
            return c
        }
        return null
    }

    /** ⋮ menyusunda "Send message" bəndi (ayrıca pəncərədə açılır). */
    private fun menuStep(name: String, tries: Int, priv: Boolean) {
        if (!running()) return
        val roots = allRoots()
        if (roots.any { svc.containsAny(it, FollowService.BLOCK) }) { svc.safetyStop(); return }
        val r = Rect()
        var item: AccessibilityNodeInfo? = null
        for (root in roots) {
            for (n in Screen.ordered(root)) {
                val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
                if (menuSendWords.none { t == it || d == it }) continue
                var c: AccessibilityNodeInfo = n
                var up = 0
                while (!c.isClickable && up < 3) { c = c.parent ?: break; up++ }
                if (!c.isClickable) continue
                c.getBoundsInScreen(r)
                if (r.width() > 30 && r.height() > 30) { item = c; break }
            }
            if (item != null) break
        }
        if (item == null) {
            if (tries < 2) { later(1200) { menuStep(name, tries + 1, priv) }; return }
            safeDump(roots, "send-menyu-yox")
            svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            if (priv) skipPriv++ else skipNoBtn++
            skip(name, "menyuda Send message yoxdur")
            return
        }
        if (tries == 0 && StoryStore.smDone == 0) safeDump(roots, "send-menyu")
        log("Send message bəndi basılır")
        svc.tapAt(item)
        later(3500) { composerStep(name, 0, null) }
    }

    private fun profileStep(name: String, tries: Int) {
        if (!running()) return
        val roots = allRoots()
        if (roots.any { svc.containsAny(it, FollowService.BLOCK) }) { svc.safetyStop(); return }
        val onProfile = roots.any { svc.containsAny(it, listOf(name.lowercase())) }
        if (!onProfile) {
            if (tries < 3) { later(2500) { profileStep(name, tries + 1) }; return }
            fail(name, "profil açılmadı", roots, "send-profil-acilmadi"); return
        }
        if (blocked(roots)) { skipOther++; skip(name, "Qadağan olunmuş yazı"); return }
        val hh0 = svc.resources.displayMetrics.heightPixels
        if (roots.any { Rules.verifiedAbove(it, (hh0 * 0.45).toInt()) }) { skipOther++; skip(name, "təsdiqlənmiş hesab (keçildi)"); return }
        val btn = messageButton(roots)
        if (btn == null && tries < 2) { later(2000) { profileStep(name, tries + 1) }; return }  // profil tam yüklənsin
        val priv = isPrivate(roots)
        // açıq / qapalı seçimi (Message düyməsini gözləmədən, vaxta qənaət üçün)
        if (priv && !StoryStore.smPrivate) { skipPriv++; skip(name, "qapalı profil (seçimə görə keçildi)"); return }
        if (!priv && !StoryStore.smOpen) { skipOther++; skip(name, "açıq profil (seçimə görə keçildi)"); return }
        // cins seçimi: Message düyməsindən (yoxdursa profilin yuxarı hissəsindən) yuxarıdakı mətnlər
        if (StoryStore.smGender != "all") {
            val g = Names.detect(textsAbove(roots, btn))
            if (g == null) { skipGender++; skip(name, "cins təyin edilmədi (keçildi)"); return }
            if (g != StoryStore.smGender) { skipGender++; skip(name, "cins uyğun deyil (keçildi)"); return }
        }
        if (btn == null) {
            if (tries < 2) { later(2000) { profileStep(name, tries + 1) }; return }
            // Message düyməsi yoxdur (qapalı profil və s.): ⋮ menyusu → "Send message"
            val opt = optionsButton(roots)
            if (opt != null) {
                log("Message düyməsi yoxdur, ⋮ menyusu açılır")
                if (firstDump) { firstDump = false; safeDump(roots, "send-profil-yox") }
                svc.tapAt(opt)
                later(1800) { menuStep(name, 0, priv) }
                return
            }
            if (priv) skipPriv++ else skipNoBtn++
            if (!priv && !dumpedOpenNoBtn) { dumpedOpenNoBtn = true; safeDump(roots, "send-profil-yox-aciq") }
            skip(name, "Message və ⋮ düyməsi tapılmadı")
            return
        }
        log("Message düyməsi basılır")
        svc.tapAt(btn)
        later(3500) { composerStep(name, 0, btn) }
    }

    private fun findInput(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        for (root in roots) {
            Screen.findEditText(root)?.let { return it }
            for (n in Screen.ordered(root)) if (n.isEditable) return n
        }
        return null
    }

    private fun composerStep(name: String, tries: Int, btn: AccessibilityNodeInfo?) {
        if (!running()) return
        val roots = allRoots()
        if (roots.any { svc.containsAny(it, FollowService.BLOCK) }) { svc.safetyStop(); return }
        val et = findInput(roots)
        if (et == null) {
            if (tries == 1 && btn != null) { try { btn.refresh() } catch (e: Exception) { }; svc.clickNode(btn) }
            if (tries < 3) { later(2000) { composerStep(name, tries + 1, btn) }; return }
            safeDump(roots, "send-yazi-yox")
            skip(name, "mesaj yazmaq mümkün deyil")
            svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            return
        }
        val msgs = StoryStore.smMessages()
        val rot = StoryStore.smRot
        val base = msgs[Math.floorMod(rot, msgs.size)]
        val text = if (StoryStore.smName) "$name $base" else base
        et.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        var ok = et.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!ok) {
            try {
                val cm = svc.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("m", text))
                ok = et.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            } catch (e: Exception) { }
        }
        if (!ok) { fail(name, "mətn yazıla bilmədi", roots, "send-yazi-fail"); return }
        later(1200) { sendStep(name, text, 0) }
    }

    /** "Send" ikonu: yazı sahəsi ilə eyni sətirdə, sağda. İkonun özü deyil, tıklanan valideyni qaytarılır. */
    private fun sendButton(roots: List<AccessibilityNodeInfo>, et: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val er = Rect(); et.getBoundsInScreen(er)
        val w = svc.resources.displayMetrics.widthPixels
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bestDy = Int.MAX_VALUE
        for (root in roots) for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
            if (t !in sendWords && d !in sendWords) continue
            var c: AccessibilityNodeInfo = n
            var up = 0
            while (!c.isClickable && up < 3) { c = c.parent ?: break; up++ }
            if (!c.isClickable) continue
            c.getBoundsInScreen(r)
            if (r.centerX() < w * 0.6 || r.width() <= 0) continue
            val dy = Math.abs(r.centerY() - er.centerY())
            if (dy > 300) continue
            if (dy < bestDy) { bestDy = dy; best = c }
        }
        return best
    }

    private fun sendStep(name: String, text: String, attempt: Int) {
        if (!running()) return
        val roots = allRoots()
        val et = findInput(roots)
        if (et == null) { later(300) { verify(name, text, attempt) }; return }
        var did = false
        when (attempt) {
            0, 1 -> {
                val b = sendButton(roots, et)
                if (b != null) {
                    if (attempt == 0) svc.tapAt(b) else svc.clickNode(b)
                    did = true
                    log("Send basıldı (cəhd ${attempt + 1})")
                }
            }
            2 -> {
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    did = et.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    log("klaviatura Enter: $did")
                }
            }
        }
        if (attempt == 0 && StoryStore.smDone == 0) safeDump(roots, "send-yazildi")
        later(if (did) 2200L else 300L) { verify(name, text, attempt) }
    }

    /** Yazı sahəsində mətn qalıbsa göndərilməyib. (Söhbətdəki mesaj balonu sayılmır.) */
    private fun verify(name: String, text: String, attempt: Int) {
        if (!running()) return
        val roots = allRoots()
        val et = findInput(roots)
        val left = et != null && Screen.norm(et.text) == Screen.norm(text)
        if (left) {
            if (attempt < 2) { later(300) { sendStep(name, text, attempt + 1) }; return }
            fail(name, "Send düyməsi işləmədi", roots, "send-fail")
            try {
                val a = Bundle()
                a.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                et?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a)
            } catch (e: Exception) { }
            return
        }
        StoryStore.smDone++
        Limits.hit("dm")
        StoryStore.smRot = StoryStore.smRot + 1
        StoryStore.smAdd(name)
        Store.version++
        log("mesaj göndərildi: @$name (${StoryStore.smDone})")
        if (StoryStore.smDone == 1) safeDump(roots, "send-sonra")
        if (svc.imeVisible()) svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        val proceed: () -> Unit = {
            if (StoryStore.smCount > 0 && StoryStore.smDone >= StoryStore.smCount) later(1500) { finishUp() }
            else later(delayMs()) { svc.browseGate("send") { nextUser() } }
        }
        val photo = StoryStore.smPhoto; val video = StoryStore.smVideo; val reel = StoryStore.smReel
        val story = StoryStore.smStory
        if (story || photo || video || reel) {
            later(2000) {
                if (running()) {
                    status("@$name: hekayə / post bəyənmə")
                    svc.storyBot.engageUser(name, story, photo, video, reel) { later(1500) { proceed() } }
                }
            }
        } else proceed()
    }

    fun resume() { val r = resumer; svc.schedule(600) { r() } }
}
