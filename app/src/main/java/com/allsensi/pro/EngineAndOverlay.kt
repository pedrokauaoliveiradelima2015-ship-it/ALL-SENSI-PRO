package com.allsensi.pro

import android.animation.ValueAnimator
import android.app.*
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.provider.Settings
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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

object ShizukuBridge {
    private var initialized = false
    private var shellService: IShizukuEngine? = null
    private lateinit var args: Shizuku.UserServiceArgs
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())
    var onStatusChange: (() -> Unit)? = null

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            shellService = IShizukuEngine.Stub.asInterface(service)
            mainHandler.post { onStatusChange?.invoke() }
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
            mainHandler.post { onStatusChange?.invoke() }
        }
    }

    private val binderListener = Shizuku.OnBinderReceivedListener {
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            Shizuku.bindUserService(args, conn)
        }
    }

    private val permListener = Shizuku.OnRequestPermissionResultListener { code, res ->
        if (code == 1001 && res == PackageManager.PERMISSION_GRANTED) {
            Shizuku.bindUserService(args, conn)
        }
    }

    fun init() {
        if (initialized) return
        initialized = true
        args = Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, ShizukuShellService::class.java.name)
        ).daemon(false).processNameSuffix("shizuku_shell")
            .debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE)
        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addRequestPermissionResultListener(permListener)
        if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            Shizuku.bindUserService(args, conn)
        }
    }

    fun isReady(): Boolean =
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED && shellService != null

    fun connectOrRequest(context: Context) {
        init()
        if (!Shizuku.pingBinder()) {
            Toast.makeText(context, "Abra o app Shizuku e ative a Depuração sem Fio!", Toast.LENGTH_LONG).show()
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1001)
        } else {
            Shizuku.bindUserService(args, conn)
            Toast.makeText(context, "Shizuku conectado!", Toast.LENGTH_SHORT).show()
        }
    }

    fun runAsync(cmd: String, onDone: (String) -> Unit) {
        ioScope.launch {
            val svc = shellService
            val res = if (svc == null) "NO_SHIZUKU" else svc.runCmd(cmd)
            mainHandler.post { onDone(res) }
        }
    }
}

class CrosshairOverlayView(context: Context) : View(context) {
    var style = 0
    var color = Color.parseColor("#FF6B00")
    var sizeLevel = 1

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = 4f
        strokeCap = Paint.Cap.ROUND
        style = Paint.Style.STROKE
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = when (sizeLevel) { 0 -> 10f; 2 -> 28f; else -> 18f }
        paint.color = color
        when (style) {
            0 -> {
                paint.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, r * 0.35f, paint)
            }
            1 -> {
                paint.style = Paint.Style.STROKE
                canvas.drawLine(cx - r, cy, cx + r, cy, paint)
                canvas.drawLine(cx, cy - r, cx, cy + r, paint)
            }
            2 -> {
                paint.style = Paint.Style.STROKE
                canvas.drawCircle(cx, cy, r * 0.6f, paint)
                canvas.drawLine(cx - r, cy, cx - r * 0.3f, cy, paint)
                canvas.drawLine(cx + r * 0.3f, cy, cx + r, cy, paint)
                canvas.drawLine(cx, cy - r, cx, cy - r * 0.3f, paint)
                canvas.drawLine(cx, cy + r * 0.3f, cx, cy + r, paint)
            }
        }
    }
}

class DragonOverlayService : Service() {

    companion object {
        const val ACTION_TEST_DRAGON = "com.allsensi.pro.TEST_DRAGON"
        const val ACTION_STOP = "com.allsensi.pro.STOP_OVERLAY"
    }

    private lateinit var wm: WindowManager
    private var hudView: View? = null
    private var panelView: View? = null
    private var panelOpen = false
    private var dragonBanner: View? = null
    private var crosshairView: CrosshairOverlayView? = null

    private var crosshairOn = false
    private var crosshairStyle = 0
    private var crosshairColor = Color.parseColor("#FF6B00")
    private var crosshairSize = 1

    private val handler = Handler(Looper.getMainLooper())
    private var frameCount = 0
    private var lastFpsTime = 0L
    private var currentFps = 0
    private var lastFfTrigger = 0L
    private var running = false
    private val clockFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val clockFullFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private var panelStatsTxt: TextView? = null
    private var panelLogTxt: TextView? = null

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
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        ShizukuBridge.init()
        startForegroundNotif()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        showHudPill()
        Choreographer.getInstance().postFrameCallback(fpsCallback)
        handler.post(detectorLoop)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopSelf()
            ACTION_TEST_DRAGON -> showDragonEntrance("MODO DRAGÃO • PAINEL ATIVO")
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
            .setContentTitle("ALL SENSI PRO • Game Panel")
            .setContentText("Toque na bolinha flutuante para abrir o painel dentro do jogo")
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
        val events = runCatching { usm.queryEvents(now - 2200L, now) }.getOrNull() ?: return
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
            val label = if (topPkg.endsWith("max")) "FREE FIRE MAX" else "FREE FIRE"
            showDragonEntrance("🐉 $label • TOQUE NA BOLINHA")
        }
    }

    private fun getTempC(): Float {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
    }

    private fun getFreeRamMb(): Long {
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return mi.availMem / 1048576L
    }

    private fun updateHudText() {
        val now = Date()
        val temp = getTempC()
        hudView?.findViewById<TextView>(201)?.text = "🐉 ${currentFps}FPS • ${clockFmt.format(now)}"
        if (panelOpen) {
            panelStatsTxt?.text = "🕒 ${clockFullFmt.format(now)}  |  ⚡ ${currentFps} FPS  |  🌡️ %.1f°C  |  RAM: ${getFreeRamMb()}MB".format(temp)
        }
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
                setColor(Color.parseColor("#EB0D0D0D"))
                setStroke(3, Color.parseColor("#FF6B00"))
                cornerRadius = 48f
            }
        }
        val info = TextView(this).apply {
            id = 201
            text = "🐉 --FPS • --:--"
            setTextColor(Color.parseColor("#FF9500"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
        }
        box.addView(info)

        val params = WindowManager.LayoutParams(-2, -2, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24; y = 140
        }

        box.setOnTouchListener(object : View.OnTouchListener {
            var ix = 0; var iy = 0; var tx = 0f; var ty = 0f; var moved = false
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> {
                        ix = params.x; iy = params.y; tx = e.rawX; ty = e.rawY; moved = false; return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.rawX - tx).toInt(); val dy = (e.rawY - ty).toInt()
                        if (kotlin.math.abs(dx) > 10 || kotlin.math.abs(dy) > 10) moved = true
                        params.x = ix + dx; params.y = iy + dy
                        wm.updateViewLayout(box, params); return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved) togglePanel()
                        return true
                    }
                }
                return false
            }
        })
        hudView = box
        wm.addView(hudView, params)
    }

    private fun togglePanel() {
        if (panelOpen) closePanel() else openPanel()
    }

    private fun closePanel() {
        panelView?.let { runCatching { wm.removeView(it) } }
        panelView = null
        panelOpen = false
    }

    private fun openPanel() {
        if (panelView != null) return
        val d = resources.displayMetrics.density
        val maxH = minOf((resources.displayMetrics.heightPixels * 0.78).toInt(), (430 * d).toInt())
        val widthPx = minOf((resources.displayMetrics.widthPixels * 0.88).toInt(), (315 * d).toInt())

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5101010"))
                setStroke(3, Color.parseColor("#FF6B00"))
                cornerRadius = 32f
            }
        }

        val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topRow.addView(TextView(this).apply {
            text = "🐉 PAINEL IN-GAME"; textSize = 14f; setTextColor(Color.parseColor("#FF6B00"))
            typeface = Typeface.DEFAULT_BOLD; layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        topRow.addView(smallBtn("▼ Minimizar", false) { closePanel() })
        topRow.addView(smallBtn("✖ Sair", false) { stopSelf() })
        card.addView(topRow)

        panelStatsTxt = TextView(this).apply {
            textSize = 11f; setTextColor(Color.parseColor("#FFBE73")); setPadding(0, 8, 0, 8)
            typeface = Typeface.DEFAULT_BOLD
        }
        card.addView(panelStatsTxt)

        val scroll = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        body.addView(secTitle("⚡ Otimização & Memória"))
        body.addView(rowOf(
            smallBtn("🧹 Limpar RAM & Cache", true) {
                val before = getFreeRamMb()
                runPanelShizuku("am kill-all; pm trim-caches 512M") {
                    val after = getFreeRamMb()
                    panelLogTxt?.text = "🧹 RAM: ${before}MB -> ${after}MB livres!"
                }
            },
            smallBtn("🐉 Dragão", false) { showDragonEntrance("🐉 MODO DRAGÃO ATIVO") }
        ))

        body.addView(secTitle("🧱 Gráfico Minecraft & Resolução"))
        body.addView(rowOf(
            smallBtn("Minecraft 0.35x", true) {
                runPanelShizuku("cmd game mode performance com.dts.freefireth; cmd game set --downscale 0.35 --fps 120 com.dts.freefireth; cmd game mode performance com.dts.freefiremax; cmd game set --downscale 0.35 --fps 120 com.dts.freefiremax") {
                    panelLogTxt?.text = "🧱 Downscale 35% aplicado no FF!"
                }
            },
            smallBtn("Tela 540p", false) {
                runPanelShizuku("wm size 540x1200") { panelLogTxt?.text = "📐 Resolução 540p aplicada!" }
            },
            smallBtn("♻️ Normal", false) {
                runPanelShizuku("cmd game set --downscale disable com.dts.freefireth; cmd game set --downscale disable com.dts.freefiremax; wm size reset") {
                    panelLogTxt?.text = "♻️ Gráfico e Tela restaurados!"
                }
            }
        ))

        body.addView(secTitle("🚀 Touch Rápido & DPI"))
        body.addView(rowOf(
            smallBtn("DPI 480", false) { runPanelShizuku("wm density 480") { panelLogTxt?.text = "📏 DPI 480!" } },
            smallBtn("DPI 600", true) { runPanelShizuku("wm density 600") { panelLogTxt?.text = "📏 DPI 600!" } },
            smallBtn("DPI 720", false) { runPanelShizuku("wm density 720") { panelLogTxt?.text = "📏 DPI 720!" } },
            smallBtn("Reset", false) { runPanelShizuku("wm density reset") { panelLogTxt?.text = "♻️ DPI padrão!" } }
        ))
        body.addView(rowOf(
            smallBtn("Touch +4", false) { applyPointerSpeed(4) },
            smallBtn("Touch +7 (Máx)", true) { applyPointerSpeed(7) },
            smallBtn("Touch 0", false) { applyPointerSpeed(0) }
        ))

        body.addView(secTitle("🎯 Mira Central Customizável"))
        body.addView(rowOf(
            smallBtn("Ligar/Desligar", true) { crosshairOn = !crosshairOn; syncCrosshair() },
            smallBtn("● Ponto", false) { crosshairStyle = 0; crosshairOn = true; syncCrosshair() },
            smallBtn("+ Cruz", false) { crosshairStyle = 1; crosshairOn = true; syncCrosshair() },
            smallBtn("⊕ Alvo", false) { crosshairStyle = 2; crosshairOn = true; syncCrosshair() }
        ))
        body.addView(rowOf(
            smallBtn("Laranja", false) { crosshairColor = Color.parseColor("#FF6B00"); crosshairOn = true; syncCrosshair() },
            smallBtn("Vermelho", false) { crosshairColor = Color.parseColor("#FF2E2E"); crosshairOn = true; syncCrosshair() },
            smallBtn("Verde", false) { crosshairColor = Color.parseColor("#00FF66"); crosshairOn = true; syncCrosshair() },
            smallBtn("Ciano", false) { crosshairColor = Color.parseColor("#00E5FF"); crosshairOn = true; syncCrosshair() },
            smallBtn("Branco", false) { crosshairColor = Color.WHITE; crosshairOn = true; syncCrosshair() }
        ))
        body.addView(rowOf(
            smallBtn("Tam P", false) { crosshairSize = 0; crosshairOn = true; syncCrosshair() },
            smallBtn("Tam M", false) { crosshairSize = 1; crosshairOn = true; syncCrosshair() },
            smallBtn("Tam G", false) { crosshairSize = 2; crosshairOn = true; syncCrosshair() }
        ))

        scroll.addView(body)
        card.addView(scroll)

        panelLogTxt = TextView(this).apply {
            text = if (ShizukuBridge.isReady()) "✅ Shizuku pronto!" else "⚠️ Shizuku desconectado (mira/relógio funcionam)"
            textSize = 11f; setTextColor(Color.parseColor("#D8C7B8")); setPadding(0, 8, 0, 0)
        }
        card.addView(panelLogTxt)

        val p = WindowManager.LayoutParams(
            widthPx, maxH, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.CENTER }

        panelView = card
        panelOpen = true
        wm.addView(panelView, p)
        updateHudText()
    }

    private fun applyPointerSpeed(speed: Int) {
        if (Settings.System.canWrite(this)) {
            runCatching { Settings.System.putInt(contentResolver, "pointer_speed", speed) }
        }
        runPanelShizuku("settings put system pointer_speed $speed") {
            panelLogTxt?.text = "⚡ Velocidade Touch ajustada para $speed!"
        }
    }

    private fun runPanelShizuku(cmd: String, onOk: () -> Unit) {
        if (!ShizukuBridge.isReady()) {
            panelLogTxt?.text = "❌ Conecte o Shizuku no app primeiro!"
            return
        }
        ShizukuBridge.runAsyn        ShizukuBridge.runAsync(cmd) { onOk() }
    }

    private fun secTitle(t: String) = TextView(this).apply {
        text = t; textSize = 12f; setTextColor(Color.parseColor("#FF9500"))
        typeface = Typeface.DEFAULT_BOLD; setPadding(0, 12, 0, 6)
    }

    private fun rowOf(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { v ->
            v.layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(4, 3, 4, 3) }
            addView(v)
        }
    }

    private fun smallBtn(label: String, primary: Boolean, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 11f; gravity = Gravity.CENTER
        setPadding(10, 14, 10, 14)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (primary) Color.parseColor("#140700") else Color.parseColor("#FFE2C4"))
        background = GradientDrawable().apply {
            setColor(Color.parseColor(if (primary) "#FF6B00" else "#23150B"))
            if (!primary) setStroke(2, Color.parseColor("#5C310C"))
            cornerRadius = 18f
        }
        setOnClickListener { onClick() }
    }

    private fun syncCrosshair() {
        if (!crosshairOn) {
            crosshairView?.let { runCatching { wm.removeView(it) } }
            crosshairView = null
            return
        }
        if (crosshairView == null) {
            crosshairView = CrosshairOverlayView(this).apply {
                style = crosshairStyle
                color = crosshairColor
                sizeLevel = crosshairSize
            }
            val lp = WindowManager.LayoutParams(
                120, 120,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.CENTER }
            wm.addView(crosshairView, lp)
        } else {
            crosshairView?.apply {
                style = crosshairStyle
                color = crosshairColor
                sizeLevel = crosshairSize
                invalidate()
            }
        }
    }

    private fun showDragonEntrance(text: String) {
        dragonBanner?.let { runCatching { wm.removeView(it) } }
        val tv = TextView(this).apply {
            this.text = text
            textSize = 16f
            setTextColor(Color.parseColor("#FF9500"))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(40, 24, 40, 24)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EB0D0D0D"))
                setStroke(4, Color.parseColor("#FF6B00"))
                cornerRadius = 40f
            }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 260 }
        dragonBanner = tv
        wm.addView(tv, lp)
        handler.postDelayed({
            runCatching { wm.removeView(tv) }
            if (dragonBanner === tv) dragonBanner = null
        }, 2200L)
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        runCatching { wm.removeView(hudView) }
        runCatching { wm.removeView(panelView) }
        runCatching { wm.removeView(dragonBanner) }
        crosshairView?.let { runCatching { wm.removeView(it) } }
        super.onDestroy()
    }
}
