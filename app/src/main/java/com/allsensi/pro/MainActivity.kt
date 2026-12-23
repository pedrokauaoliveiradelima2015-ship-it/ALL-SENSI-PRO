package com.allsensi.pro

import android.Manifest
import android.app.ActivityManager
import android.app.AppOpsManager
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import rikka.shizuku.Shizuku
import kotlin.math.roundToInt
import kotlin.random.Random

class MainActivity : AppCompatActivity() {

    // ========================================================
    // ======= MEXA NAS SUAS KEYS AQUI EMBAIXO (FÁCIL) ========
    // ========================================================
    private val keysInfinitas = setOf(
        "ALLSENSI-PRO-MASTER-99"
    )
    private val keys10Segundos = setOf(
        "SENSI-10S-K1A9", "SENSI-10S-M2B8", "SENSI-10S-P3C7", "SENSI-10S-R4D6", "SENSI-10S-T5E5",
        "SENSI-10S-V6F4", "SENSI-10S-W7G3", "SENSI-10S-X8H2", "SENSI-10S-Y9J1", "SENSI-10S-Z0K4"
    )
    // ========================================================

    private val prefs by lazy { getSharedPreferences("allsensi_pro_prefs", MODE_PRIVATE) }
    private var shellService: IShizukuEngine? = null
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val timerHandler = Handler(Looper.getMainLooper())

    private var unlocked = false
    private var expiryAt = -1L

    private lateinit var rootFrame: FrameLayout
    private lateinit var gateOverlay: LinearLayout
    private lateinit var gateInput: EditText
    private lateinit var gateMsg: TextView
    private lateinit var badgeStatus: TextView
    private lateinit var tabContainer: FrameLayout
    private lateinit var touchLabView: TouchLabView

    private var sysInfoText: TextView? = null
    private var permStatusText: TextView? = null
    private var shizukuLogText: TextView? = null
    private var sensiResultText: TextView? = null
    private var famousResultText: TextView? = null

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, ShizukuShellService::class.java.name))
            .daemon(false).processNameSuffix("shizuku_shell").debuggable(BuildConfig.DEBUG).version(BuildConfig.VERSION_CODE)
    }

    private val serviceConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            shellService = IShizukuEngine.Stub.asInterface(service)
            runOnUiThread {
                shizukuLogText?.text = "✅ Shizuku conectado e pronto para modificar o sistema!"
                refreshAllStatus()
            }
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
            runOnUiThread { refreshAllStatus() }
        }
    }

    private val binderListener = Shizuku.OnBinderReceivedListener {
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            Shizuku.bindUserService(userServiceArgs, serviceConn)
        }
    }

    private val permListener = Shizuku.OnRequestPermissionResultListener { code, res ->
        if (code == 1001 && res == PackageManager.PERMISSION_GRANTED) {
            Shizuku.bindUserService(userServiceArgs, serviceConn)
        }
    }

    private val keyTick = object : Runnable {
        override fun run() {
            if (unlocked && expiryAt > 0L) {
                val rem = expiryAt - System.currentTimeMillis()
                if (rem <= 0L) {
                    lockApp("⏰ Tempo esgotado! Sua KEY de 10 segundos expirou.")
                    return
                }
                badgeStatus.text = "⏱️ ${(rem / 1000L) + 1}s"
            }
            timerHandler.postDelayed(this, 250L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 99)
        }

        Shizuku.addBinderReceivedListenerSticky(binderListener)
        Shizuku.addRequestPermissionResultListener(permListener)

        buildUi()
        restoreKeyState()
    }

    override fun onResume() {
        super.onResume()
        refreshAllStatus()
        if (unlocked && expiryAt > 0L && System.currentTimeMillis() >= expiryAt) {
            lockApp("⏰ Sua KEY de 10 segundos expirou.")
        }
    }

    private fun restoreKeyState() {
        val savedExp = prefs.getLong("expiry_at", -1L)
        if (savedExp == 0L || (savedExp > 0L && System.currentTimeMillis() < savedExp)) {
            unlocked = true; expiryAt = savedExp
            gateOverlay.visibility = View.GONE
            updateBadge()
            timerHandler.post(keyTick)
        } else {
            lockApp("")
        }
    }

    private fun tryUnlock() {
        val k = gateInput.text.toString().trim().uppercase()
        val exp = when {
            keysInfinitas.contains(k) -> 0L
            keys10Segundos.contains(k) -> System.currentTimeMillis() + 10_000L
            else -> -1L
        }
        if (exp == -1L) {
            gateMsg.text = "❌ KEY inválida."
            return
        }
        unlocked = true; expiryAt = exp
        prefs.edit().putLong("expiry_at", exp).apply()
        gateMsg.text = ""
        gateInput.setText("")
        gateOverlay.visibility = View.GONE
        updateBadge()
        timerHandler.removeCallbacks(keyTick)
        timerHandler.post(keyTick)
    }

    private fun lockApp(msg: String) {
        unlocked = false; expiryAt = -1L
        timerHandler.removeCallbacks(keyTick)
        prefs.edit().remove("expiry_at").apply()
        gateMsg.text = msg
        gateOverlay.visibility = View.VISIBLE
        updateBadge()
    }

    private fun updateBadge() {
        badgeStatus.text = when {
            !unlocked -> "🔒 Bloqueado"
            expiryAt == 0L -> "♾️ Infinita"
            else -> "⏱️ Ativa"
        }
    }

    private fun hasWriteSettings() = Settings.System.canWrite(this)
    private fun hasOverlayPerm() = Settings.canDrawOverlays(this)
    private fun hasUsageAccess(): Boolean {
        val appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager
        val uid = android.os.Process.myUid()
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, uid, packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, uid, packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }
    private fun isShizukuReady() = Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED && shellService != null

    private fun refreshAllStatus() {
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val freeMb = mi.availMem / (1024 * 1024)
        val totalMb = mi.totalMem / (1024 * 1024)
        val dm = resources.displayMetrics
        val hz = if (Build.VERSION.SDK_INT >= 30) display?.mode?.refreshRate ?: 60f else @Suppress("DEPRECATION") windowManager.defaultDisplay.refreshRate
        val temp = (registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f

        sysInfoText?.text = "RAM Livre: ${freeMb}MB / ${totalMb}MB\nResolução: ${dm.widthPixels}x${dm.heightPixels} • DPI: ${dm.densityDpi}\nTela: ${hz.roundToInt()}Hz • Bateria: %.1f°C".format(temp)
        permStatusText?.text =
            "Modificar Sistema: ${if (hasWriteSettings()) "✅ OK" else "❌ Pendente"}\n" +
            "Sobrepor Apps (Dragão/HUD): ${if (hasOverlayPerm()) "✅ OK" else "❌ Pendente"}\n" +
            "Acesso de Uso (Detectar FF): ${if (hasUsageAccess()) "✅ OK" else "❌ Pendente"}\n" +
            "Shizuku (Depuração): ${if (isShizukuReady()) "✅ Conectado" else "❌ Desconectado"}"
    }

    private fun runShizuku(cmd: String, feedback: String) {
        scope.launch(Dispatchers.IO) {
            val svc = shellService
            if (svc == null) {
                runOnUiThread { shizukuLogText?.text = "❌ Conecte o Shizuku primeiro (Depuração sem Fio)." }
                return@launch
            }
            val out = svc.runCmd(cmd)
            runOnUiThread {
                shizukuLogText?.text = "⚡ $feedback\n${if (out.isBlank()) "Comando executado." else out}"
                refreshAllStatus()
            }
        }
    }

    private fun applyOneClickExtreme(downscale: Float, dpi: Int, globalLowRes: Boolean, pkg: String) {
        if (hasWriteSettings()) {
            runCatching {
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 230)
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 1800_000)
            }
        }

        val s = downscale.coerceIn(0.30f, 1.0f)
        val cmds = buildString {
            append("cmd game mode performance $pkg; ")
            append("cmd game set --downscale $s --fps 120 $pkg; ")
            append("device_config put game_overlay $pkg downscale=$s,fps=120; ")
            if (globalLowRes) append("wm size 540x1200; ")
            if (dpi in 250..900) append("wm density $dpi; ")
            append("settings put global window_animation_scale 0.5; ")
            append("settings put global transition_animation_scale 0.5; ")
            append("settings put global animator_duration_scale 0.5; ")
            append("am kill-all; pm trim-caches 512M")
        }
        runShizuku(cmds, "Modo Extremo aplicado (Escala ${(s * 100).toInt()}%, DPI $dpi)")

        if (hasOverlayPerm()) {
            val i = Intent(this, DragonOverlayService::class.java).apply { action = DragonOverlayService.ACTION_TEST_DRAGON }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        }
    }

    private fun launchFreeFire(pkg: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            Toast.makeText(this, "Free Fire ($pkg) não encontrado neste aparelho.", Toast.LENGTH_LONG).show()
            return
        }
        if (hasOverlayPerm()) {
            val i = Intent(this, DragonOverlayService::class.java).apply { action = DragonOverlayService.ACTION_TEST_DRAGON }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        }
        startActivity(intent)
    }

    private fun cardBg(borderHex: String = "#382210", bgHex: String = "#121212") = GradientDrawable().apply {
        setColor(Color.parseColor(bgHex)); setStroke(2, Color.parseColor(borderHex)); cornerRadius = 28f
    }

    private fun btn(text: String, primary: Boolean = true, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        setTextColor(if (primary) Color.parseColor("#140700") else Color.parseColor("#FFD9B3"))
        typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply {
            setColor(Color.parseColor(if (primary) "#FF6B00" else "#24160C"))
            if (!primary) setStroke(2, Color.parseColor("#6B3810"))
            cornerRadius = 24f
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 10, 0, 6) }
        setOnClickListener { onClick() }
    }

    private fun panel(title: String, builder: LinearLayout.() -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(34, 30, 34, 30)
        background = cardBg()
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 0, 0, 22) }
        addView(TextView(context).apply {
            text = title; textSize = 17f; setTextColor(Color.parseColor("#FF9500")); typeface = Typeface.DEFAULT_BOLD
        })
        builder()
    }

    private fun labelTxt(t: String) = TextView(this).apply {
        text = t; textSize = 13f; setTextColor(Color.parseColor("#D8C7B8"))
        setPadding(0, 12, 0, 4)
    }

    private fun buildUi() {
        rootFrame = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#070707")) }
        val mainCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(32, 34, 32, 24); setBackgroundColor(Color.parseColor("#101010"))
        }
        val titleTxt = TextView(this).apply {
            text = "ALL SENSI PRO"; textSize = 20f; setTextColor(Color.parseColor("#FF6B00"))
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        badgeStatus = TextView(this).apply {
            text = "🔒 Bloqueado"; setTextColor(Color.parseColor("#FFBE73")); textSize = 12f
            setPadding(24, 10, 24, 10); background = cardBg("#6B360B", "#1E1208")
        }
        header.addView(titleTxt); header.addView(badgeStatus)
        mainCol.addView(header)

        val navScroll = HorizontalScrollView(this).apply { setBackgroundColor(Color.parseColor("#0D0D0D")) }
        val navRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(18, 14, 18, 14) }
        val tabs = listOf("⚡ Sistema & Turbo", "🐉 Dragão & FF", "🔬 Touch Lab", "🎯 Sensi & Famosos")
        tabContainer = FrameLayout(this).apply { layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) }

        val views = listOf(buildTurboTab(), buildDragonTab(), buildTouchLabTab(), buildSensiTab())
        views.forEachIndexed { idx, v -> v.visibility = if (idx == 0) View.VISIBLE else View.GONE; tabContainer.addView(v) }

        tabs.forEachIndexed { idx, name ->
            val b = Button(this).apply {
                text = name; isAllCaps = false; textSize = 13f
                setTextColor(if (idx == 0) Color.BLACK else Color.parseColor("#CCB9A8"))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(if (idx == 0) "#FF6B00" else "#181818"))
                    cornerRadius = 22f
                }
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(6, 0, 6, 0) }
                setOnClickListener {
                    views.forEachIndexed { i, v -> v.visibility = if (i == idx) View.VISIBLE else View.GONE }
                    for (c in 0 until navRow.childCount) {
                        val cb = navRow.getChildAt(c) as Button
                        cb.setTextColor(if (c == idx) Color.BLACK else Color.parseColor("#CCB9A8"))
                        (cb.background as GradientDrawable).setColor(Color.parseColor(if (c == idx) "#FF6B00" else "#181818"))
                    }
                }
            }
            navRow.addView(b)
        }
        navScroll.addView(navRow)
        mainCol.addView(navScroll)
        mainCol.addView(tabContainer)
        rootFrame.addView(mainCol)

        gateOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#F5070707")); setPadding(44, 44, 44, 44)
        }
        val gateCard = panel("🔐 ALL SENSI PRO • ACESSO") {
            addView(labelTxt("Insira sua KEY (10s ou Infinita):"))
            gateInput = EditText(context).apply {
                hint = "Ex.: SENSI-10S-K1A9"
                setHintTextColor(Color.GRAY); setTextColor(Color.WHITE)
                setPadding(24, 24, 24, 24); background = cardBg("#593010", "#080808")
            }
            addView(gateInput)
            addView(btn("DESBLOQUEAR APP", true) { tryUnlock() })
            gateMsg = TextView(context).apply { setTextColor(Color.parseColor("#FDA4AF")); setPadding(0, 14, 0, 0) }
            addView(gateMsg)
        }
        gateOverlay.addView(gateCard)
        rootFrame.addView(gateOverlay)
        setContentView(rootFrame)
    }

    private fun buildTurboTab(): View {
        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 40) }

        col.addView(panel("📊 Hardware Real do Celular") {
            sysInfoText = labelTxt("Lendo...")
            addView(sysInfoText)
            addView(btn("🔄 Atualizar Leitura Real", false) { refreshAllStatus() })
        })

        col.addView(panel("🔓 Permissões Reais do Sistema") {
            permStatusText = labelTxt("Verificando...")
            addView(permStatusText)
            addView(btn("1. Permitir Modificar Sistema", false) {
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
            })
            addView(btn("2. Permitir Sobrepor Apps (Dragão)", false) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            })
            addView(btn("3. Permitir Acesso de Uso (Detectar FF)", false) {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            })
            addView(btn("4. Conectar Shizuku (Depuração)", true) {
                if (!Shizuku.pingBinder()) {
                    Toast.makeText(context, "Abra o app Shizuku e inicie a Depuração sem Fio!", Toast.LENGTH_LONG).show()
                } else if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                    Shizuku.requestPermission(1001)
                } else {
                    Shizuku.bindUserService(userServiceArgs, serviceConn)
                }
            })
            addView(btn("⚙️ Abrir Opções do Desenvolvedor", false) {
                runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                    .onFailure {
                        Toast.makeText(context, "Toque 7x em Número da versão para ativar!", Toast.LENGTH_LONG).show()
                        startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
                    }
            })
        })

        col.addView(panel("🧱 Gráfico Minecraft & Mod 1-Clique") {
            val pkgSpin = Spinner(context).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                    listOf("com.dts.freefireth", "com.dts.freefiremax"))
            }
            addView(labelTxt("Pacote do jogo:"))
            addView(pkgSpin)

            val scaleLbl = labelTxt("Escala 3D Minecraft: 0.40x (40%)")
            addView(scaleLbl)
            var scaleVal = 0.40f
            addView(SeekBar(context).apply {
                max = 70; progress = 10
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) {
                        scaleVal = (30 + p) / 100f
                        scaleLbl.text = "Escala 3D Minecraft: %.2fx (%d%%)".format(scaleVal, 30 + p)
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            })

            addView(labelTxt("DPI para aplicar (250 a 900)
