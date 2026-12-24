package com.dichpd

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

class CaptureService : Service() {

    private val h = Handler(Looper.getMainLooper())
    private var mp: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var ir: ImageReader? = null
    private var rec: TextRecognizer? = null
    private var ov: TextView? = null
    private lateinit var wm: WindowManager

    private val translators = HashMap<String, Translator>()

    private var w = 0
    private var hh = 0
    private var dpi = 0
    private var top = 78
    private var hgt = 18
    private var sz = 20
    private var pos = 0
    private var script = 0
    private var tgt = "vi"

    private var last = ""
    private var empty = 0
    private var busy = false

    @Volatile
    private var running = false

    private var mode = 0
    private var provider = 0
    private var apiBase = ""
    private var apiKey = ""
    private var model = ""
    private var langHint = ""
    private var chunk = 6

    private var audio: AudioRecord? = null
    private val exec = Executors.newSingleThreadExecutor()
    private val hideR = Runnable { show("") }

    override fun onBind(i: Intent?): IBinder? = null

    private fun fg() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel("cap", "Dịch phụ đề", NotificationManager.IMPORTANCE_LOW)
        )

        val si = Intent(this, CaptureService::class.java)
        si.action = "STOP"

        val pi = PendingIntent.getService(
            this,
            0,
            si,
            PendingIntent.FLAG_IMMUTABLE
        )

        val act = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_pause),
            "Dừng",
            pi
        ).build()

        val n = Notification.Builder(this, "cap")
            .setContentTitle("Đang dịch phụ đề")
            .setContentText("Bấm Dừng để tắt")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .addAction(act)
            .build()

        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                1,
                n,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(1, n)
        }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i == null || i.action == "STOP") {
            stopSelf()
            return START_NOT_STICKY
        }

        fg()

        val code = i.getIntExtra("code", 0)
        @Suppress("DEPRECATION")
        val data = i.getParcelableExtra<Intent>("data")

        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mpm.getMediaProjection(code, data)
        mp = p

        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, h)

        val sp = getSharedPreferences("d", 0)

        top = sp.getInt("top", 78)
        hgt = sp.getInt("hgt", 18)
        sz = sp.getInt("sz", 20)
        pos = sp.getInt("pos", 0)
        script = sp.getInt("script", 0)
        tgt = MainActivity.CODES[sp.getInt("tgt", 0)]

        mode = sp.getInt("mode", 0)
        provider = mode

        apiBase = (sp.getString("ab", "") ?: "").trim()
        apiKey = (sp.getString("ak", "") ?: "").trim()
        model = (sp.getString("am", "") ?: "").trim()
        langHint = (sp.getString("al", "") ?: "").trim()
        chunk = sp.getInt("chunk", 6)

        rec = when (script) {
            1 -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            2 -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            3 -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }

        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        measure()

        if (mode == 0) {
            val reader = ImageReader.newInstance(w, hh, PixelFormat.RGBA_8888, 2)
            ir = reader

            vd = p.createVirtualDisplay(
                "cap",
                w,
                hh,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                null
            )

            makeOverlay()
            running = true
            h.postDelayed(tick, 1000)
        } else {
            makeOverlay()
            running = true
            startAudio()
        }

        return START_NOT_STICKY
    }

    private fun measure() {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        w = dm.widthPixels
        hh = dm.heightPixels
        dpi = dm.densityDpi
    }

    private fun makeOverlay() {
        val t = TextView(this)
        t.setTextColor(Color.WHITE)
        t.textSize = sz.toFloat()
        t.setBackgroundColor(0xCC000000.toInt())
        t.setPadding(24, 10, 24, 10)
        t.gravity = Gravity.CENTER
        t.maxLines = 4
        t.visibility = View.GONE

        ov = t

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )

        place(lp)
        wm.addView(t, lp)
    }

    private fun place(lp: WindowManager.LayoutParams) {
        val y0 = (hh * top / 100f).toInt()

        if (mode != 0 && pos == 0) {
            lp.gravity = Gravity.BOTTOM
            lp.y = hh / 12
        } else if (pos == 0) {
            lp.gravity = Gravity.BOTTOM
            lp.y = hh - y0
        } else {
            lp.gravity = Gravity.TOP
            lp.y = 40
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            try {
                grab()
            } catch (e: Exception) {
                busy = false
            }
            h.postDelayed(this, 900)
        }
    }

    private fun grab() {
        if (busy) return

        val img = ir?.acquireLatestImage() ?: return
        val pl = img.planes[0]
        val rs = pl.rowStride
        val ps = pl.pixelStride
        val bw = rs / ps

        val full = Bitmap.createBitmap(bw, img.height, Bitmap.Config.ARGB_8888)
        full.copyPixelsFromBuffer(pl.buffer)
        img.close()

        val y0 = (hh * top / 100f).toInt().coerceIn(0, hh - 4)
        val hs = (hh * hgt / 100f).toInt().coerceIn(4, hh - y0)
        val cw = Math.min(w, full.width)

        val crop = Bitmap.createBitmap(full, 0, y0, cw, hs)
        full.recycle()

        busy = true
        rec!!.process(InputImage.fromBitmap(crop, 0))
            .addOnSuccessListener { r ->
                crop.recycle()
                onText(r.text.replace("\n", " ").trim())
            }
            .addOnFailureListener {
                crop.recycle()
                busy = false
            }
    }

    private fun onText(t: String) {
        if (t.length < 2) {
            empty++
            if (empty >= 3) {
                show("")
                last = ""
            }
            busy = false
            return
        }

        empty = 0
        if (t == last) {
            busy = false
            return
        }

        last = t

        val fixed = when (script) {
            1 -> "zh"
            2 -> "ja"
            3 -> "ko"
            else -> ""
        }

        if (fixed.isNotEmpty()) {
            trText(t, fixed) { o ->
                show(o)
                busy = false
            }
        } else {
            LanguageIdentification.getClient().identifyLanguage(t)
                .addOnSuccessListener { c ->
                    trText(t, if (c == "und") "en" else c) { o ->
                        show(o)
                        busy = false
                    }
                }
                .addOnFailureListener {
                    trText(t, "en") { o ->
                        show(o)
                        busy = false
                    }
                }
        }
    }

    private fun trText(t: String, code: String, cb: (String) -> Unit) {
        val src = TranslateLanguage.fromLanguageTag(code)
        if (src == null) {
            cb("")
            return
        }

        if (src == tgt) {
            cb(t)
            return
        }

        val key = src + ">" + tgt
        val tr = translators.getOrPut(key) {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(src)
                    .setTargetLanguage(tgt)
                    .build()
            )
        }

        tr.downloadModelIfNeeded()
            .addOnSuccessListener {
                tr.translate(t)
                    .addOnSuccessListener { o -> cb(o) }
                    .addOnFailureListener { cb("") }
            }
            .addOnFailureListener {
                cb("(Chưa tải được gói dịch)")
            }
    }

    private fun toast(t: String) {
        h.post {
            Toast.makeText(this, t, Toast.LENGTH_LONG).show()
        }
    }

    private fun startAudio() {
        if (Build.VERSION.SDK_INT < 29) {
            toast("Máy cần Android 10 trở lên")
            stopSelf()
            return
        }

        if (apiKey.isEmpty()) {
            toast("Chưa nhập khóa API")
            stopSelf()
            return
        }

        if (provider != 1 && provider != 2) {
            toast("Nguồn không hợp lệ")
            stopSelf()
            return
        }

        val p = mp ?: return

        val ar: AudioRecord
        try {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(p)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()

            val ch = AudioFormat.CHANNEL_IN_STEREO
            val min = AudioRecord.getMinBufferSize(
                48000,
                ch,
                AudioFormat.ENCODING_PCM_16BIT
            )

            ar = AudioRecord.Builder()
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(48000)
                        .setChannelMask(ch)
                        .build()
                )
                .setBufferSizeInBytes(Math.max(min, 48000 * 4))
                .setAudioPlaybackCaptureConfig(cfg)
                .build()

            ar.startRecording()
        } catch (e: Exception) {
            toast("Không thu được âm thanh: " + (e.message ?: ""))
            stopSelf()
            return
        }

        audio = ar
        toast("Đang nghe... bản dịch trễ vài giây")

        Thread {
            val buf = ShortArray(9600)
            val pcm = ByteArrayOutputStream()
            var energy = 0L
            var cnt = 0L
            val target = 16000 * 2 * chunk

            while (running) {
                val n = ar.read(buf, 0, buf.size)
                if (n <= 0) {
                    try {
                        Thread.sleep(20)
                    } catch (e: Exception) {
                    }
                    continue
                }

                var i = 0
                while (i + 5 < n) {
                    val sm = (buf[i] + buf[i + 1] + buf[i + 2] + buf[i + 3] + buf[i + 4] + buf[i + 5]) / 6
                    pcm.write(sm and 0xFF)
                    pcm.write((sm shr 8) and 0xFF)
                    energy += Math.abs(sm)
                    cnt++
                    i += 6
                }

                if (pcm.size() >= target) {
                    val bytes = pcm.toByteArray()
                    p
