package az.audit.manager

import android.graphics.Color
import android.widget.LinearLayout
import android.widget.TextView

/** "Limitlər" bölməsi: hər funksiya üçün saatlıq və günlük limit xanaları + canlı sayğaclar. */
class LimitsUi(private val act: MainActivity, private val root: LinearLayout) {
    private class Row(val key: String, val status: TextView)
    private val rows = ArrayList<Row>()
    private var shownKey = ""

    fun build() {
        root.removeAllViews()
        rows.clear()
        val c0 = Card(act, root, 8)
        c0.text("Limitlər", 16f, "#FFFFFF", bold = true, top = 0)
        c0.text("Hər funksiya üçün 1 saatlıq və 1 günlük limiti özün yaz. 0 və ya boş = limitsiz. Limit dolanda yalnız həmin funksiya dayanır, qalan funksiyalar işləməyə davam edir. Dolma haqqında Bildiriş qutusuna xəbər gəlir və müddət bitəndə funksiya özü davam edir.", 12f, "#B4AACF")
        c0.text("Sayğaclar sürüşən pəncərə ilə hesablanır: \"saat\" son 60 dəqiqə, \"gün\" son 24 saatdır.", 12f, "#8A8A99")
        c0.buttons("Sayğacları sıfırla" to { Limits.resetCounts(); refresh(true) })
        for (d in Limits.defs) {
            val c = Card(act, root, 8)
            c.text(d.title, 15f, "#FFFFFF", bold = true, top = 0)
            c.text(d.note, 11f, "#8A8A99", top = 2)
            c.limitPair("Saatda (boş = limitsiz)", "Gündə (boş = limitsiz)",
                Limits.capH(d.key), Limits.capD(d.key),
                { Limits.setCapH(d.key, it) }, { Limits.setCapD(d.key, it) })
            val st = c.text("", 12f, "#9AD7FF", top = 8)
            rows.add(Row(d.key, st))
        }
        refresh(true)
    }

    fun refresh(force: Boolean = false) {
        val minute = System.currentTimeMillis() / 20_000L
        val key = "${Limits.version}|$minute"
        if (!force && key == shownKey) return
        shownKey = key
        for (r in rows) {
            val ch = Limits.capH(r.key); val cd = Limits.capD(r.key)
            val h = Limits.countH(r.key); val d = Limits.countD(r.key)
            val hs = if (ch > 0) "$h / $ch" else "$h / ∞"
            val ds = if (cd > 0) "$d / $cd" else "$d / ∞"
            val full = Limits.full(r.key)
            r.status.text = "Son 1 saat: $hs  ·  Son 24 saat: $ds" +
                (if (full) "\n● Limit doldu, ${Limits.leftText(r.key)} sonra davam edir" else "")
            r.status.setTextColor(Color.parseColor(if (full) "#FF8FB0" else "#9AD7FF"))
        }
    }
}
