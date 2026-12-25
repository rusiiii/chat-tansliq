package az.audit.manager

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView

/** Kodla qurulan kart (Ayarlar və Hashtag/Lokasiya tabı üçün). Hər dəyişiklik yazılan kimi yaddaşa verilir. */
class Card(private val act: Activity, parent: ViewGroup, topDp: Int = 10, bg: Int = R.drawable.bg_card, index: Int = -1) {
    val box = LinearLayout(act)
    private val d = act.resources.displayMetrics.density
    fun dp(v: Int) = (v * d).toInt()
    private val mp = ViewGroup.LayoutParams.MATCH_PARENT
    private val wc = ViewGroup.LayoutParams.WRAP_CONTENT

    init {
        box.orientation = LinearLayout.VERTICAL
        box.setBackgroundResource(bg)
        box.setPadding(dp(12), dp(12), dp(12), dp(12))
        val lp = LinearLayout.LayoutParams(mp, wc)
        lp.topMargin = dp(topDp)
        if (index >= 0) parent.addView(box, index, lp) else parent.addView(box, lp)
    }

    private fun lp(top: Int) = LinearLayout.LayoutParams(mp, wc).also { it.topMargin = dp(top) }

    fun text(t: String, size: Float = 13f, color: String = "#D0D0DC", bold: Boolean = false, top: Int = 6): TextView {
        val tv = TextView(act)
        tv.text = t; tv.textSize = size; tv.setTextColor(Color.parseColor(color))
        if (bold) tv.setTypeface(tv.typeface, Typeface.BOLD)
        box.addView(tv, lp(top))
        return tv
    }

    fun check(label: String, get: () -> Boolean, set: (Boolean) -> Unit): CheckBox {
        val c = CheckBox(act)
        c.text = label; c.setTextColor(Color.WHITE); c.textSize = 15f; c.minHeight = dp(44)
        c.isChecked = get()
        c.setOnCheckedChangeListener { _, on -> set(on) }
        box.addView(c, LinearLayout.LayoutParams(mp, wc))
        return c
    }

    private fun watch(e: EditText, onText: (String) -> Unit) {
        e.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { onText(s?.toString() ?: "") }
        })
    }

    private fun style(e: EditText) {
        e.setBackgroundColor(Color.parseColor("#1E1E2A"))
        e.setTextColor(Color.WHITE); e.setHintTextColor(Color.parseColor("#8A8A99")); e.textSize = 15f
        e.setPadding(dp(10), 0, dp(10), 0)
    }

    fun field(hint: String, value: String, set: (String) -> Unit, top: Int = 6): EditText {
        val e = EditText(act)
        e.setText(value); e.hint = hint; e.isSingleLine = true
        e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        style(e)
        watch(e) { set(it) }
        box.addView(e, LinearLayout.LayoutParams(mp, dp(46)).also { it.topMargin = dp(top) })
        return e
    }

    /** Çoxsətirli mətn sahəsi (məs. linklər). */
    fun area(hint: String, value: String, set: (String) -> Unit, lines: Int = 4, top: Int = 6): EditText {
        val e = EditText(act)
        e.setText(value); e.hint = hint; e.isSingleLine = false; e.minLines = lines; e.gravity = android.view.Gravity.TOP
        e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        style(e)
        e.setPadding(dp(10), dp(8), dp(10), dp(8))
        watch(e) { set(it) }
        box.addView(e, LinearLayout.LayoutParams(mp, wc).also { it.topMargin = dp(top) })
        return e
    }

    /** Bir sətirlik sahə + "Yapışdır" və "Sil" düymələri (ayrı-ayrı link xanaları üçün). */
    fun linkRow(hint: String, value: String, set: (String) -> Unit, top: Int = 6): EditText {
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        val e = EditText(act)
        e.setText(value); e.hint = hint; e.isSingleLine = true
        e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        style(e)
        watch(e) { set(it.trim()) }
        row.addView(e, LinearLayout.LayoutParams(0, dp(46), 1f))
        fun small(label: String, click: () -> Unit) {
            val b = Button(act)
            b.text = label; b.isAllCaps = false; b.textSize = 12f
            b.setTextColor(Color.WHITE); b.setBackgroundResource(R.drawable.bg_purple)
            b.setPadding(dp(4), 0, dp(4), 0)
            b.setOnClickListener { click() }
            row.addView(b, LinearLayout.LayoutParams(dp(78), dp(46)).also { it.marginStart = dp(4) })
        }
        small("Yapışdır") {
            try {
                val cm = act.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val t = cm.primaryClip?.getItemAt(0)?.coerceToText(act)?.toString()?.trim() ?: ""
                if (t.isNotEmpty()) e.setText(t)
            } catch (ex: Exception) { }
        }
        small("Sil") { e.setText("") }
        box.addView(row, lp(top))
        return e
    }

    private fun numBox(value: Int, hint: String, set: (Int) -> Unit): EditText {
        val e = EditText(act)
        e.setText(value.toString()); e.hint = hint; e.isSingleLine = true
        e.inputType = InputType.TYPE_CLASS_NUMBER
        style(e)
        watch(e) { s -> s.trim().toIntOrNull()?.let(set) }
        return e
    }

    fun single(label: String, v: Int, set: (Int) -> Unit) {
        text(label, 13f, "#D0D0DC", top = 10)
        box.addView(numBox(v, "", set), LinearLayout.LayoutParams(mp, dp(46)).also { it.topMargin = dp(4) })
    }

    fun pair(label: String, a: Int, b: Int, setA: (Int) -> Unit, setB: (Int) -> Unit) {
        text(label, 13f, "#D0D0DC", top = 10)
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(numBox(a, "min", setA), LinearLayout.LayoutParams(0, dp(46), 1f).also { it.marginEnd = dp(6) })
        row.addView(numBox(b, "max", setB), LinearLayout.LayoutParams(0, dp(46), 1f))
        box.addView(row, lp(4))
    }

    /** Bir limit xanası (boş və ya 0 = limitsiz). */
    fun limitOne(label: String, v: Int, set: (Int) -> Unit) {
        text(label, 12f, "#D0D0DC", top = 10)
        val e = EditText(act)
        e.setText(if (v > 0) v.toString() else ""); e.hint = "limitsiz"; e.isSingleLine = true
        e.inputType = InputType.TYPE_CLASS_NUMBER
        style(e)
        watch(e) { s -> set(s.trim().toIntOrNull() ?: 0) }
        box.addView(e, LinearLayout.LayoutParams(mp, dp(46)).also { it.topMargin = dp(4) })
    }

    /** İki limit xanası yan-yana (saatlıq / günlük). Boş və ya 0 = limitsiz. */
    fun limitPair(labelA: String, labelB: String, a: Int, b: Int, setA: (Int) -> Unit, setB: (Int) -> Unit) {
        fun col(label: String, v: Int, set: (Int) -> Unit): LinearLayout {
            val c = LinearLayout(act)
            c.orientation = LinearLayout.VERTICAL
            val t = TextView(act)
            t.text = label; t.textSize = 12f; t.setTextColor(Color.parseColor("#D0D0DC"))
            c.addView(t, LinearLayout.LayoutParams(mp, wc))
            val e = EditText(act)
            e.setText(if (v > 0) v.toString() else ""); e.hint = "limitsiz"; e.isSingleLine = true
            e.inputType = InputType.TYPE_CLASS_NUMBER
            style(e)
            watch(e) { s -> set(s.trim().toIntOrNull() ?: 0) }
            c.addView(e, LinearLayout.LayoutParams(mp, dp(46)).also { it.topMargin = dp(4) })
            return c
        }
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(col(labelA, a, setA), LinearLayout.LayoutParams(0, wc, 1f).also { it.marginEnd = dp(6) })
        row.addView(col(labelB, b, setB), LinearLayout.LayoutParams(0, wc, 1f))
        box.addView(row, lp(10))
    }

    /** Seçimlər: (açar, mətn). */
    fun radio(options: List<Pair<String, String>>, current: String, set: (String) -> Unit): RadioGroup {
        val g = RadioGroup(act)
        g.orientation = RadioGroup.VERTICAL
        val ids = HashMap<Int, String>()
        for ((key, label) in options) {
            val rb = RadioButton(act)
            rb.id = android.view.View.generateViewId()
            rb.text = label; rb.setTextColor(Color.WHITE); rb.minHeight = dp(44)
            g.addView(rb, RadioGroup.LayoutParams(mp, wc))
            ids[rb.id] = key
            if (key == current) rb.isChecked = true
        }
        g.setOnCheckedChangeListener { _, id -> ids[id]?.let(set) }
        box.addView(g, lp(4))
        return g
    }

    fun buttons(vararg items: Pair<String, () -> Unit>, top: Int = 10): List<Button> {
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        val out = ArrayList<Button>()
        for ((label, act0) in items) {
            val b = Button(act)
            b.text = label; b.isAllCaps = false; b.textSize = 13f
            b.setTextColor(Color.WHITE)
            b.setBackgroundResource(R.drawable.bg_purple)
            b.setOnClickListener { act0() }
            row.addView(b, LinearLayout.LayoutParams(0, dp(48), 1f).also { it.marginEnd = dp(4) })
            out.add(b)
        }
        box.addView(row, lp(top))
        return out
    }
}
