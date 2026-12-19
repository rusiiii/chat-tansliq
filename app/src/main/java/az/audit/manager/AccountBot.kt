package az.audit.manager

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Hesab dəyişmə (qeyd əsasında): Profil tabına uzun basış → hesab siyahısı (hər sətir d="istifadəçi_adı",
 * seçilmiş sətir [selected]) → hədəf sətrə toxunuş → yenidən açıb seçilmişin hədəf olduğunu yoxlayır.
 * Parol istifadə olunmur, hesab Instagram-da əvvəlcədən əlavə olunmalıdır.
 */
class AccountBot(private val svc: FollowService) {
    private val sec = "account"
    private var target = ""
    private var done: (Boolean, String) -> Unit = { _, _ -> }
    private val profileWords = setOf("profile", "profil", "профиль", "perfil", "profilo")
    private val cancelWords = setOf("imtina et", "cancel", "iptal", "отмена", "annuler", "abbrechen")
    private val userRe = Regex("[a-z0-9._]{1,30}")

    private fun running() = Store.state == "running" && Store.mode == "account"
    private fun log(m: String) = DiagLog.log(sec, m)
    private fun status(s: String) { Store.statusText = s; Store.version++ }

    private fun later(ms: Long, r: () -> Unit) {
        svc.schedule(ms) {
            try { r() } catch (e: Exception) { log("XƏTA: ${e.javaClass.simpleName}: ${e.message}"); finish(false, "Xəta: ${e.javaClass.simpleName}") }
        }
    }

    private fun finish(ok: Boolean, msg: String) { val d = done; done = { _, _ -> }; d(ok, msg) }

    private fun allRoots(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        svc.rootInActiveWindow?.let { out.add(it) }
        try { for (w in svc.windows) { val r = w.root ?: continue; if (out.none { it == r }) out.add(r) } } catch (e: Exception) { }
        return out
    }

    private fun dump(roots: List<AccessibilityNodeInfo>, name: String) {
        if (roots.isEmpty()) return
        val t = roots.joinToString("--- pəncərə ---\n") { Screen.dump(it, 500) }
        DiagLog.setNamed(sec, name, t); DiagLog.setDump(sec, t)
    }

    private fun clickUp(n: AccessibilityNodeInfo) {
        var c: AccessibilityNodeInfo? = n
        var k = 0
        while (c != null && !c.isClickable && k < 4) { c = c.parent; k++ }
        if (c != null && c.isClickable) svc.tapAt(c) else svc.tapAt(n)
    }

    private fun longPress(n: AccessibilityNodeInfo) {
        if (n.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return
        val r = Rect(); n.getBoundsInScreen(r)
        val p = Path(); p.moveTo(r.exactCenterX(), r.exactCenterY())
        svc.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 900)).build(), null, null)
    }

    private fun profileTab(roots: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val h = svc.resources.displayMetrics.heightPixels
        val r = Rect()
        for (root in roots) for (n in Screen.ordered(root)) {
            if (Screen.norm(n.contentDescription) !in profileWords) continue
            n.getBoundsInScreen(r)
            if (r.width() > 0 && r.centerY() > h * 0.80) return n
        }
        return null
    }

    private class Row(val node: AccessibilityNodeInfo, val name: String)

    private fun sheetRows(roots: List<AccessibilityNodeInfo>): List<Row> {
        val w = svc.resources.displayMetrics.widthPixels
        val r = Rect()
        val out = ArrayList<Row>()
        for (root in roots) for (n in Screen.ordered(root)) {
            if (!n.isClickable || !n.isLongClickable) continue
            val d = Screen.norm(n.contentDescription)
            if (!userRe.matches(d)) continue
            n.getBoundsInScreen(r)
            if (r.width() < w * 0.8 || r.height() < 80 || r.bottom <= r.top) continue
            out.add(Row(n, d))
        }
        return out
    }

    private fun closeSheet(roots: List<AccessibilityNodeInfo>) {
        for (root in roots) for (n in Screen.ordered(root)) {
            if (Screen.norm(n.contentDescription) in cancelWords || Screen.norm(n.text) in cancelWords) { clickUp(n); return }
        }
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    }

    fun start(name: String, cb: (Boolean, String) -> Unit) {
        target = Accounts.norm(name); done = cb
        status("Hesaba keçilir: @$target")
        log("START hədəf hesab")
        val li = svc.packageManager.getLaunchIntentForPackage("com.instagram.android")
        if (li == null) { finish(false, "Instagram tətbiqi quraşdırılmayıb"); return }
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        svc.startActivity(li)
        later(4500) { openSheet(0, 0) }
    }

    private fun openSheet(tries: Int, switches: Int) {
        if (!running()) return
        val roots = allRoots()
        if (sheetRows(roots).isNotEmpty()) { later(300) { sheetStep(tries, switches) }; return }
        val tab = profileTab(roots)
        if (tab == null) {
            if (tries >= 7) { dump(roots, "acc-tab-yox"); finish(false, "Profil tabı tapılmadı"); return }
            if (tries == 3 || tries == 5) svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            later(2000) { openSheet(tries + 1, switches) }
            return
        }
        status("Hesab siyahısı açılır")
        longPress(tab)
        later(2300) { sheetStep(tries, switches) }
    }

    private fun sheetStep(tries: Int, switches: Int) {
        if (!running()) return
        val roots = allRoots()
        val rows = sheetRows(roots)
        if (rows.isEmpty()) {
            if (tries >= 4) { dump(roots, "acc-menyu-yox"); finish(false, "Hesab siyahısı açılmadı"); return }
            later(1200) { openSheet(tries + 1, switches) }
            return
        }
        val sel = rows.firstOrNull { it.node.isSelected }?.name
        if (sel == target) {
            log("hesab uyğundur"); if (switches > 0) dump(roots, "acc-sonra")
            closeSheet(roots)
            later(1500) { finish(true, "") }
            return
        }
        val row = rows.firstOrNull { it.name == target }
        if (row == null) {
            dump(roots, "acc-yox"); closeSheet(roots)
            later(1200) { finish(false, "@$target hesab siyahısında yoxdur. Hesab Instagram-da əlavə olunub?") }
            return
        }
        if (switches >= 2) { dump(roots, "acc-fail"); closeSheet(roots); later(1200) { finish(false, "Hesaba keçmək alınmadı") }; return }
        if (switches == 0) dump(roots, "acc-menyu")
        log("hesab seçilir")
        status("Hesab seçilir")
        clickUp(row.node)
        later(6000) { openSheet(0, switches + 1) }
    }
}
