package com.allsensi.pro

import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import rikka.shizuku.Shizuku
import kotlin.random.Random

internal fun MainActivity.buildTurboTab(): View {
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
            ShizukuBridge.connectOrRequest(context)
        })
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

        addView(labelTxt("DPI para aplicar (250 a 900):"))
        val dpiInput = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setText("540")
            setTextColor(Color.WHITE); background = cardBg("#402712", "#080808"); setPadding(20, 18, 20, 18)
        }
        addView(dpiInput)

        val samsungCheck = CheckBox(context).apply {
            text = "Forçar Resolução Global 540p (para Samsung/ROMs que ignoram cmd game)"
            setTextColor(Color.parseColor("#FFBE73"))
        }
        addView(samsungCheck)

        shizukuLogText = labelTxt("Aguardando comando...")
        addView(shizukuLogText)

        addView(btn("⚡ APLICAR TUDO EM 1 CLIQUE", true) {
            val dpi = dpiInput.text.toString().toIntOrNull() ?: 540
            applyOneClickExtreme(scaleVal, dpi, samsungCheck.isChecked, pkgSpin.selectedItem.toString())
        })
        addView(btn("♻️ RESTAURAR SISTEMA ORIGINAL", false) {
            runShizuku("cmd game set --downscale disable com.dts.freefireth; cmd game set --downscale disable com.dts.freefiremax; wm size reset; wm density reset; settings put global window_animation_scale 1.0; settings put global transition_animation_scale 1.0; settings put global animator_duration_scale 1.0", "Sistema restaurado!")
        })
    })

    scroll.addView(col)
    return scroll
}

internal fun MainActivity.buildDragonTab(): View {
    val scroll = ScrollView(this)
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 40) }
    col.addView(panel("🐉 Painel do Dragão & Detector FF") {
        addView(labelTxt("Com 'Sobrepor Apps' e 'Acesso de Uso' ligados, o Dragão aparece ao entrar no Free Fire."))
        addView(btn("🐉 LIGAR HUD + TESTAR DRAGÃO AGORA", true) {
            if (!hasOverlayPerm()) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                val i = Intent(context, DragonOverlayService::class.java).apply { action = DragonOverlayService.ACTION_TEST_DRAGON }
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            }
        })
        addView(btn("🎮 ABRIR FREE FIRE (MODO DRAGÃO)", true) { launchFreeFire("com.dts.freefireth") })
        addView(btn("🎮 ABRIR FREE FIRE MAX (MODO DRAGÃO)", false) { launchFreeFire("com.dts.freefiremax") })
        addView(btn("⏹️ DESLIGAR OVERLAY", false) {
            stopService(Intent(context, DragonOverlayService::class.java))
        })
    })
    scroll.addView(col)
    return scroll
}

internal fun MainActivity.buildTouchLabTab(): View {
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
    col.addView(labelTxt("🔬 Teste Real de Digitizer (Hz do Toque, Multi-Touch e Velocidade de Puxada)"))
    touchLabView = TouchLabView(this).apply {
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        background = cardBg("#593010", "#080808")
    }
    col.addView(touchLabView)
    col.addView(btn("🔄 Zerar Medições", false) { touchLabView.resetMetrics() })
    return col
}

internal fun MainActivity.buildSensiTab(): View {
    val scroll = ScrollView(this)
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 40) }

    col.addView(panel("🎯 Gerador de Sensi + DPI") {
        val styleSpin = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
                listOf("Equilibrado", "Rush / Subir Capa", "Sensi Alta", "Precisão"))
        }
        addView(styleSpin)
        sensiResultText = labelTxt("Toque em Gerar para criar uma combinação.")
        sensiResultText?.textSize = 15f
        addView(sensiResultText)

        fun genSensi() {
            val base = when (styleSpin.selectedItemPosition) {
                1 -> intArrayOf(188, 182, 174, 166, 78, 150, 560)
                2 -> intArrayOf(196, 194, 190, 184, 82, 170, 640)
                3 -> intArrayOf(154, 148, 140, 132, 60, 115, 440)
                else -> intArrayOf(172, 164, 156, 148, 72, 130, 480)
            }
            val v = base.mapIndexed { i, x ->
                if (i == 6) x + Random.nextInt(-30, 45) else (x + Random.nextInt(-8, 9)).coerceIn(20, 200)
            }
            sensiResultText?.text = "Geral: ${v[0]} | Red Dot: ${v[1]}\nMira 2x: ${v[2]} | Mira 4x: ${v[3]}\nAWM: ${v[4]} | Olhadinha: ${v[5]}\nDPI Sugerida: ${v[6]} • Botão: ${Random.nextInt(42, 51)}%"
        }
        addView(btn("🎯 GERAR SENSI / GERAR OUTRA", true) { genSensi() })
        addView(btn("📋 COPIAR SENSI", false) {
            val cm = getSystemService(AppCompatActivity.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("sensi", sensiResultText?.text ?: ""))
            Toast.makeText(context, "Copiado!", Toast.LENGTH_SHORT).show()
        })
    })

    col.addView(panel("🏆 Sensi dos Famosos (Mobile & Emulador)") {
        val famosos = mapOf(
            "Nobru" to "📱 Mobile: 182 / 200 / 200 / 200 / 68 (DPI 440)\n🖥️ Emulador: 165 / 175 / 180 / 185 (Mouse 800 DPI X:1.2 Y:0.45)",
            "Freitas" to "📱 Mobile: 176 / 184 / 186 / 180 / 66 (DPI 560)\n🖥️ Emulador: 160 / 170 / 174 / 168 (Mouse 1000 DPI X:1.1 Y:0.38)",
            "Two9" to "📱 Mobile: 194 / 192 / 196 / 198 / 72 (DPI 640)\n🖥️ Emulador: 185 / 180 / 190 / 195 (Mouse 1100 DPI X:1.0 Y:0.30)",
            "Marechal" to "📱 Mobile: 128 / 112 / 98 / 106 / 50 (DPI 480)\n🖥️ Emulador: 125 / 110 / 98 / 105 (Mouse 800 DPI X:1.0 Y:0.35)",
            "Bak" to "📱 Mobile: 188 / 184 / 182 / 178 / 64 (DPI 600)\n🖥️ Emulador: 175 / 170 / 178 / 172 (Mouse 1000 DPI X:1.15 Y:0.36)",
            "Thurzin" to "📱 Mobile: 190 / 186 / 184 / 180 / 62 (DPI 550)\n🖥️ Emulador: 196 / 182 / 180 / 176 (Mouse 800 DPI X:0.95 Y:0.34)"
        )
        val search = EditText(context).apply {
            hint = "Pesquisar famoso (Ex: Nobru, Two9)..."
            setHintTextColor(Color.GRAY); setTextColor(Color.WHITE)
            background = cardBg("#402712", "#080808"); setPadding(20, 18, 20, 18)
        }
        addView(search)
        famousResultText = labelTxt(famosos.entries.joinToString("\n\n") { "⭐ ${it.key}\n${it.value}" })
        addView(famousResultText)
        addView(btn("🔍 PESQUISAR FAMOSO", false) {
            val q = search.text.toString().trim().lowercase()
            val res = famosos.filter { it.key.lowercase().contains(q) }
            famousResultText?.text = if (res.isEmpty()) "Nenhum encontrado." else res.entries.joinToString("\n\n") { "⭐ ${it.key}\n${it.value}" }
        })
    })

    scroll.addView(col)
    return scroll
}
