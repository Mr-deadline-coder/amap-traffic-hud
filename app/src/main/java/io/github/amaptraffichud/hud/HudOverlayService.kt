package io.github.amaptraffichud.hud

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.DisplayMetrics
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.amaptraffichud.MainActivity
import io.github.amaptraffichud.R
import io.github.amaptraffichud.data.HudPrefs
import io.github.amaptraffichud.data.HudStateBus
import io.github.amaptraffichud.databinding.LayoutHudCapsuleBinding
import io.github.amaptraffichud.model.HudSnapshot
import io.github.amaptraffichud.model.LightColor
import io.github.amaptraffichud.model.TrafficLightState
import io.github.amaptraffichud.protocol.AmapBroadcastParser
import io.github.amaptraffichud.protocol.DemoBroadcastSimulator
import kotlin.math.roundToInt

class HudOverlayService : Service() {

    companion object {
        const val ACTION_START = "io.github.amaptraffichud.action.START"
        const val ACTION_STOP = "io.github.amaptraffichud.action.STOP"
        const val ACTION_REFRESH_CONFIG = "io.github.amaptraffichud.action.REFRESH_CONFIG"
        const val ACTION_UPDATE_POSITION = "io.github.amaptraffichud.action.UPDATE_POSITION"

        private const val CHANNEL_ID = "amap_traffic_hud_channel"
        private const val NOTIFICATION_ID = 1001
        private const val IDLE_TIMEOUT_MS = 12_000L

        fun start(context: Context) {
            val intent = Intent(context, HudOverlayService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, HudOverlayService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }

        /** Re-creates overlay if display or effective DPI changed; updates alpha/layout cleanly. */
        fun refreshConfig(context: Context) {
            if (!HudStateBus.isServiceRunning) return
            val intent = Intent(context, HudOverlayService::class.java).setAction(ACTION_REFRESH_CONFIG)
            context.startService(intent)
        }

        /** Fast in-place coordinate update (used by X/Y sliders and preset buttons). */
        fun updatePosition(context: Context) {
            if (!HudStateBus.isServiceRunning) return
            val intent = Intent(context, HudOverlayService::class.java).setAction(ACTION_UPDATE_POSITION)
            context.startService(intent)
        }

        fun describeDisplay(display: Display): String {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            display.getRealMetrics(metrics)
            val w = metrics.widthPixels
            val h = metrics.heightPixels
            val dpi = metrics.densityDpi
            val role = when {
                display.displayId == Display.DEFAULT_DISPLAY -> "中控主屏"
                w > 0 && h > 0 && w.toFloat() / h.toFloat() >= 2.3f -> "仪表盘"
                display.displayId == 2 -> "仪表盘"
                display.displayId == 1 -> "副驾屏"
                else -> "扩展屏 ${display.displayId}"
            }
            return "屏幕 ${display.displayId} · $role (${w}×${h}, ${dpi}dpi)"
        }
    }

    private lateinit var prefs: HudPrefs
    private lateinit var displayManager: DisplayManager
    private var activeWindowManager: WindowManager? = null
    private var activeDisplayId: Int = -1
    private var activeEffectiveDpi: Int = -1
    private var binding: LayoutHudCapsuleBinding? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var receiverRegistered = false
    private var lastCameraBeepMs = 0L
    private var lastCameraTypeBeeped = -1

    private val mainHandler = Handler(Looper.getMainLooper())
    private val idleChecker = object : Runnable {
        override fun run() {
            renderSnapshot(HudStateBus.currentSnapshot)
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val amapReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != AmapBroadcastParser.ACTION_AMAP_SEND) return
            val now = System.currentTimeMillis()
            val entry = AmapBroadcastParser.formatRawSummary(intent, now)
            HudStateBus.appendDebugEntry(entry)

            val updated = AmapBroadcastParser.parse(intent, HudStateBus.currentSnapshot, now)
            HudStateBus.updateSnapshot(updated)
            mainHandler.post { renderSnapshot(updated) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = HudPrefs(this)
        displayManager = getSystemService(DISPLAY_SERVICE) as DisplayManager
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                DemoBroadcastSimulator.stop()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_POSITION -> {
                applyOverlayPosition()
                return START_STICKY
            }
            ACTION_REFRESH_CONFIG -> {
                reattachIfDisplayOrDpiChanged()
                applyVisualPreferences()
                applyOverlayPosition()
                renderSnapshot(HudStateBus.currentSnapshot)
                return START_STICKY
            }
        }

        val notification = buildNotification()
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)

        if (!Settings.canDrawOverlays(this)) {
            HudStateBus.setServiceRunning(false)
            stopSelf()
            return START_NOT_STICKY
        }

        registerAmapReceiverIfNeeded()
        reattachIfDisplayOrDpiChanged()
        applyVisualPreferences()
        renderSnapshot(HudStateBus.currentSnapshot)

        HudStateBus.setServiceRunning(true)
        mainHandler.removeCallbacks(idleChecker)
        mainHandler.postDelayed(idleChecker, 1000L)

        return START_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        unregisterAmapReceiverIfNeeded()
        detachOverlay()
        HudStateBus.setServiceRunning(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerAmapReceiverIfNeeded() {
        if (receiverRegistered) return
        val filter = IntentFilter(AmapBroadcastParser.ACTION_AMAP_SEND)
        ContextCompat.registerReceiver(this, amapReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        receiverRegistered = true
    }

    private fun unregisterAmapReceiverIfNeeded() {
        if (!receiverRegistered) return
        runCatching { unregisterReceiver(amapReceiver) }
        receiverRegistered = false
    }

    private fun resolveTargetDisplay(): Display {
        return displayManager.getDisplay(prefs.targetDisplayId)
            ?: displayManager.getDisplay(Display.DEFAULT_DISPLAY)
            ?: displayManager.displays.first()
    }

    private fun computeEffectiveDpi(): Int {
        // Combine user-chosen base DPI (120..360) and scalePercent (70..180)
        // into native Android densityDpi so WRAP_CONTENT never clips content.
        return (prefs.hudDpi * (prefs.scalePercent / 100f)).roundToInt().coerceIn(96, 520)
    }

    private fun reattachIfDisplayOrDpiChanged() {
        val targetDisplay = resolveTargetDisplay()
        val effectiveDpi = computeEffectiveDpi()
        if (binding != null &&
            activeDisplayId == targetDisplay.displayId &&
            activeEffectiveDpi == effectiveDpi
        ) {
            return
        }
        detachOverlay()
        attachOverlay(targetDisplay, effectiveDpi)
    }

    private fun attachOverlay(targetDisplay: Display, effectiveDpi: Int) {
        val displayContext = createDisplayContext(targetDisplay)
        val scaledConfig = Configuration(displayContext.resources.configuration).apply {
            densityDpi = effectiveDpi
            fontScale = 1.0f
        }
        val scaledContext = ContextThemeWrapper(
            displayContext.createConfigurationContext(scaledConfig),
            R.style.Theme_AmapTrafficHUD
        )
        val wm = displayContext.getSystemService(WINDOW_SERVICE) as WindowManager

        val inflated = LayoutHudCapsuleBinding.inflate(LayoutInflater.from(scaledContext))
        val dispId = targetDisplay.displayId
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getOverlayX(dispId)
            y = prefs.getOverlayY(dispId)
        }

        setupDragBehavior(inflated.root, wm, params, dispId)
        runCatching {
            wm.addView(inflated.root, params)
            activeWindowManager = wm
            activeDisplayId = dispId
            activeEffectiveDpi = effectiveDpi
            binding = inflated
            layoutParams = params
        }.onFailure {
            // Fallback to default display if a vendor display rejects overlay attachment
            if (dispId != Display.DEFAULT_DISPLAY) {
                val fallback = displayManager.getDisplay(Display.DEFAULT_DISPLAY) ?: return
                prefs.targetDisplayId = Display.DEFAULT_DISPLAY
                attachOverlay(fallback, effectiveDpi)
            }
        }
    }

    private fun detachOverlay() {
        val view = binding?.root
        val wm = activeWindowManager
        if (view != null && wm != null) {
            runCatching { wm.removeView(view) }
        }
        binding = null
        layoutParams = null
        activeWindowManager = null
        activeDisplayId = -1
        activeEffectiveDpi = -1
    }

    private fun setupDragBehavior(
        root: View,
        wm: WindowManager,
        params: WindowManager.LayoutParams,
        displayId: Int
    ) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f

        root.setOnTouchListener { _, event ->
            if (prefs.lockPosition) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = (initialX + (event.rawX - initialTouchX)).toInt().coerceAtLeast(0)
                    params.y = (initialY + (event.rawY - initialTouchY)).toInt().coerceAtLeast(0)
                    runCatching { wm.updateViewLayout(root, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    prefs.setOverlayX(displayId, params.x)
                    prefs.setOverlayY(displayId, params.y)
                    true
                }
                else -> false
            }
        }
    }

    private fun applyVisualPreferences() {
        val root = binding?.root ?: return
        root.alpha = prefs.opacityPercent / 100f
    }

    private fun applyOverlayPosition() {
        val root = binding?.root ?: return
        val params = layoutParams ?: return
        val wm = activeWindowManager ?: return
        if (activeDisplayId < 0) return
        params.x = prefs.getOverlayX(activeDisplayId).coerceAtLeast(0)
        params.y = prefs.getOverlayY(activeDisplayId).coerceAtLeast(0)
        runCatching { wm.updateViewLayout(root, params) }
    }

    private fun renderSnapshot(snapshot: HudSnapshot) {
        val b = binding ?: return
        val now = System.currentTimeMillis()
        val isFresh = snapshot.isActive && (now - snapshot.lastUpdatedMs) <= IDLE_TIMEOUT_MS

        if (prefs.autoHideWhenIdle && !isFresh) {
            b.root.visibility = View.GONE
            return
        }
        b.root.visibility = View.VISIBLE

        if (!isFresh) {
            b.lightPillContainer.setBackgroundResource(R.drawable.bg_light_neutral)
            b.tvLightArrow.text = "◉"
            b.tvLightArrow.setTextColor(Color.parseColor("#94A3B8"))
            b.tvLightCountdown.text = "--"
            b.tvLightCountdown.setTextColor(Color.parseColor("#E2E8F0"))
            b.tvLightSub.text = "待机中"
            b.secondaryLightPill.visibility = View.GONE
            b.tvRoadName.text = "高德红绿灯 HUD"
            b.tvRoadMeta.text = "等待高德地图广播..."
            b.tvLaneBar.visibility = View.GONE
            b.speedContainer.visibility = View.GONE
            b.cameraAlertContainer.visibility = View.GONE
            return
        }

        // Primary traffic light or maneuver fallback
        val primaryLight = snapshot.lights.firstOrNull()
        if (primaryLight != null) {
            bindPrimaryLight(b, primaryLight)
        } else {
            b.lightPillContainer.setBackgroundResource(R.drawable.bg_light_neutral)
            b.tvLightArrow.text = AmapBroadcastParser.maneuverArrow(snapshot.maneuverIcon)
            b.tvLightArrow.setTextColor(Color.parseColor("#38BDF8"))
            b.tvLightCountdown.text = AmapBroadcastParser.formatDistance(snapshot.segmentRemainMeters).ifEmpty { "巡航" }
            b.tvLightCountdown.setTextColor(Color.WHITE)
            b.tvLightSub.text = if (snapshot.remainingLightCount > 0) {
                "剩余${snapshot.remainingLightCount}灯"
            } else {
                "导航中"
            }
        }

        // Secondary light pill
        val secondaryLight = snapshot.lights.getOrNull(1)
        if (secondaryLight != null) {
            b.secondaryLightPill.visibility = View.VISIBLE
            b.secondaryLightPill.setBackgroundResource(bgForColor(secondaryLight.color))
            val colorInt = textColorFor(secondaryLight.color)
            b.tvSecondaryArrow.text = AmapBroadcastParser.directionArrow(secondaryLight.direction)
            b.tvSecondaryArrow.setTextColor(colorInt)
            b.tvSecondaryCountdown.text = "${secondaryLight.countdownSeconds}"
            b.tvSecondaryCountdown.setTextColor(colorInt)
        } else {
            b.secondaryLightPill.visibility = View.GONE
        }

        // Road info
        b.tvRoadName.text = snapshot.currentRoad.ifBlank { "当前道路" }
        val metaParts = mutableListOf<String>()
        if (snapshot.nextRoad.isNotBlank()) {
            val seg = AmapBroadcastParser.formatDistance(snapshot.segmentRemainMeters)
            metaParts.add(if (seg.isNotEmpty()) "$seg 进入 ${snapshot.nextRoad}" else "前方 ${snapshot.nextRoad}")
        }
        if (snapshot.currentSpeedKmh >= 0) {
            metaParts.add("${snapshot.currentSpeedKmh} km/h")
        }
        b.tvRoadMeta.text = metaParts.joinToString(" · ").ifEmpty { "高德广播已连接" }

        // Lane guidance bar
        if (snapshot.lanes.isNotEmpty()) {
            val ssb = SpannableStringBuilder()
            snapshot.lanes.forEachIndexed { idx, lane ->
                if (idx > 0) ssb.append(" ")
                val start = ssb.length
                ssb.append(AmapBroadcastParser.laneArrow(lane.direction))
                val color = if (lane.isRecommended) Color.parseColor("#38BDF8") else Color.parseColor("#64748B")
                ssb.setSpan(ForegroundColorSpan(color), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            b.tvLaneBar.text = ssb
            b.tvLaneBar.visibility = View.VISIBLE
        } else {
            b.tvLaneBar.visibility = View.GONE
        }

        // Speed limit badge
        val effectiveLimit = when {
            snapshot.cameraSpeedLimit > 0 -> snapshot.cameraSpeedLimit
            snapshot.speedLimitKmh > 0 -> snapshot.speedLimitKmh
            else -> -1
        }
        val isOverspeed = effectiveLimit > 0 && snapshot.currentSpeedKmh > effectiveLimit
        if (effectiveLimit > 0) {
            b.speedContainer.visibility = View.VISIBLE
            b.tvSpeedLimit.text = effectiveLimit.toString()
            b.tvSpeedLimit.setTextColor(if (isOverspeed) Color.parseColor("#DC2626") else Color.parseColor("#111827"))
        } else {
            b.speedContainer.visibility = View.GONE
        }

        // Traffic violation camera alert strip
        if (snapshot.cameraDistMeters in 1..1000) {
            val camLabel = AmapBroadcastParser.cameraTypeName(snapshot.cameraType, snapshot.cameraSpeedLimit)
            val distStr = AmapBroadcastParser.formatDistance(snapshot.cameraDistMeters)
            val urgent = snapshot.cameraDistMeters <= 200 || isOverspeed
            b.cameraAlertContainer.visibility = View.VISIBLE
            b.cameraAlertContainer.setBackgroundResource(
                if (urgent) R.drawable.bg_camera_urgent else R.drawable.bg_camera_alert
            )
            b.tvCameraAlert.text = "📷 $camLabel · 前方 $distStr"
            b.tvCameraAlert.setTextColor(
                if (urgent) Color.parseColor("#FCA5A5") else Color.parseColor("#FDE68A")
            )
            maybePlayCameraBeep(now, snapshot.cameraType, snapshot.cameraDistMeters)
        } else {
            b.cameraAlertContainer.visibility = View.GONE
        }
    }

    private fun maybePlayCameraBeep(nowMs: Long, cameraType: Int, distMeters: Int) {
        if (!prefs.cameraBeepEnabled || distMeters > 350) return
        val cooldownMs = if (cameraType != lastCameraTypeBeeped) 4_000L else 15_000L
        if (nowMs - lastCameraBeepMs < cooldownMs) return
        lastCameraBeepMs = nowMs
        lastCameraTypeBeeped = cameraType
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 180)
            mainHandler.postDelayed({ runCatching { tone.release() } }, 350L)
        }
    }

    private fun bindPrimaryLight(b: LayoutHudCapsuleBinding, light: TrafficLightState) {
        b.lightPillContainer.setBackgroundResource(bgForColor(light.color))
        val colorInt = textColorFor(light.color)
        b.tvLightArrow.text = AmapBroadcastParser.directionArrow(light.direction)
        b.tvLightArrow.setTextColor(colorInt)
        b.tvLightCountdown.text = "${light.countdownSeconds}s"
        b.tvLightCountdown.setTextColor(colorInt)
        b.tvLightSub.text = when {
            light.waitRounds > 0 -> "等${light.waitRounds}轮"
            light.color == LightColor.RED -> "红灯"
            light.color == LightColor.GREEN -> "绿灯"
            light.color == LightColor.YELLOW -> "黄灯"
            else -> ""
        }
    }

    private fun bgForColor(color: LightColor): Int = when (color) {
        LightColor.RED -> R.drawable.bg_light_red
        LightColor.GREEN -> R.drawable.bg_light_green
        LightColor.YELLOW -> R.drawable.bg_light_yellow
        LightColor.NONE -> R.drawable.bg_light_neutral
    }

    private fun textColorFor(color: LightColor): Int = when (color) {
        LightColor.RED -> Color.parseColor("#F87171")
        LightColor.GREEN -> Color.parseColor("#34D399")
        LightColor.YELLOW -> Color.parseColor("#FBBF24")
        LightColor.NONE -> Color.WHITE
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.channel_hud_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.channel_hud_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_hud)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }
}
