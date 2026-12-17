package az.audit.manager

import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * QEYD rejimi: istifadəçi Instagram-da əl ilə işləyərkən ekran quruluşlarını və toxunuşları qeyd edir.
 * Heç nəyə özü basmır. Mesaj (DM) ekranlarında və parol sahələrində mətn yazılmır, yalnız quruluş saxlanır.
 */
object Recorder {
    @Volatile var active = false
    @Volatile var screensNew = 0
    @Volatile var clicks = 0
    @Volatile var dmScreens = 0
    @Volatile var version = 0

    private val h = Handler(Looper.getMainLooper())
    private val tf = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val timeline = ArrayDeque<String>()
    private val screens = LinkedHashMap<Int, String>()
    private var bytes = 0
    private var pending = false
    private var lastTag = ""
    private var lastScrollLog = 0L
    private var capped = false
    private var dmSticky = 0L
    private const val MAX_BYTES = 3_000_000
    private const val MAX_SCREENS = 320

    private val ui = setOf(
        "message", "messages", "send", "search", "like", "unlike", "reply", "camera", "photo", "video", "gif", "sticker",
        "stickers", "voice message", "seen", "delivered", "sent", "active now", "requests", "primary", "general", "new message",
        "mute", "block", "report", "delete", "unsend", "forward", "copy", "save", "more", "back", "info", "call", "video call",
        "chats", "chat", "details", "notifications", "gallery", "mic", "microphone", "emoji", "add", "close", "cancel", "done",
        "next", "ok", "home", "reels", "profile", "create", "options", "menu", "share", "follow", "following", "edit", "view",
        "react", "reaction", "attach", "media", "location", "poll", "quick replies", "channels", "notes", "your note",
        "message…", "message...", "write a message…", "unread", "mark as unread", "pin", "unpin", "archive", "restrict"
    )

    fun start() {
        synchronized(this) {
            timeline.clear(); screens.clear(); bytes = 0
            screensIdx.clear(); screensTime.clear(); screensTag.clear(); screensDm.clear()
            screensNew = 0; clicks = 0; dmScreens = 0; capped = false; dmSticky = 0
        }
        active = true
        add("QEYD BAŞLADI")
        version++
    }

    fun stop() {
        if (active) add("QEYD DAYANDI")
        active = false
        pending = false
        h.removeCallbacksAndMessages(null)
        version++
    }

    @Synchronized fun clear() {
        timeline.clear(); screens.clear(); bytes = 0
        screensIdx.clear(); screensTime.clear(); screensTag.clear(); screensDm.clear()
        screensNew = 0; clicks = 0; dmScreens = 0; capped = false
        version++
    }

    @Synchronized private fun add(line: String) {
        timeline.addLast("${tf.format(Date())} $line")
        bytes += line.length + 10
        while (timeline.size > 3000) timeline.removeFirst()
    }

    val sizeKb: Int get() = bytes / 1024

    fun onEvent(svc: FollowService, e: AccessibilityEvent) {
        if (!active) return
        if (e.packageName?.toString() != "com.instagram.android") return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                add("PƏNCƏRƏ: ${e.className}")
                plan(svc, 1400, "pəncərə")
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> {
                clicks++
                val kind = if (e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) "TOXUNUŞ" else "UZUN BASMA"
                add("$kind: ${describe(e)}")
                h.removeCallbacksAndMessages(null)
                pending = false
                plan(svc, 1600, "toxunuşdan sonra")
                version++
            }
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                val now = System.currentTimeMillis()
                if (now - lastScrollLog > 2500) { lastScrollLog = now; add("SKROLL") }
                plan(svc, 1500, "skroll")
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> plan(svc, 2200, "dəyişiklik")
        }
    }

    private fun plan(svc: FollowService, ms: Long, tag: String) {
        if (pending) { lastTag = tag; return }
        pending = true
        lastTag = tag
        h.postDelayed({
            pending = false
            if (active) capture(svc)
        }, ms)
    }

    private fun isDm(root: AccessibilityNodeInfo): Boolean {
        for (n in Screen.ordered(root)) {
            val t = Screen.norm(n.text); val hn = Screen.norm(n.hintText); val d = Screen.norm(n.contentDescription)
            if (hn.startsWith("message") || hn.startsWith("write a message")) return true
            if (t == "messages" || t == "requests" || t == "new message") return true
            if (d.startsWith("chat with") || d.contains("voice message") || d == "new message") return true
            if (n.className?.toString()?.contains("EditText") == true && (t.startsWith("message") && t.length < 12)) return true
        }
        return false
    }

    private fun mask(s: String, dm: Boolean): String {
        if (s.isEmpty()) return s
        if (!dm) return s
        val k = s.trim().lowercase(Locale.ROOT)
        return if (k.length <= 24 && k in ui) s else "[#${s.length}]"
    }

    private fun topOf(n: AccessibilityNodeInfo): AccessibilityNodeInfo {
        var cur = n
        var k = 0
        while (k < 40) {
            val par = cur.parent ?: break
            cur = par
            k++
        }
        return cur
    }

    private fun describe(e: AccessibilityEvent): String {
        val src = e.source
        val dm = if (src != null) isDm(topOf(src)) else false
        val r = Rect()
        val sb = StringBuilder()
        if (src != null) {
            src.getBoundsInScreen(r)
            sb.append((src.className?.toString() ?: "").substringAfterLast('.'))
            val t = src.text?.toString()?.take(60)?.replace("\n", " ") ?: ""
            val d = src.contentDescription?.toString()?.take(60)?.replace("\n", " ") ?: ""
            if (src.isPassword) sb.append(" [parol]")
            else if (src.isEditable) sb.append(" [yazı sahəsi]")
            else {
                if (t.isNotEmpty()) sb.append(" t=\"").append(mask(t, dm)).append('"')
                if (d.isNotEmpty()) sb.append(" d=\"").append(mask(d, dm)).append('"')
            }
            sb.append(" @${r.left},${r.top},${r.right},${r.bottom}")
            var p = src.parent; var k = 0
            while (p != null && k < 3) {
                val pd = p.contentDescription?.toString()?.take(50) ?: ""
                val pt = p.text?.toString()?.take(50) ?: ""
                if (pd.isNotEmpty() || pt.isNotEmpty())
                    sb.append(" ↑[").append(mask(pd.ifEmpty { pt }, dm)).append(']')
                p = p.parent; k++
            }
        } else {
            sb.append("(mənbə yoxdur) ").append(e.className)
        }
        if (dm) sb.append(" (DM: mətn gizlədilib)")
        return sb.toString()
    }

    private fun capture(svc: FollowService) {
        val root = svc.rootInActiveWindow ?: return
        if (root.packageName?.toString() != "com.instagram.android") return
        if (capped) return
        val dm = isDm(root)
        val text = dumpMasked(root, dm)
        val key = text.hashCode()
        synchronized(this) {
            if (screens.containsKey(key)) return
            if (screens.size >= MAX_SCREENS || bytes > MAX_BYTES) {
                capped = true; add("LİMİT: yeni ekran yazılmır (fayl çox böyüdü). Faylı saxlayın.")
                return
            }
            screens[key] = text
            bytes += text.length
            screensNew++
            if (dm) dmScreens++
            val n = screens.size
            add("EKRAN #$n ($lastTag)${if (dm) " [DM: mətn gizlədilib]" else ""}")
            screensIdx[key] = n
            screensTime[key] = tf.format(Date())
            screensTag[key] = lastTag
            screensDm[key] = dm
        }
        version++
    }

    private val screensIdx = HashMap<Int, Int>()
    private val screensTime = HashMap<Int, String>()
    private val screensTag = HashMap<Int, String>()
    private val screensDm = HashMap<Int, Boolean>()

    private fun dumpMasked(root: AccessibilityNodeInfo, dm: Boolean): String {
        val sb = StringBuilder()
        var lines = 0
        val r = Rect()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (lines >= 700 || depth > 60) return
            lines++
            val cn = (n.className?.toString() ?: "").substringAfterLast('.')
            var t = n.text?.toString()?.take(80)?.replace("\n", " ") ?: ""
            var d = n.contentDescription?.toString()?.take(80)?.replace("\n", " ") ?: ""
            var hint = n.hintText?.toString()?.take(60)?.replace("\n", " ") ?: ""
            if (n.isPassword) { t = if (t.isEmpty()) "" else "[parol]" }
            else if (n.isEditable && t.isNotEmpty() && t != hint) t = "[yazılıb:${t.length}]"
            else t = mask(t, dm)
            d = mask(d, dm); hint = mask(hint, dm)
            n.getBoundsInScreen(r)
            sb.append("  ".repeat(depth)).append(cn)
            if (t.isNotEmpty()) sb.append(" t=\"").append(t).append('"')
            if (d.isNotEmpty()) sb.append(" d=\"").append(d).append('"')
            if (hint.isNotEmpty()) sb.append(" hint=\"").append(hint).append('"')
            if (n.isClickable) sb.append(" [click]")
            if (n.isLongClickable) sb.append(" [long]")
            if (n.isScrollable) sb.append(" [scroll]")
            if (n.isEditable) sb.append(" [edit]")
            if (n.isChecked) sb.append(" [checked]")
            if (n.isSelected) sb.append(" [selected]")
            sb.append(" @").append(r.left).append(',').append(r.top).append(',').append(r.right).append(',').append(r.bottom)
            sb.append('\n')
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(root, 0)
        return sb.toString()
    }

    @Synchronized fun report(): String {
        val sb = StringBuilder()
        sb.append("=== QEYD FAYLI ===\n")
        sb.append("Vaxt: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(", model: ").append(Build.MODEL).append('\n')
        sb.append("Ekran: ").append(screens.size).append(", toxunuş: ").append(clicks)
            .append(", DM ekranı (mətn gizli): ").append(dmScreens).append('\n')
        sb.append("\n--- Hərəkət jurnalı ---\n")
        for (l in timeline) sb.append(l).append('\n')
        for ((key, text) in screens) {
            sb.append("\n--- EKRAN #").append(screensIdx[key]).append(" (").append(screensTime[key]).append(", ")
                .append(screensTag[key]).append(if (screensDm[key] == true) ", DM" else "").append(") ---\n")
            sb.append(text)
        }
        return sb.toString()
    }
}
