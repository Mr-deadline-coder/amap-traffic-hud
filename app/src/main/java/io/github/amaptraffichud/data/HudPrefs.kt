package io.github.amaptraffichud.data

import android.content.Context

class HudPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("hud_prefs", Context.MODE_PRIVATE)

    var targetDisplayId: Int
        get() = sp.getInt("target_display_id", 0)
        set(value) = sp.edit().putInt("target_display_id", value).apply()

    fun getOverlayX(displayId: Int, defaultX: Int = 48): Int =
        sp.getInt("overlay_x_d$displayId", sp.getInt("overlay_x", defaultX))

    fun setOverlayX(displayId: Int, value: Int) {
        sp.edit().putInt("overlay_x_d$displayId", value).apply()
    }

    fun getOverlayY(displayId: Int, defaultY: Int = 24): Int =
        sp.getInt("overlay_y_d$displayId", sp.getInt("overlay_y", defaultY))

    fun setOverlayY(displayId: Int, value: Int) {
        sp.edit().putInt("overlay_y_d$displayId", value).apply()
    }

    /**
     * Custom HUD rendering DPI (120..360). Default 240 dpi prevents cramped layout
     * on low-DPI automotive screens (such as 144 dpi / 160 dpi 2400x1200 head units).
     */
    var hudDpi: Int
        get() = sp.getInt("hud_dpi", 240).coerceIn(120, 360)
        set(value) = sp.edit().putInt("hud_dpi", value.coerceIn(120, 360)).apply()

    /**
     * Relative scale percentage (70..180), combined with hudDpi via native Configuration.densityDpi
     * so WindowManager WRAP_CONTENT resizes cleanly without ever clipping content.
     */
    var scalePercent: Int
        get() = sp.getInt("scale_percent", 100).coerceIn(70, 180)
        set(value) = sp.edit().putInt("scale_percent", value.coerceIn(70, 180)).apply()

    var opacityPercent: Int
        get() = sp.getInt("opacity_percent", 92).coerceIn(40, 100)
        set(value) = sp.edit().putInt("opacity_percent", value.coerceIn(40, 100)).apply()

    var lockPosition: Boolean
        get() = sp.getBoolean("lock_position", false)
        set(value) = sp.edit().putBoolean("lock_position", value).apply()

    var autoHideWhenIdle: Boolean
        get() = sp.getBoolean("auto_hide_idle", false)
        set(value) = sp.edit().putBoolean("auto_hide_idle", value).apply()

    var autoStartOnBoot: Boolean
        get() = sp.getBoolean("auto_start_boot", false)
        set(value) = sp.edit().putBoolean("auto_start_boot", value).apply()

    var cameraBeepEnabled: Boolean
        get() = sp.getBoolean("camera_beep_enabled", true)
        set(value) = sp.edit().putBoolean("camera_beep_enabled", value).apply()
}
