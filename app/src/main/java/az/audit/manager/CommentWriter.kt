package az.audit.manager

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Açıq postun altına şərh yazır: şərh düyməsi → şərh pəncərəsi → yazı sahəsi → "Post" düyməsi.
 * Ortaq 5 şablondan növbə ilə mətn götürür. Hər addım svc.schedule ilə gedir (fasilə/davam işləyir).
 */
class CommentWriter(private val svc: FollowService) {

    private val postWords = setOf("post", "paylaş", "send", "göndər", "опубликовать")
    private fun log(m: String) = DiagLog.log(svc.secName(), "[şərh] $m")
    private fun running() = Store.state == "running"
    private fun hh() = svc.resources.displayMetrics.heightPixels
    private fun ww() = svc.resources.displayMetrics.widthPixels

    private fun later(ms: Long, r: () -> Unit) {
        svc.schedule(ms) {
            try { if (running()) r() } catch (e: Exception) {
                log("XƏTA: ${e.javaClass.simpleName}: ${e.message}")
                StoryStore.cmFail++
                cbDone?.let { c -> cbDone = null; c(false) }
            }
        }
    }

    private var cbDone: ((Boolean) -> Unit)? = null
    private var text = ""

    private fun roots(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        svc.rootInActiveWindow?.let { out.add(it) }
        try { for (w in svc.windows) { val r = w.root ?: continue; if (out.none { it == r }) out.add(r) } } catch (e: Exception) { }
        return out
    }

    private fun isEdit(n: AccessibilityNodeInfo): Boolean {
        val c = n.className?.toString() ?: ""
        return c.contains("EditText") || c.contains("AutoCompleteTextView") || n.isEditable
    }

    private fun box(): AccessibilityNodeInfo? {
        var any: AccessibilityNodeInfo? = null
        for (root in roots()) for (n in Screen.ordered(root)) {
            if (!isEdit(n)) continue
            val h = Screen.norm(n.hintText) + " " + Screen.norm(n.text)
            if (h.contains("comment") || h.contains("what do you think") || h.contains("şərh") || h.contains("fikir")) return n
            if (any == null) any = n
        }
        return any
    }

    /** Postdakı "Comment" düyməsi: ürəyin (heart) sətrindəki, ona ən yaxın olan. */
    fun commentButtonNear(root: AccessibilityNodeInfo, heart: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        val hr = Rect(); heart?.getBoundsInScreen(hr)
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bestDy = Int.MAX_VALUE
        for (n in Screen.ordered(root)) {
            val d = Screen.norm(n.contentDescription)
            if (d != "comment" && d != "şərh" && d != "şərh yaz") continue
            n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) continue
            val dy = if (heart != null) Math.abs(r.centerY() - hr.centerY()) else Math.abs(r.centerY() - hh() * 2 / 3)
            if (heart != null && dy > 220) continue
            if (dy < bestDy) { bestDy = dy; best = n }
        }
        return best
    }

    /** Verilmiş düyməyə basıb şərh yazır. [cb](true) = göndərildi. Pəncərə sonda bağlanır. */
    fun write(btn: AccessibilityNodeInfo?, cb: (Boolean) -> Unit) {
        if (Feat.locked("comment")) { log("şərh funksiyası kilidlidir (${Feat.leftText("comment")}), keçildi"); cb(false); return }
        if (Limits.full("comment")) { Limits.report("comment"); log("şərh limiti dolub (${Limits.reason("comment")}), keçildi"); cb(false); return }
        val t = StoryStore.cmNext()
        if (t == null) { log("şablon yoxdur"); cb(false); return }
        if (btn == null) { log("şərh düyməsi tapılmadı"); StoryStore.cmFail++; cb(false); return }
        text = t
        cbDone = cb
        svc.tapAt(btn)
        later(2400) { findBox(0) }
    }

    private fun end(ok: Boolean) {
        val c = cbDone ?: return
        cbDone = null
        if (ok) { StoryStore.cmDone++; Limits.hit("comment") } else StoryStore.cmFail++
        StoryStore.version++
        c(ok)
    }

    private fun findBox(tries: Int) {
        val rs = roots()
        for (r in rs) if (svc.containsAny(r, FollowService.BLOCK)) { svc.safetyStop(); return }
        val et = box()
        if (et == null) {
            if (tries < 3) { later(1300) { findBox(tries + 1) }; return }
            rs.firstOrNull()?.let { DiagLog.setNamed(svc.secName(), "serh-sahe-yox", Screen.dump(it)) }
            log("yazı sahəsi tapılmadı")
            close(false)
            return
        }
        et.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        et.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val a = Bundle()
        a.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        var ok = et.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a)
        if (!ok) {
            try {
                val cm = svc.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("c", text))
                ok = et.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            } catch (e: Exception) { }
        }
        if (!ok) { log("mətn yazıla bilmədi"); close(false); return }
        later(1200) { post(0) }
    }

    private fun postButton(et: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val er = Rect(); et.getBoundsInScreen(er)
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bestScore = Int.MAX_VALUE
        for (root in roots()) for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text); val d = Screen.norm(n.contentDescription)
            if (t !in postWords && d !in postWords) continue
            n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.centerX() < ww() * 0.5) continue
            val dy = Math.abs(r.centerY() - er.centerY())
            if (dy > 300) continue
            if (dy < bestScore) { bestScore = dy; best = n }
        }
        return best
    }

    private fun rowButton(et: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val er = Rect(); et.getBoundsInScreen(er)
        val r = Rect()
        var best: AccessibilityNodeInfo? = null
        var bx = -1
        for (root in roots()) for (n in Screen.ordered(root)) {
            if (!n.isClickable || n == et) continue
            n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.width() > ww() * 0.3) continue
            if (Math.abs(r.centerY() - er.centerY()) > 160 || r.centerX() < er.centerX()) continue
            if (r.centerX() > bx) { bx = r.centerX(); best = n }
        }
        return best
    }

    private fun post(attempt: Int) {
        val et = box()
        if (et == null) { later(400) { verify(attempt) }; return }
        if (attempt == 0) roots().firstOrNull()?.let { DiagLog.setNamed(svc.secName(), "serh-yazildi", Screen.dump(it)) }
        var did = false
        when (attempt) {
            0 -> postButton(et)?.let { svc.tapAt(it); did = true; log("Post düyməsi basıldı") }
            1 -> rowButton(et)?.let { svc.tapAt(it); did = true; log("sətirdəki sağ düymə basıldı") }
            2 -> if (android.os.Build.VERSION.SDK_INT >= 30) did = et.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        later(if (did) 2200L else 300L) { verify(attempt) }
    }

    private fun verify(attempt: Int) {
        val et = box()
        val left = et != null && Screen.norm(et.text) == Screen.norm(text)
        if (!left) {
            log("şərh göndərildi: $text")
            close(true)
            return
        }
        if (attempt < 2) { later(300) { post(attempt + 1) }; return }
        log("şərh göndərilmədi (Post düyməsi tapılmadı)")
        roots().firstOrNull()?.let { DiagLog.setNamed(svc.secName(), "serh-fail", Screen.dump(it)) }
        val a = Bundle()
        a.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
        et?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, a)
        close(false)
    }

    /** Klaviaturanı və şərh pəncərəsini bağlayır. */
    private fun close(ok: Boolean) {
        if (svc.imeVisible()) svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        later(900) {
            if (box() != null) svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            later(1200) { end(ok) }
        }
    }
}
