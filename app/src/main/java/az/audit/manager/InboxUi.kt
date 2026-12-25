package az.audit.manager

import android.graphics.Color
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** "Bildiriş" bölməsi: bütün bölmələrin problemləri, məhdudiyyətləri və funksiya kilidləri. */
class InboxUi(private val act: MainActivity, private val root: LinearLayout) {
    private var locksBox: LinearLayout? = null
    private var listBox: LinearLayout? = null
    private var shownKey = ""

    fun build() {
        root.removeAllViews()
        val c0 = Card(act, root, 8)
        c0.text("Bildiriş qutusu", 16f, "#FFFFFF", bold = true, top = 0)
        c0.text("Məhdudiyyət, xəta və ya problem olanda burada görünür. Bir funksiyaya (məs. Follow) məhdudiyyət gələndə yalnız o funksiya dayandırılır, qalan funksiyalar işləməyə davam edir.", 12f, "#B4AACF")
        c0.buttons(
            "Hamısını oxundu et" to { Notice.markAllRead(); refresh(true) },
            "Təmizlə" to { Notice.clear(); refresh(true) }
        )
        val c1 = Card(act, root, 8)
        locksBox = c1.box
        val c2 = Card(act, root, 8)
        listBox = c2.box
        refresh(true)
    }

    private fun fmt(ts: Long) = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(ts))

    fun refresh(force: Boolean = false) {
        val lb = locksBox ?: return
        val ib = listBox ?: return
        val locks = Feat.activeLocks()
        val key = "${Notice.version}|${locks.joinToString { it + Feat.leftMs(it) / 60000 }}"
        if (!force && key == shownKey) return
        shownKey = key

        lb.removeAllViews()
        fun tv(parent: LinearLayout, t: String, size: Float, color: String, bold: Boolean = false, top: Int = 6): TextView {
            val v = TextView(act)
            v.text = t; v.textSize = size; v.setTextColor(Color.parseColor(color))
            if (bold) v.setTypeface(v.typeface, android.graphics.Typeface.BOLD)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.topMargin = (top * act.resources.displayMetrics.density).toInt()
            parent.addView(v, lp)
            return v
        }
        tv(lb, "Dayandırılmış funksiyalar", 13f, "#B79CFF", true, 0)
        if (locks.isEmpty()) {
            tv(lb, "Hazırda kilidli funksiya yoxdur.", 12f, "#8A8A99")
        } else {
            for (f in locks) tv(lb, "• ${Feat.label(f)} — qalan ${Feat.leftText(f)}", 13f, "#FF8FB0")
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            val b = android.widget.Button(act)
            b.text = "Bütün kilidləri aç"; b.isAllCaps = false; b.textSize = 13f
            b.setTextColor(Color.WHITE); b.setBackgroundResource(R.drawable.bg_purple)
            b.setOnClickListener { Feat.unlockAll(); Notice.add("info", "Bütün funksiya kilidləri əl ilə açıldı", "Bildiriş"); refresh(true) }
            row.addView(b, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (48 * act.resources.displayMetrics.density).toInt()))
            lb.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).also {
                it.topMargin = (10 * act.resources.displayMetrics.density).toInt()
            })
            tv(lb, "Kilid müddəti bitəndə funksiya özü açılır. Məhdudiyyət davam edirkən kilidi açmaq hesaba zərər verə bilər.", 11f, "#8A8A99")
        }

        ib.removeAllViews()
        val items = Notice.list()
        tv(ib, "Bildirişlər (${items.size})", 13f, "#B79CFF", true, 0)
        if (items.isEmpty()) tv(ib, "Hələ bildiriş yoxdur.", 12f, "#8A8A99")
        for (i in items.take(80)) {
            val col = when (i.level) { "blok" -> "#FF6B8A"; "limit" -> "#FFD36B"; "xəta" -> "#FFB86B"; else -> "#9AD7FF" }
            val head = (if (i.read) "" else "● ") + "${fmt(i.ts)} · ${i.section}"
            tv(ib, head, 11f, col, !i.read, 12)
            tv(ib, i.text, 13f, if (i.read) "#B4AACF" else "#FFFFFF", false, 2)
        }
    }
}
