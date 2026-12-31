package io.github.amaptraffichud

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import io.github.amaptraffichud.data.HudPrefs
import io.github.amaptraffichud.hud.HudOverlayService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = HudPrefs(context)
        if (prefs.autoStartOnBoot && Settings.canDrawOverlays(context)) {
            HudOverlayService.start(context)
        }
    }
}
