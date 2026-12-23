package com.allsensi.pro

import android.animation.ValueAnimator
import android.app.*
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import androidx.core.app.NotificationCompat
import kotlin.math.cos
import kotlin.math.sin
import kotlin.system.exitProcess

class ShizukuShellService : IShizukuEngine.Stub() {
    override fun runCmd(command: String): String {
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("sh", "-c", command))
            val out = p.inputStream.bufferedReader().readText()
            val err = p.errorStream.bufferedReader().readText()
            p.waitFor()
            if (out.isNotBlank()) out.trim() else err.trim()
        } catch (e: Exception) {
            "ERR: ${e.message}"
        }
    }

    override fun destroy() {
        exitProcess(0)
    }
}

class DragonOverlayService : Service() {

    companion object {
        const val ACTION_TEST_DRAGON = "com.allsensi.pro.TEST_DRAGON"
        const val ACTION_STOP = "com.allsensi.pro.STOP_OVERLAY"
    }

    private lateinit var wm: WindowManager
    private var hudView: View? = null
    private var dragonBanner: View? = null
    private var crosshairView: View? = null
    private var crosshairOn = false

    private val handler = Handler(Looper.getMainLooper())
    private var frameCount = 0
    private var lastFpsTime = 0L
    private var currentFps = 0
    private var lastFfTrigger = 0L
    private var running = false

    private val fpsCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            frameCount++
            val now = System.currentTimeMillis()
            if (lastFpsTime == 0L) lastFpsTime = now
            val diff = now - lastFpsTime
            if (diff >= 1000L) {
                currentFps = ((frameCount * 1000L) / diff).toInt()
                frameCount = 0
                lastFpsTime = now
                updateHudText()
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val detectorLoop = object : Runnable {
        override fun run() {
            if (!running) return
            checkForegroundGame()
            updateHudText()
            handler.postDelayed(this, 1600L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        startForegroundNotif()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        showHudPill()
        Choreographer.getInstance().postFrameCallback(fpsCallback)
        handler.post(detectorLoop)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopSelf()
            ACTION_TEST_DRAGON -> showDragonEntrance("MODO DRAGÃO • TURBO ATIVADO")
        }
        return START_STICKY
    }

    private fun startForegroundNotif() {
        val chId = "allsensi_dragon_hud"
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(chId, "Dragon HUD", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notif = NotificationCompat.Builder(this, chId)
            .setContentTitle("ALL SENSI PRO • Dragon HUD")
            .setContentText("Monitorando Free Fire, FPS real e temperatura")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notif)
        }
    }

    private fun checkForegroundGame() {
        val usm = getSystemService(USAGE_STATS_SERVICE) as? UsageStatsManager ?: return
        val now = System.currentTimeMillis()
        val events = runCatching { usm.queryEvents(now - 2500L, now) }.getOrNull() ?: return
        val ev = UsageEvents.Event()
        var topPkg = ""
        while (events.hasNextEvent()) {
            events.getNextEvent(ev)
            @Suppress("DEPRECATION")
            val isResumed = ev.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                ev.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
            if (isResumed) topPkg = ev.packageName ?: ""
        }
        if ((topPkg == "com.dts.freefireth" || topPkg == "com.dts.freefiremax") && now - lastFfTrigger > 25000L) {
            lastFfTrigger = now
            val label = if (topPkg.endsWith("max")) "FREE FIRE MAX DETECTADO" else "FREE FIRE DETECTADO"
            showDragonEntrance("🐉 $label • TURBO ON")
        }
    }

    private fun getTempC(): Float {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
    }

    private fun updateHudText() {
        val temp = getTempC()
        hudView?.findViewById<TextView>(201)?.text = "🐉 ${currentFps}FPS • %.1f°C".format(temp)
    }

    private fun overlayType() = if (Build.VERSION.SDK_INT >= 26)
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun showHudPill() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(22, 12, 22, 12)
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EB0E0E0E"))
                setStroke(3, Color.parseColor("#FF6B00"))
                cornerRadius = 48f
            }
        }
        val info = TextView(this).apply {
            id = 201
            text = "🐉 --FPS • --°C"
            setTextColor(Color.parseColor("#FF9500"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
        }
        val mira = TextView(this).apply {
            text = "   🎯"
            textSize = 15f
            setOnClickListener { toggleCrosshair() }
        }
        val dragonBtn = TextView(this).apply {
            text = "   🐉"
            textSize = 15f
            setOnClickListener { showDragonEntrance("🐉 MODO DRAGÃO ATIVO") }
        }
        val close = TextView(this).apply {
            text = "   ✖"
            setTextColor(Color.parseColor("#FDA4AF"))
            textSize = 14f
            setOnClickListener { stopSelf() }
        }
        box.addView(info); box.addView(mira); box.addView(dragonBtn); box.addView(close)

        val params = WindowManager.LayoutParams(-2, -2, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24; y = 160
        }

        box.setOnTouchListener(object : View.OnTouchListener {
            var ix = 0; var iy = 0; var tx = 0f; var ty = 0f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { ix = params.x; iy = params.y; tx = e.rawX; ty = e.rawY; return false }
                    MotionEvent.ACTION_MOVE -> {
                        params.x = ix + (e.rawX - tx).toInt()
                        params.y = iy + (e.rawY - ty).toInt()
                        wm.updateViewLayout(box, params); return true
                    }
                }
                return false
            }
        })
        hudView = box
        wm.addView(hudView, params)
    }

    private fun toggleCrosshair() {
        if (crosshairOn) {
            crosshairView?.let { runCatching { wm.removeView(it) } }
            crosshairView = null; crosshairOn = false
        } else {
            val dot = TextView(this).apply {
                text = "+"; textSize = 22f
                setTextColor(Color.parseColor("#FF6B00"))
                setTypeface(null, Typeface.BOLD)
            }
            val p = WindowManager.LayoutParams(-2, -2, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT).apply { gravity = Gravity.CENTER }
            crosshairView = dot
            wm.addView(crosshairView, p)
            crosshairOn = true
        }
    }

    private fun showDragonEntrance(subtitle: String) {
        if (dragonBanner != null) return
        val banner = DragonBannerView(this, subtitle)
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            (resources.displayMetrics.density * 155).toInt(),
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (resources.displayMetrics.density * 48).toInt()
        }
        dragonBanner = banner
        runCatching { wm.addView(dragonBanner, p) }
        banner.startAnimation {
            dragonBanner?.let { runCatching { wm.removeView(it) } }
            dragonBanner = null
        }
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
        handler.removeCallbacks(detectorLoop)
        Choreographer.getInstance().removeFrameCallback(fpsCallback)
        hudView?.let { runCatching { wm.removeView(it) } }
        dragonBanner?.let { runCatching { wm.removeView(it) } }
        crosshairView?.let { runCatching { wm.removeView(it) } }
    }
}

class DragonBannerView(context: Context, private val titleText: String) : View(context) {
    private var animProgress = 0f
    private var pulse = 0f
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 4f; color = Color.parseColor("#FF6B00")
    }
    private val dragonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.parseColor("#FF7A00")
    }
    private val flamePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 36f; typeface = Typeface.DEFAULT_BOLD
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFBE73"); textSize = 24f; typeface = Typeface.DEFAULT_BOLD
    }

    fun startAnimation(onEnd: () -> Unit) {
        val enter = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 650
            interpolator = DecelerateInterpolator()
            addUpdateListener { animProgress = it.animatedValue as Float; invalidate() }
        }
        val glow = ValueAnimator.ofFloat(0f, 6.28f).apply {
            duration = 3400
            addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
        }
        enter.start()
        glow.start()
        this@DragonBannerView.postDelayed({
            ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 400
                addUpdateListener { animProgress = it.animatedValue as Float; invalidate() }
                start()
            }
            this@DragonBannerView.postDelayed({ onEnd() }, 420)
        }, 3200)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        val pad = w * 0.05f
        val shiftX = (1f - animProgress) * (-w)
        canvas.save()
        canvas.translate(shiftX, 0f)

        val rect = RectF(pad, 14f, w - pad, h - 14f)
        bgPaint.shader = LinearGradient(0f, 0f, w, h,
            Color.parseColor("#F0140A04"), Color.parseColor("#F0080808"), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(rect, 34f, 34f, bgPaint)
        canvas.drawRoundRect(rect, 34f, 34f, strokePaint)

        val cx = pad + 88f
        val cy = h / 2f
        val wingFlap = sin(pulse * 4f) * 10f

        for (i in 0..4) {
            flamePaint.color = if (i % 2 == 0) Color.parseColor("#FF4500") else Color.parseColor("#FFB800")
            val fx = cx + 48f + i * 16f + cos(pulse * 5f + i) * 5f
            val fy = cy + sin(pulse * 6f + i) * 8f
            canvas.drawCircle(fx, fy, 10f - i * 1.4f, flamePaint)
        }

        val path = Path().apply {
            moveTo(cx - 45f, cy - 10f)
            lineTo(cx - 65f, cy - 42f + wingFlap)
            lineTo(cx - 18f, cy - 22f)
            lineTo(cx - 5f, cy - 45f)
            lineTo(cx + 10f, cy - 18f)
            lineTo(cx + 46f, cy - 6f)
            lineTo(cx + 22f, cy + 10f)
            lineTo(cx + 38f, cy + 20f)
            lineTo(cx - 8f, cy + 26f)
            lineTo(cx - 55f, cy + 36f - wingFlap * 0.5f)
            close()
        }
        canvas.drawPath(path, dragonPaint)

        flamePaint.color = Color.WHITE
        canvas.drawCircle(cx + 14f, cy - 6f, 4.5f, flamePaint)

        textPaint.textSize = w * 0.043f
        subPaint.textSize = w * 0.029f
        canvas.drawText("ALL SENSI PRO", pad + 185f, cy - 6f, textPaint)
        canvas.drawText(titleText, pad + 185f, cy + 30f, subPaint)
        canvas.restore()
    }
}
