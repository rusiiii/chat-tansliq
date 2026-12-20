package az.audit.manager

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast

/**
 * Bir neçə post linki: hər sətirdə [link xanası][Yapışdır][Sil], altda "+ Link əlavə et".
 * Köhnə tək EditText gizlədilir və yalnız ilk linki saxlayır (köhnə kod dəyişmədən işləsin deyə).
 * Linklərin tam siyahısı ayrıca yaddaşda ("linkbox") saxlanır.
 */
class LinkBox(private val act: Activity, private val legacy: EditText, private val key: String) {
    private val prefs = act.getSharedPreferences("linkbox", Context.MODE_PRIVATE)
    private val box = LinearLayout(act)
    private val rowsHost = LinearLayout(act)
    private val rows = ArrayList<EditText>()
    private val dm = act.resources.displayMetrics
    private fun dp(v: Int) = (v * dm.density).toInt()

    init {
        box.orientation = LinearLayout.VERTICAL
        rowsHost.orientation = LinearLayout.VERTICAL
        box.addView(rowsHost)
        val add = smallButton("+ Link əlavə et", "#B79CFF")
        (add.layoutParams as LinearLayout.LayoutParams).apply { width = ViewGroup.LayoutParams.MATCH_PARENT; height = dp(44); topMargin = dp(6) }
        add.setOnClickListener { addRow("", focus = true) }
        box.addView(add)

        val parent = legacy.parent as ViewGroup
        val idx = parent.indexOfChild(legacy)
        parent.addView(box, idx, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        legacy.visibility = View.GONE

        val saved = prefs.getString(key, null)
        val start = (saved ?: legacy.text.toString()).split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (start.isEmpty()) addRow("", false) else start.forEach { addRow(it, false) }
        sync()
    }

    private fun smallButton(text: String, color: String): Button {
        val b = Button(act)
        b.text = text
        b.isAllCaps = false
        b.setTextColor(Color.parseColor(color))
        b.setBackgroundResource(R.drawable.bg_card)
        b.maxLines = 1
        b.setPadding(dp(6), 0, dp(6), 0)
        b.setAutoSizeTextTypeUniformWithConfiguration(9, 13, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        b.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48))
        return b
    }

    private fun addRow(value: String, focus: Boolean) {
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val et = EditText(act)
        et.setText(value)
        et.hint = "Post linkini yapışdırın"
        et.setHintTextColor(Color.parseColor("#8A8A99"))
        et.setTextColor(Color.WHITE)
        et.textSize = 14f
        et.setBackgroundResource(R.drawable.bg_card)
        et.setPadding(dp(12), 0, dp(12), 0)
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        et.setSingleLine(true)
        et.layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(4) }
        et.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { sync() }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        val paste = smallButton("Yapışdır", "#FFFFFF")
        (paste.layoutParams as LinearLayout.LayoutParams).apply { width = dp(78); marginEnd = dp(4) }
        paste.setOnClickListener {
            try {
                val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(act)?.toString()?.trim().orEmpty()
                if (t.isEmpty()) Toast.makeText(act, "Mübadilə buferi boşdur", Toast.LENGTH_SHORT).show() else et.setText(t)
            } catch (e: Exception) {
                Toast.makeText(act, "Yapışdırmaq alınmadı", Toast.LENGTH_SHORT).show()
            }
        }
        val del = smallButton("Sil", "#FF6B81")
        (del.layoutParams as LinearLayout.LayoutParams).apply { width = dp(54) }
        del.setOnClickListener {
            if (rows.size <= 1) et.setText("")
            else { rows.remove(et); rowsHost.removeView(row); sync() }
        }
        row.addView(et); row.addView(paste); row.addView(del)
        row.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }
        rows.add(et)
        rowsHost.addView(row)
        if (focus) et.requestFocus()
    }

    private fun sync() {
        val l = links()
        prefs.edit().putString(key, l.joinToString("\n")).apply()
        val first = l.firstOrNull() ?: ""
        if (legacy.text.toString() != first) legacy.setText(first)
    }

    fun links(): List<String> = rows.map { it.text.toString().trim() }.filter { it.isNotEmpty() }

    fun setVisible(v: Int) { box.visibility = v }
}
