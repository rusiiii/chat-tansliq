package az.audit.manager

import android.graphics.Color
import android.widget.LinearLayout
import android.widget.TextView

/** "Limitlər" bölməsi: hər funksiya üçün saatlıq və günlük limit xanaları + canlı sayğaclar. */
class LimitsUi(private val act: MainActivity, private val root: LinearLayout) {
    private class Row(val key: String, val status: TextView)
    private val rows = ArrayList<Row>()
    private var shownKey = ""
    private var totalSt: TextView? = null
    private var newSt: TextView? = null
    private var workSt: TextView? = null

    fun build() {
        root.removeAllViews()
        rows.clear()
        val c0 = Card(act, root, 8)
        c0.text("Limitlər", 16f, "#FFFFFF", bold = true, top = 0)
        c0.text("Hər funksiya üçün 1 saatlıq və 1 günlük limiti özün yaz. 0 və ya boş = limitsiz. Limit dolanda yalnız həmin funksiya dayanır, qalan funksiyalar işləməyə davam edir. Dolma haqqında Bildiriş qutusuna xəbər gəlir və müddət bitəndə funksiya özü davam edir.", 12f, "#B4AACF")
        c0.text("Sayğaclar sürüşən pəncərə ilə hesablanır: \"saat\" son 60 dəqiqə, \"gün\" son 24 saatdır.", 12f, "#8A8A99")
        c0.buttons("Sayğacları sıfırla" to { Limits.resetCounts(); refresh(true) })
        // ümumi gündəlik limit
        val ct = Card(act, root, 8)
        ct.text("Ümumi gündəlik limit", 15f, "#FFFFFF", bold = true, top = 0)
        ct.text("Bütün funksiyaların cəmi (follow + bəyənmə + şərh + stori + mesaj...) bir gündə bu saya çatanda hamısı dayanır.", 11f, "#8A8A99", top = 2)
        ct.limitOne("Gündə cəmi (boş = limitsiz)", Limits.totalCap) { Limits.totalCap = it }
        totalSt = ct.text("", 12f, "#9AD7FF", top = 8)
        // yeni hesab rejimi
        val cn = Card(act, root, 8)
        cn.text("Yeni hesab rejimi", 15f, "#FFFFFF", bold = true, top = 0)
        cn.text("Açıq olanda limitlər 1-ci gün 20%-də başlayır və hər gün 10% artır (9-cu gündən tam). Limit boş buraxılıbsa təhlükəsiz standart say götürülür. Yeni və ya yeni açılmış hesab üçündür.", 11f, "#8A8A99", top = 2)
        cn.check("Yeni hesab rejimi açıq", { Limits.newOn }, { Limits.newOn = it; refresh(true) })
        newSt = cn.text("", 12f, "#9AD7FF", top = 4)
        cn.buttons("Günü yenidən 1-dən başlat" to { if (Limits.newOn) Limits.restartNew(); refresh(true) })
        // iş saatı rejimi
        val cw = Card(act, root, 8)
        cw.text("İş saatı rejimi", 15f, "#FFFFFF", bold = true, top = 0)
        cw.text("Açıq olanda proqram yalnız bu saatlar arasında əməliyyat edir, qalan vaxt gözləyir. İstəyəndə yandır, istəyəndə söndür.", 11f, "#8A8A99", top = 2)
        cw.check("İş saatı rejimi açıq", { Limits.workOn }, { Limits.workOn = it; refresh(true) })
        cw.pair("Başlama saatı / bitmə saatı (0–23). Məs. 9 və 23, gecəni keçmək üçün 20 və 4", Limits.workFrom, Limits.workTo, { Limits.workFrom = it }, { Limits.workTo = it })
        workSt = cw.text("", 12f, "#9AD7FF", top = 8)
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
        val tc = Limits.effTotal()
        totalSt?.text = "Bu gün cəmi: ${Limits.totalD()} / ${if (tc > 0) tc.toString() else "∞"}"
        newSt?.text = if (Limits.newOn) "${Limits.newDay() + 1}-ci gün: limitlər ${Math.round(Limits.newFactor() * 100)}%-də" else "Söndürülüb"
        workSt?.text = if (!Limits.workOn) "Söndürülüb (proqram hər vaxt işləyə bilər)" else
            "${"%02d".format(Limits.workFrom)}:00–${"%02d".format(Limits.workTo)}:00 · " + (if (Limits.inWork()) "indi iş saatıdır" else "indi gözləmədə")
        for (r in rows) {
            val ch = Limits.effH(r.key); val cd = Limits.effD(r.key)
            val h = Limits.countH(r.key); val d = Limits.countD(r.key)
            val hs = if (ch > 0) "$h / $ch" else "$h / ∞"
            val ds = if (cd > 0) "$d / $cd" else "$d / ∞"
            val full = Limits.full(r.key)
            r.status.text = "Son 1 saat: $hs  ·  Son 24 saat: $ds" +
                (if (full) "\n● Dayanıb: ${Limits.reason(r.key)}, ${Limits.leftText(r.key)} sonra davam edir" else "")
            r.status.setTextColor(Color.parseColor(if (full) "#FF8FB0" else "#9AD7FF"))
        }
    }
}
