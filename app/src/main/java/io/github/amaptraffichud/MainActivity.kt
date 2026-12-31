package io.github.amaptraffichud

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = HudPrefs(this)

        requestNotificationPermissionIfNeeded()
        bindControls()
        renderDebugLog(HudStateBus.getDebugEntries())
        refreshStatusUi()
    }

    override fun onStart() {
        super.onStart()
        HudStateBus.addListener(this)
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

        // Scale SeekBar: 80%..150% (progress 0..70)
        binding.seekScale.progress = prefs.scalePercent - 80
        binding.tvScaleLabel.text = "缩放比例：${prefs.scalePercent}%"
        binding.seekScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = 80 + progress
                prefs.scalePercent = pct
                binding.tvScaleLabel.text = "缩放比例：${pct}%"
                HudOverlayService.refreshConfig(this@MainActivity)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // Opacity SeekBar: 40%..100% (progress 0..60)
        binding.seekOpacity.progress = prefs.opacityPercent - 40
        binding.tvOpacityLabel.text = "背景不透明度：${prefs.opacityPercent}%"
        binding.seekOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = 40 + progress
                prefs.opacityPercent = pct
                binding.tvOpacityLabel.text = "背景不透明度：${pct}%"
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
        val svcText = if (running) "运行中" else "未运行"
        binding.tvStatusSummary.text = "悬浮窗权限：$permText · 服务状态：$svcText · 包名：${BuildConfig.APPLICATION_ID}"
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
