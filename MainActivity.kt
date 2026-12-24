package com.dichpd

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions

class MainActivity : Activity() {

    companion object {
        val NAMES = arrayOf(
            "Tiếng Việt", "English", "中文", "日本語", "한국어",
            "ไทย", "Indonesia", "Français", "Deutsch", "Español",
            "Русский", "Português", "Italiano", "العربية", "हिन्दी", "Türkçe"
        )

        val CODES = arrayOf(
            "vi", "en", "zh", "ja", "ko",
            "th", "id", "fr", "de", "es",
            "ru", "pt", "it", "ar", "hi", "tr"
        )
    }

    private lateinit var sp: android.content.SharedPreferences
    private lateinit var status: TextView

    private fun dp(n: Int): Int = (n * resources.displayMetrics.density).toInt()
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun btn(t: String, f: () -> Unit): Button {
        val b = Button(this)
        b.text = t
        b.isAllCaps = false
        b.setOnClickListener { f() }
        return b
    }

    private fun label(t: String): TextView {
        val v = TextView(this)
        v.text = t
        v.setTextColor(Color.WHITE)
        v.setPadding(0, dp(12), 0, dp(2))
        return v
    }

    private fun spinner(items: Array<String>, key: String): Spinner {
        val s = Spinner(this)
        s.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        s.setSelection(sp.getInt(key, 0))
        s.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) {
                sp.edit().putInt(key, i).apply()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        return s
    }

    private fun seek(root: LinearLayout, text: String, key: String, min: Int, max: Int, def: Int) {
        val tv = label("")
        val sb = SeekBar(this)
        sb.max = max - min
        val cur = sp.getInt(key, def)
        sb.progress = cur - min
        tv.text = text + ": " + cur

        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                sp.edit().putInt(key, p + min).apply()
                tv.text = text + ": " + (p + min)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })

        root.addView(tv)
        root.addView(sb)
    }

    private fun field(root: LinearLayout, hint: String, key: String, def: String, pwd: Boolean) {
        val e = EditText(this)
        e.hint = hint
        e.setTextColor(Color.WHITE)
        e.setHintTextColor(Color.GRAY)
        e.isSingleLine = true
        e.setText(sp.getString(key, def))

        if (pwd) {
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        e.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(x: Editable?) {
                sp.edit().putString(key, x?.toString() ?: "").apply()
            }
            override fun beforeTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(x: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        root.addView(e)
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        sp = getSharedPreferences("d", 0)

        val sc = ScrollView(this)
        sc.setBackgroundColor(Color.parseColor("#0A0F14"))
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(40), dp(16), dp(24))
        sc.addView(root)

        val title = TextView(this)
        title.text = "🌐 Dịch phụ đề trên màn hình"
        title.textSize = 22f
        title.setTextColor(Color.WHITE)
        root.addView(title)

        val info = TextView(this)
        info.text = "App đọc chữ phụ đề hoặc nghe giọng nói rồi hiện bản dịch."
        info.setTextColor(Color.GRAY)
        root.addView(info)

        status = label("")
        root.addView(status)

        root.addView(label("Bước 1: Quyền hiển thị"))
        root.addView(btn("Cấp quyền hiển thị") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
        })

        root.addView(label("Bước 2: Chữ phụ đề trên video"))
        root.addView(spinner(arrayOf(
            "Chữ Latin (Anh, Pháp, Đức...)",
            "Chữ Trung",
            "Chữ Nhật",
            "Chữ Hàn"
        ), "script"))

        root.addView(label("Dịch sang"))
        root.addView(spinner(NAMES, "tgt"))

        root.addView(btn("Tải gói dịch (cần mạng, lần đầu)") {
            downloadModels()
        })

        root.addView(label("Nguồn để dịch"))
        root.addView(spinner(arrayOf(
            "Đọc chữ trên màn hình",
            "Nghe: Whisper",
            "Nghe: Gemini"
        ), "mode"))

        field(root, "API Base", "ab", "https://api.groq.com/openai/v1", false)
        field(root, "Khóa API", "ak", "", true)
        field(root, "Model", "am", "whisper-large-v3-turbo", false)
        field(root, "Ngôn ngữ nói (để trống: tự nhận). VD: en, vi", "al", "", false)

        seek(root, "Độ dài mỗi đoạn nghe (giây)", "chunk", 4, 10, 6)

        root.addView(label("Bước 3: Chọn vùng chứa phụ đề"))
        seek(root, "Vùng quét bắt đầu từ (% chiều cao)", "top", 40, 95, 78)
        seek(root, "Chiều cao vùng quét (%)", "hgt", 5, 40, 18)
        seek(root, "Cỡ chữ bản dịch", "sz", 12, 36, 20)

        root.addView(btn("Xem vùng quét (5 giây)") {
            previewBox()
        })

        root.addView(label("Vị trí bản dịch"))
        root.addView(spinner(arrayOf("Ngay trên vùng quét", "Đầu màn hình"), "pos"))

        root.addView(label("Bước 4: Bắt đầu"))
        root.addView(btn("▶ Bắt đầu dịch") { start() })
        root.addView(btn("■ Dừng") {
            val i = Intent(this, CaptureService::class.java)
            i.action = "STOP"
            startService(i)
            toast("Đã dừng")
        })

        val note = TextView(this)
        note.text = "\nLưu ý: một số video có bản quyền sẽ chặn thu âm/quay màn hình."
        note.setTextColor(Color.GRAY)
        root.addView(note)

        setContentView(sc)

        val perms = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        perms.add(Manifest.permission.RECORD_AUDIO)
        requestPermissions(perms.toTypedArray(), 3)
    }

    override fun onResume() {
        super.onResume()
        status.text = if (Settings.canDrawOverlays(this))
            "✓ Đã có quyền hiển thị"
        else
            "✗ Chưa cấp quyền hiển thị"
    }

    private fun downloadModels() {
        val tg = CODES[sp.getInt("tgt", 0)]
        val src = when (sp.getInt("script", 0)) {
            1 -> "zh"
            2 -> "ja"
            3 -> "ko"
            else -> "en"
        }

        if (src == tg) {
            toast("Ngôn ngữ nguồn và đích trùng nhau")
            return
        }

        toast("Đang tải gói dịch...")
        val tr = Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(src)
                .setTargetLanguage(tg)
                .build()
        )

        tr.downloadModelIfNeeded()
            .addOnSuccessListener { toast("Đã tải xong gói dịch") }
            .addOnFailureListener { toast("Tải thất bại, kiểm tra mạng") }
    }

    private fun previewBox() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Hãy cấp quyền hiển thị trước")
            return
        }

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = resources.displayMetrics
        val y0 = (dm.heightPixels * sp.getInt("top", 78) / 100f).toInt()
        val hs = (dm.heightPixels * sp.getInt("hgt", 18) / 100f).toInt()

        val v = View(this)
        v.setBackgroundColor(0x66FF0000)

        val lp = WindowManager.LayoutParams(
            dm.widthPixels,
            hs,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        lp.y = y0

        wm.addView(v, lp)
        Handler(Looper.getMainLooper()).postDelayed({
            try { wm.removeView(v) } catch (e: Exception) {}
        }, 5000)

        moveTaskToBack(true)
    }

    private fun start() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Hãy cấp quyền hiển thị trước")
            return
        }

        val m = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(m.createScreenCaptureIntent(), 2)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(rq: Int, rs: Int, d: Intent?) {
        super.onActivityResult(rq, rs, d)
        if (rq == 2 && rs == RESULT_OK && d != null) {
            val i = Intent(this, CaptureService::class.java)
            i.putExtra("code", rs)
            i.putExtra("data", d)
            startForegroundService(i)
            toast("Đã bắt đầu")
            moveTaskToBack(true)
        }
    }
}
