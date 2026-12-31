package io.github.amaptraffichud.protocol

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * Emits realistic local AUTONAVI_STANDARD_BROADCAST_SEND intents so users can preview
 * and position the floating HUD capsule while parked.
 */
object DemoBroadcastSimulator {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var tick = 0

    val isRunning: Boolean
        get() = running

    fun toggle(context: Context): Boolean {
        if (running) {
            stop()
        } else {
            start(context.applicationContext)
        }
        return running
    }

    fun start(appContext: Context) {
        if (running) return
        running = true
        tick = 0
        scheduleNext(appContext)
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
    }

    private fun scheduleNext(appContext: Context) {
        if (!running) return
        emitFrame(appContext, tick)
        tick++
        handler.postDelayed({ scheduleNext(appContext) }, 1000L)
    }

    private fun emitFrame(appContext: Context, step: Int) {
        val cycle = step % 30
        val isRed = cycle < 15
        val straightSeconds = if (isRed) (15 - cycle) else (30 - cycle)
        val leftSeconds = if (cycle < 10) (10 - cycle) else (30 - cycle)
        val leftStatus = if (cycle < 10) 2 else 1

        val lightsJson = JSONArray().apply {
            put(JSONObject().apply {
                put("status", if (isRed) 1 else 2)
                put("countdown", straightSeconds)
                put("dir", 0)
                put("waitNum", if (isRed && straightSeconds > 8) 1 else 0)
            })
            put(JSONObject().apply {
                put("status", leftStatus)
                put("countdown", leftSeconds)
                put("dir", 1)
                put("waitNum", 0)
            })
        }

        val cameraType = when ((step / 10) % 3) {
            0 -> 2 // 闯红灯拍照
            1 -> 0 // 测速拍照
            else -> 3 // 违章拍照
        }

        val guideIntent = Intent(AmapBroadcastParser.ACTION_AMAP_SEND).apply {
            setPackage(appContext.packageName)
            putExtra(AmapBroadcastParser.KEY_TYPE, AmapBroadcastParser.TYPE_GUIDE_INFO)
            putExtra("CUR_ROAD_NAME", "深南大道")
            putExtra("NEXT_ROAD_NAME", "科苑南路")
            putExtra("CUR_SPEED", if (isRed) 18 else 54)
            putExtra("LIMITED_SPEED", 60)
            putExtra("ICON", 9)
            putExtra("SEG_REMAIN_DIS", (320 - cycle * 8).coerceAtLeast(30))
            putExtra("CAMERA_DIST", (280 - (step % 10) * 24).coerceAtLeast(40))
            putExtra("CAMERA_SPEED", if (cameraType == 0) 60 else 0)
            putExtra("CAMERA_TYPE", cameraType)
            putExtra("TRAFFIC_LIGHT_NUM", 4)
            putExtra("EXTRA_TRAFFIC_LIGHT", lightsJson.toString())
        }
        appContext.sendBroadcast(guideIntent)

        if (step % 5 == 0) {
            val lanesJson = JSONArray().apply {
                put(JSONObject().put("drive_way_icon", 1).put("is_recommended", false))
                put(JSONObject().put("drive_way_icon", 2).put("is_recommended", true))
                put(JSONObject().put("drive_way_icon", 0).put("is_recommended", true))
                put(JSONObject().put("drive_way_icon", 3).put("is_recommended", false))
            }
            val laneIntent = Intent(AmapBroadcastParser.ACTION_AMAP_SEND).apply {
                setPackage(appContext.packageName)
                putExtra(AmapBroadcastParser.KEY_TYPE, AmapBroadcastParser.TYPE_LANE_INFO)
                putExtra("EXTRA_DRIVE_WAY", lanesJson.toString())
            }
            appContext.sendBroadcast(laneIntent)
        }
    }
}
