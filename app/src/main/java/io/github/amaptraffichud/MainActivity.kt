package io.github.amaptraffichud

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import io.github.amaptraffichud.data.HudPrefs
import io.github.amaptraffichud.data.HudStateBus
import io.github.amaptraffichud.databinding.ActivityMainBinding
import io.github.amaptraffichud.hud.HudOverlayService
import io.github.amaptraffichud.model.RawBroadcastEntry
import io.github.amaptraffichud.protocol.DemoBroadcastSimulator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), HudStateBus.Listener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: HudPrefs
    private lateinit var displayManager: DisplayManager
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private var suppressSeekCallback = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = HudPrefs(this)
        displayManager = getSystemService(DISPLAY_SERVICE) as DisplayManager

        requestNotificationPermissionIfNeeded()
        populateDisplayChoices()
        bindControls()
        syncPositionSlidersForSelectedDisplay()
        renderDebugLog(HudStateBus.getDebugEntries())
        refreshStatusUi()
    }

    override fun onStart() {
        super.onStart()
        HudStateBus.addListener(this)
        syncPositionSlidersForSelectedDisplay()
        refreshStatusUi()
        renderDebugLog(HudStateBus.getDebugEntries())
    }

    override fun onStop() {
        HudStateBus.removeListener(this)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refreshStatusUi()
    }

    override fun onServiceStateChanged(running: Boolean) {
        runOnUiThread { refreshStatusUi() }
    }

    override fun onDebugLogChanged(entries: List<RawBroadcastEntry>) {
        runOnUiThread { renderDebugLog(entries) }
    }

    private fun populateDisplayChoices() {
        val group = binding.radioDisplayGroup
        group.setOnCheckedChangeListener(null)
        group.removeAllViews()

        val displays = displayManager.displays.sortedBy { it.displayId }
        val savedId = prefs.targetDisplayId
        val matchedId = if (displays.any { it.displayId == savedId }) savedId else Display.DEFAULT_DISPLAY
        prefs.targetDisplayId = matchedId

        for (display in displays) {
            val rb = RadioButton(this).apply {
                id = 10000 + display.displayId
                tag = display.displayId
                text = HudOverlayService.describeDisplay(display)
                setTextColor(Color.parseColor("#E2E8F0"))
                textSize = 16f
                setPadding(12, 14, 12, 14)
                isChecked = (display.displayId == matchedId)
            }
            group.addView(rb)
        }

        group.setOnCheckedChangeListener { _, checkedId ->
            val selectedRb = group.findViewById<RadioButton>(checkedId) ?: return@setOnCheckedChangeListener
            val newDisplayId = (selectedRb.tag as? Int) ?: Display.DEFAULT_DISPLAY
            if (prefs.targetDisplayId != newDisplayId) {
                prefs.targetDisplayId = newDisplayId
                syncPositionSlidersForSelectedDisplay()
                HudOverlayService.refreshConfig(this)
                refreshStatusUi()
            }
        }
    }

    private fun getSelectedDisplayMetrics(): Pair<Int, Int> {
        val display = displayManager.getDisplay(prefs.targetDisplayId)
            ?: displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        if (display != null) {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            display.getRealMetrics(m)
            if (m.widthPixels > 0 && m.heightPixels > 0) {
                return m.widthPixels to m.heightPixels
            }
        }
        return 1920 to 1080
    }

    private fun syncPositionSlidersForSelectedDisplay() {
        val dispId = prefs.targetDisplayId
        val (w, h) = getSelectedDisplayMetrics()
        val maxX = (w - 100).coerceAtLeast(300)
        val maxY = (h - 80).coerceAtLeast(200)
        val curX = prefs.getOverlayX(dispId).coerceIn(0, maxX)
        val curY = prefs.getOverlayY(dispId).coerceIn(0, maxY)

        suppressSeekCallback = true
        binding.seekPosX.max = maxX
        binding.seekPosX.progress = curX
        binding.tvPosXLabel.text = "横向位置 X：$curX px（屏幕宽 $w）"

        binding.seekPosY.max = maxY
        binding.seekPosY.progress = curY
        binding.tvPosYLabel.text = "纵向位置 Y：$curY px（屏幕高 $h）"
        suppressSeekCallback = false
    }

    private fun applyPresetPosition(x: Int, y: Int) {
        val dispId = prefs.targetDisplayId
        prefs.setOverlayX(dispId, x.coerceAtLeast(0))
        prefs.setOverlayY(dispId, y.coerceAtLeast(0))
        syncPositionSlidersForSelectedDisplay()
        HudOverlayService.updatePosition(this)
    }

    private fun bindControls() {
        binding.btnToggleHud.setOnClickListener {
            if (HudStateBus.isServiceRunning) {
                HudOverlayService.stop(this)
            } else {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "请先授予悬浮窗权限（或通过 ADB 授权）", Toast.LENGTH_LONG).show()
                    openOverlaySettings()
                    return@setOnClickListener
                }
                HudOverlayService.start(this)
            }
        }

        binding.btnToggleDemo.setOnClickListener {
            if (!HudStateBus.isServiceRunning) {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
                    openOverlaySettings()
                    return@setOnClickListener
                }
                HudOverlayService.start(this)
            }
            DemoBroadcastSimulator.toggle(this)
            refreshStatusUi()
        }

        binding.btnGrantOverlay.setOnClickListener {
            openOverlaySettings()
        }

        // Preset position buttons (super handy for non-touch instrument cluster)
        binding.btnPosTopLeft.setOnClickListener {
            applyPresetPosition(36, 20)
        }
        binding.btnPosTopCenter.setOnClickListener {
            val (w, _) = getSelectedDisplayMetrics()
            applyPresetPosition((w * 0.34f).toInt(), 16)
        }
        binding.btnPosTopRight.setOnClickListener {
            val (w, _) = getSelectedDisplayMetrics()
            applyPresetPosition((w * 0.65f).toInt(), 20)
        }
        binding.btnPosBottomCenter.setOnClickListener {
            val (w, h) = getSelectedDisplayMetrics()
            applyPresetPosition((w * 0.34f).toInt(), (h * 0.72f).toInt())
        }

        binding.seekPosX.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (suppressSeekCallback) return
                val dispId = prefs.targetDisplayId
                prefs.setOverlayX(dispId, progress)
                val (w, _) = getSelectedDisplayMetrics()
                binding.tvPosXLabel.text = "横向位置 X：$progress px（屏幕宽 $w）"
                HudOverlayService.updatePosition(this@MainActivity)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.seekPosY.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (suppressSeekCallback) return
                val dispId = prefs.targetDisplayId
                prefs.setOverlayY(dispId, progress)
                val (_, h) = getSelectedDisplayMetrics()
                binding.tvPosYLabel.text = "纵向位置 Y：$progress px（屏幕高 $h）"
                HudOverlayService.updatePosition(this@MainActivity)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // Custom DPI SeekBar: 120..360 dpi (progress 0..240)
        binding.seekDpi.progress = prefs.hudDpi - 120
        binding.tvDpiLabel.text = "悬浮窗独立 DPI：${prefs.hudDpi} dpi（推荐 220–280 适配低 DPI 车机）"
        binding.seekDpi.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val dpi = 120 + progress
                prefs.hudDpi = dpi
                binding.tvDpiLabel.text = "悬浮窗独立 DPI：$dpi dpi（推荐 220–280 适配低 DPI 车机）"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                HudOverlayService.refreshConfig(this@MainActivity)
            }
        })

        // Scale SeekBar: 70%..180% (progress 0..110)
        binding.seekScale.progress = prefs.scalePercent - 70
        binding.tvScaleLabel.text = "整体缩放比例：${prefs.scalePercent}%（原生重算布局，放大不裁切）"
        binding.seekScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = 70 + progress
                prefs.scalePercent = pct
                binding.tvScaleLabel.text = "整体缩放比例：$pct%（原生重算布局，放大不裁切）"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                HudOverlayService.refreshConfig(this@MainActivity)
            }
        })

        // Opacity SeekBar: 40%..100% (progress 0..60)
        binding.seekOpacity.progress = prefs.opacityPercent - 40
        binding.tvOpacityLabel.text = "背景不透明度：${prefs.opacityPercent}%"
        binding.seekOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = 40 + progress
                prefs.opacityPercent = pct
                binding.tvOpacityLabel.text = "背景不透明度：$pct%"
                HudOverlayService.refreshConfig(this@MainActivity)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.switchLockPosition.isChecked = prefs.lockPosition
        binding.switchLockPosition.setOnCheckedChangeListener { _, isChecked ->
            prefs.lockPosition = isChecked
            HudOverlayService.refreshConfig(this)
        }

        binding.switchAutoHide.isChecked = prefs.autoHideWhenIdle
        binding.switchAutoHide.setOnCheckedChangeListener { _, isChecked ->
            prefs.autoHideWhenIdle = isChecked
            HudOverlayService.refreshConfig(this)
        }

        binding.switchAutoStart.isChecked = prefs.autoStartOnBoot
        binding.switchAutoStart.setOnCheckedChangeListener { _, isChecked ->
            prefs.autoStartOnBoot = isChecked
        }

        binding.switchCameraBeep.isChecked = prefs.cameraBeepEnabled
        binding.switchCameraBeep.setOnCheckedChangeListener { _, isChecked ->
            prefs.cameraBeepEnabled = isChecked
        }

        binding.btnCopyLog.setOnClickListener {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("AmapTrafficHUD Debug Log", binding.tvDebugLog.text))
            Toast.makeText(this, "已复制广播调试日志", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshStatusUi() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val running = HudStateBus.isServiceRunning
        val demoRunning = DemoBroadcastSimulator.isRunning

        val permText = if (hasOverlay) "已授权" else "未授权"
        val svcText = if (running) "运行中（屏幕 ${prefs.targetDisplayId}）" else "未运行"
        binding.tvStatusSummary.text = "悬浮窗权限：$permText · 状态：$svcText · DPI：${prefs.hudDpi}"
        binding.btnToggleHud.text = if (running) "关闭悬浮窗" else "开启悬浮窗"
        binding.btnToggleDemo.text = if (demoRunning) "停止模拟" else "模拟演示"
        binding.btnGrantOverlay.visibility = if (hasOverlay) android.view.View.GONE else android.view.View.VISIBLE
    }

    private fun renderDebugLog(entries: List<RawBroadcastEntry>) {
        if (entries.isEmpty()) {
            binding.tvDebugLog.text =
                "尚未收到高德标准广播。打开公版高德地图车机版或点击上方“模拟演示”即可查看实时字段。"
            return
        }
        val text = entries.asReversed().take(10).joinToString("\n") { e ->
            "[${timeFormat.format(Date(e.timestampMs))}] KEY_TYPE=${e.keyType} | ${e.summary}"
        }
        binding.tvDebugLog.text = text
    }

    private fun openOverlaySettings() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }.onFailure {
            Toast.makeText(
                this,
                "车机无系统悬浮窗设置页，请用 ADB 授权：adb shell appops set $packageName SYSTEM_ALERT_WINDOW allow",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
            }
        }
    }
}
