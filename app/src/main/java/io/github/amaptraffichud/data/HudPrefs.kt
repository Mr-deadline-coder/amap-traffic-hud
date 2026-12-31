package io.github.amaptraffichud.data

import android.content.Context

class HudPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("hud_prefs", Context.MODE_PRIVATE)

    var overlayX: Int
        get() = sp.getInt("overlay_x", 48)
        set(value) = sp.edit().putInt("overlay_x", value).apply()

    var overlayY: Int
        get() = sp.getInt("overlay_y", 28)
        set(value) = sp.edit().putInt("overlay_y", value).apply()

    var scalePercent: Int
        get() = sp.getInt("scale_percent", 100).coerceIn(80, 150)
        set(value) = sp.edit().putInt("scale_percent", value.coerceIn(80, 150)).apply()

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
