package az.audit.manager

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private val h = Handler(Looper.getMainLooper())
    private var shownVersion = -1
    private lateinit var adapter: ProfileAdapter

    private lateinit var banner: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvTotal: TextView
    private lateinit var tvDone: TextView
    private lateinit var tvLeft: TextView
    private lateinit var tvOk: TextView
    private lateinit var tvFail: TextView
    private lateinit var tvLast: TextView

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            h.postDelayed(this, 700)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        setContentView(R.layout.activity_main)

        banner = findViewById(R.id.banner)
        tvStatus = findViewById(R.id.tvStatus)
        tvTotal = findViewById(R.id.tvTotal)
        tvDone = findViewById(R.id.tvDone)
        tvLeft = findViewById(R.id.tvLeft)
        tvOk = findViewById(R.id.tvOk)
        tvFail = findViewById(R.id.tvFail)
        tvLast = findViewById(R.id.tvLast)

        adapter = ProfileAdapter()
        findViewById<ListView>(R.id.list).adapter = adapter

        banner.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

        findViewById<Button>(R.id.btnStart).setOnClickListener { startPressed() }
        findViewById<Button>(R.id.btnStop).setOnClickListener { service()?.stopAll() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnPause).setOnClickListener { service()?.pause() ?: toast("Xidmət işləmir") }
        findViewById<Button>(R.id.btnResume).setOnClickListener { service()?.resume() ?: toast("Xidmət işləmir") }
        val et = findViewById<EditText>(R.id.etPost)
        et.setText(Store.lastLink)
        val rg = findViewById<RadioGroup>(R.id.rgGender)
        rg.check(when (Store.gender) { "female" -> R.id.rbFemale; "male" -> R.id.rbMale; else -> R.id.rbAll })
        val note = findViewById<TextView>(R.id.tvGenderNote)
        note.visibility = if (Store.gender == "all") View.GONE else View.VISIBLE
        rg.setOnCheckedChangeListener { _, id ->
            Store.gender = when (id) { R.id.rbFemale -> "female"; R.id.rbMale -> "male"; else -> "all" }
            note.visibility = if (Store.gender == "all") View.GONE else View.VISIBLE
        }
        val cbOpen = findViewById<CheckBox>(R.id.cbOpen)
        val cbPriv = findViewById<CheckBox>(R.id.cbPrivate)
        cbOpen.isChecked = Store.allowOpen
        cbPriv.isChecked = Store.allowPrivate
        cbOpen.setOnCheckedChangeListener { b, on ->
            if (!on && !cbPriv.isChecked) { b.isChecked = true; toast("Ən azı biri seçilməlidir") } else Store.allowOpen = on
        }
        cbPriv.setOnCheckedChangeListener { b, on ->
            if (!on && !cbOpen.isChecked) { b.isChecked = true; toast("Ən azı biri seçilməlidir") } else Store.allowPrivate = on
        }
        findViewById<Button>(R.id.btnSettings).setOnClickListener { showSettings() }
        findViewById<Button>(R.id.btnExport).setOnClickListener { exportFile() }
        findViewById<Button>(R.id.btnClear).setOnClickListener { clearMenu() }
    }

    override fun onResume() {
        super.onResume()
        h.post(tick)
    }

    override fun onPause() {
        super.onPause()
        h.removeCallbacks(tick)
    }

    private fun service(): FollowService? = FollowService.instance

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun accessibilityOn(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabled.contains("$packageName/${FollowService::class.java.name}") ||
            enabled.contains("$packageName/.FollowService")
    }

    private fun startPressed() {
        if (!accessibilityOn()) {
            toast("Əvvəlcə Giriş xidmətini aktiv edin")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val s = service()
        if (s == null) { toast("Xidmət hələ qoşulmayıb, bir neçə saniyə sonra yenidən basın"); return }
        if (Store.state == "paused") { s.resume(); return }
        if (Store.state == "running") { toast("Artıq işləyir"); return }

        val link = findViewById<EditText>(R.id.etPost).text.toString().trim()
        Store.lastLink = link
        if (link.isEmpty()) { toast("Əvvəlcə post linkini yapışdırın"); return }
        if (!s.startFromPost(link)) toast("Link tanınmadı. Nümunə: instagram.com/p/XXXXXXX/")
    }

    // ---------- UI yeniləmə ----------
    private fun refresh() {
        banner.visibility = if (accessibilityOn()) View.GONE else View.VISIBLE
        tvTotal.text = "${Store.total}\nÜmumi"
        tvDone.text = "${Store.processed}\nİşlənmiş"
        tvLeft.text = "${Store.left}\nQalan"
        tvOk.text = "${Store.okCount}\nUğurlu"
        tvFail.text = "${Store.failCount}\nUğursuz"

        var st = Store.statusText
        if (Store.state == "running" && Store.nextAt > 0) {
            val sec = ((Store.nextAt - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
            st += " · ${sec} san"
        }
        tvStatus.text = "$st   (bu gün: ${Store.dailyCount()}/${Store.dailyLimit})"
        val sk = Store.profiles.count { it.status == Store.SKIP }
        if (sk > 0) tvStatus.text = "${tvStatus.text}  · keçilən: $sk"
        tvLast.text = if (Store.last.isNotEmpty()) "Sonuncu işlənmiş: @${Store.last}" else ""

        if (shownVersion != Store.version) {
            shownVersion = Store.version
            adapter.notifyDataSetChanged()
        }
    }

    inner class ProfileAdapter :
        ArrayAdapter<Profile>(this@MainActivity, android.R.layout.simple_list_item_1, Store.profiles) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = super.getView(position, convertView, parent) as TextView
            val p = Store.profiles[position]
            v.textSize = 14f
            when (p.status) {
                Store.OK -> { v.text = "✅ @${p.name}"; v.setTextColor(Color.WHITE) }
                Store.FAIL -> { v.text = "❌ @${p.name} — ${p.note}"; v.setTextColor(Color.parseColor("#B79CFF")) }
                Store.SKIP -> { v.text = "➖ @${p.name} — ${p.note}"; v.setTextColor(Color.parseColor("#8A8A99")) }
                else -> { v.text = "⏳ @${p.name}"; v.setTextColor(Color.parseColor("#D0D0DC")) }
            }
            return v
        }
    }

    // ---------- nəticələrin ixracı ----------
    private fun exportFile() {
        if (Store.total == 0) { toast("İxrac üçün məlumat yoxdur"); return }
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "text/csv"
        val d = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        i.putExtra(Intent.EXTRA_TITLE, "natice_$d.csv")
        startActivityForResult(i, 2)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        if (requestCode == 3) {
            try {
                val f = java.io.File(filesDir, "dump.txt")
                val txt = if (f.exists()) f.readText() else "Diaqnostika faylı hələ yaranmayıb."
                contentResolver.openOutputStream(uri)?.use { it.write(txt.toByteArray(Charsets.UTF_8)) }
                toast("Diaqnostika faylı saxlanıldı")
            } catch (e: Exception) {
                toast("Fayl yazılmadı: ${e.message}")
            }
            return
        }
        if (requestCode == 2) {
            try {
                val sb = StringBuilder("istifadəçi,status,qeyd\n")
                for (p in Store.profiles) {
                    val s = when (p.status) {
                        Store.OK -> "uğurlu"
                        Store.FAIL -> "uğursuz"
                        Store.SKIP -> "keçildi"
                        else -> "gözləyir"
                    }
                    sb.append(p.name).append(',').append(s).append(',')
                        .append('"').append(p.note.replace("\"", "\"\"")).append("\"\n")
                }
                contentResolver.openOutputStream(uri)?.use {
                    it.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                    it.write(sb.toString().toByteArray(Charsets.UTF_8))
                }
                toast("Nəticələr ixrac edildi (Excel-də açılır)")
            } catch (e: Exception) {
                toast("İxrac alınmadı: ${e.message}")
            }
        }
    }

    private fun exportDump() {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_TITLE, "diaqnostika.txt")
        startActivityForResult(i, 3)
    }

    private fun clearMenu() {
        AlertDialog.Builder(this)
            .setTitle("Təmizlə")
            .setItems(arrayOf("Uğursuzları təkrar sına", "Bütün siyahını sil", "Diaqnostika faylı")) { _, which ->
                if (which == 2) {
                    exportDump()
                } else if (which == 0) {
                    toast("${Store.retryFailed()} profil yenidən növbəyə qoyuldu")
                } else {
                    AlertDialog.Builder(this)
                        .setMessage("Bütün siyahı və nəticələr silinsin?")
                        .setPositiveButton("Bəli") { _, _ -> Store.clear() }
                        .setNegativeButton("Xeyr", null)
                        .show()
                }
            }
            .show()
    }

    // ---------- parametrlər ----------
    private fun showSettings() {
        val ll = LinearLayout(this)
        ll.orientation = LinearLayout.VERTICAL
        ll.setPadding(48, 24, 48, 0)

        fun field(label: String, value: Int): EditText {
            val tv = TextView(this)
            tv.text = label
            tv.textSize = 13f
            tv.setPadding(0, 16, 0, 0)
            ll.addView(tv)
            val e = EditText(this)
            e.setText(value.toString())
            e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            ll.addView(e)
            return e
        }

        val fCount = field("İşlənəcək profil sayı (0 = hamısı)", Store.limitCount)
        val fFrom = field("Başlama sırası (siyahıda neçənci profildən)", Store.startFrom)
        val fWait = field("Başlamazdan əvvəl gözləmə (dəqiqə)", Store.startDelayMin)
        val fEnd = field("Bitiş saatı: bu saatdan sonra dayan (0-23, -1 = yox)", Store.endHour)
        val fMin = field("Minimum interval (saniyə, ən az 5)", Store.minDelay)
        val fMax = field("Maksimum interval (saniyə)", Store.maxDelay)
        val fBe = field("Hər neçə profildən sonra uzun fasilə (0 = yox)", Store.breakEvery)
        val fBm = field("Uzun fasilənin müddəti (dəqiqə)", Store.breakMin)
        val fDay = field("Gündəlik limit (0 = limitsiz)", Store.dailyLimit)

        val cb = CheckBox(this)
        cb.text = "Tam avtomatik (söndürülsə, Follow-a özünüz basırsınız)"
        cb.isChecked = Store.auto
        cb.setPadding(0, 24, 0, 24)
        ll.addView(cb)

        val cb2 = CheckBox(this)
        cb2.text = "Hər profili axtarış bölməsinə adı yazaraq aç"
        cb2.isChecked = Store.useSearch
        cb2.setPadding(0, 0, 0, 24)
        ll.addView(cb2)

        val sv = ScrollView(this)
        sv.addView(ll)

        AlertDialog.Builder(this)
            .setTitle("Parametrlər")
            .setView(sv)
            .setPositiveButton("Yadda saxla") { _, _ ->
                fun n(e: EditText, d: Int) = e.text.toString().trim().toIntOrNull() ?: d
                Store.limitCount = maxOf(0, n(fCount, 50))
                Store.startFrom = maxOf(1, n(fFrom, 1))
                Store.startDelayMin = maxOf(0, n(fWait, 0))
                Store.endHour = n(fEnd, -1).coerceIn(-1, 23)
                val mn = maxOf(5, n(fMin, 30))
                Store.minDelay = mn
                Store.maxDelay = maxOf(mn, n(fMax, 90))
                Store.breakEvery = maxOf(0, n(fBe, 20))
                Store.breakMin = maxOf(1, n(fBm, 5))
                Store.dailyLimit = maxOf(0, n(fDay, 100))
                Store.auto = cb.isChecked
                Store.useSearch = cb2.isChecked
                toast("Parametrlər yadda saxlandı")
            }
            .setNegativeButton("Ləğv et", null)
            .show()
    }
}
