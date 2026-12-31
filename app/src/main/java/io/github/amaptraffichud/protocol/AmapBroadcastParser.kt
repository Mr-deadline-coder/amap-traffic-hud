package io.github.amaptraffichud.protocol

import android.content.Intent
import android.os.Bundle
import io.github.amaptraffichud.model.HudSnapshot
import io.github.amaptraffichud.model.LaneItem
import io.github.amaptraffichud.model.LightColor
import io.github.amaptraffichud.model.RawBroadcastEntry
import io.github.amaptraffichud.model.TrafficLightState
import org.json.JSONArray
import org.json.JSONObject

/**
 * Parser for AMap Auto (高德地图车机版) standard Android broadcasts:
 * Action: AUTONAVI_STANDARD_BROADCAST_SEND
 *
 * Supported KEY_TYPEs:
 * - 10001: Turn-by-turn / cruise guide info (road, speed, limit, camera, maneuver, traffic lights)
 * - 10019: Navigation / cruise lifecycle & day/night mode (EXTRA_STATE)
 * - 13012: Lane guidance info (EXTRA_DRIVE_WAY JSON)
 * - Generic traffic-light JSON or flat extras on extended KEY_TYPEs across AMap Auto 6.x–8.x
 */
object AmapBroadcastParser {
    const val ACTION_AMAP_SEND = "AUTONAVI_STANDARD_BROADCAST_SEND"

    const val KEY_TYPE = "KEY_TYPE"
    const val TYPE_GUIDE_INFO = 10001
    const val TYPE_STATE_NOTIFY = 10019
    const val TYPE_TMC_SEGMENT = 13011
    const val TYPE_LANE_INFO = 13012

    fun parse(intent: Intent, previous: HudSnapshot, nowMs: Long = System.currentTimeMillis()): HudSnapshot {
        val extras = intent.extras ?: return previous
        val keyType = extras.getInt(KEY_TYPE, -1)

        return when (keyType) {
            TYPE_GUIDE_INFO -> parseGuideInfo(extras, previous, nowMs)
            TYPE_STATE_NOTIFY -> parseStateNotify(extras, previous, nowMs)
            TYPE_LANE_INFO -> parseLaneInfo(extras, previous, nowMs)
            else -> parseFallbackTrafficLight(extras, previous, nowMs)
        }
    }

    fun formatRawSummary(intent: Intent, nowMs: Long = System.currentTimeMillis()): RawBroadcastEntry {
        val extras = intent.extras
        val keyType = extras?.getInt(KEY_TYPE, -1) ?: -1
        if (extras == null || extras.isEmpty) {
            return RawBroadcastEntry(nowMs, keyType, "(empty extras)")
        }
        val parts = extras.keySet()
            .filter { it != KEY_TYPE }
            .sorted()
            .take(12)
            .map { key ->
                @Suppress("DEPRECATION")
                val v = extras.get(key)?.toString().orEmpty()
                val clipped = if (v.length > 48) v.take(48) + "…" else v
                "$key=$clipped"
            }
        return RawBroadcastEntry(nowMs, keyType, parts.joinToString(", "))
    }

    private fun parseGuideInfo(extras: Bundle, prev: HudSnapshot, nowMs: Long): HudSnapshot {
        val curRoad = extras.getString("CUR_ROAD_NAME").orEmpty().ifBlank { prev.currentRoad }
        val nextRoad = extras.getString("NEXT_ROAD_NAME").orEmpty()
        val curSpeed = extras.getInt("CUR_SPEED", prev.currentSpeedKmh)
        val limitSpeed = extras.getInt("LIMITED_SPEED", prev.speedLimitKmh)
        val icon = extras.getInt("ICON", extras.getInt("NEW_ICON", prev.maneuverIcon))
        val segRemain = extras.getInt("SEG_REMAIN_DIS", prev.segmentRemainMeters)
        val routeRemain = extras.getInt("ROUTE_REMAIN_DIS", prev.routeRemainMeters)
        val routeTime = extras.getInt("ROUTE_REMAIN_TIME", prev.routeRemainSeconds)
        val camDist = extras.getInt("CAMERA_DIST", -1)
        val camSpeed = extras.getInt("CAMERA_SPEED", -1)
        val camType = extras.getInt("CAMERA_TYPE", -1)
        val lightNum = extras.getInt("TRAFFIC_LIGHT_NUM", prev.remainingLightCount)

        val inlineLights = extractTrafficLights(extras)
        val resolvedLights = when {
            inlineLights != null -> inlineLights
            // Keep recent lights for up to 5 seconds if 10001 frame doesn't carry light extras
            nowMs - prev.lastUpdatedMs <= 5000L -> prev.lights
            else -> emptyList()
        }

        return prev.copy(
            isActive = true,
            currentRoad = curRoad,
            nextRoad = nextRoad,
            currentSpeedKmh = curSpeed,
            speedLimitKmh = limitSpeed,
            maneuverIcon = icon,
            segmentRemainMeters = segRemain,
            routeRemainMeters = routeRemain,
            routeRemainSeconds = routeTime,
            cameraDistMeters = camDist,
            cameraSpeedLimit = camSpeed,
            cameraType = camType,
            remainingLightCount = lightNum,
            lights = resolvedLights,
            lastUpdatedMs = nowMs
        )
    }

    private fun parseStateNotify(extras: Bundle, prev: HudSnapshot, nowMs: Long): HudSnapshot {
        val state = extras.getInt("EXTRA_STATE", -1)
        return when (state) {
            // 8=start navigation, 10=start cruise
            8, 10 -> prev.copy(isActive = true, lastUpdatedMs = nowMs)
            // 9=exit navigation, 11=stop cruise, 12=app exit
            9, 11, 12 -> HudSnapshot(isActive = false, isNightMode = prev.isNightMode, lastUpdatedMs = nowMs)
            // 16=day mode, 17=night mode
            16 -> prev.copy(isNightMode = false, lastUpdatedMs = nowMs)
            17 -> prev.copy(isNightMode = true, lastUpdatedMs = nowMs)
            else -> prev
        }
    }

    private fun parseLaneInfo(extras: Bundle, prev: HudSnapshot, nowMs: Long): HudSnapshot {
        val raw = extras.getString("EXTRA_DRIVE_WAY")
            ?: extras.getString("DRIVE_WAY_INFO")
            ?: return prev

        val lanes = mutableListOf<LaneItem>()
        runCatching {
            val trimmed = raw.trim()
            val array = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val obj = JSONObject(trimmed)
                obj.optJSONArray("drive_way_info")
                    ?: obj.optJSONArray("lanes")
                    ?: JSONArray()
            }
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val icon = item.optInt(
                    "drive_way_icon",
                    item.optInt("front_lane", item.optInt("direction", 0))
                )
                val recommended = item.optBoolean(
                    "is_recommended",
                    item.optInt("front_lane", -1) != 255 && item.optInt("back_lane", -1) != 255
                )
                lanes.add(LaneItem(direction = icon, isRecommended = recommended))
            }
        }

        return prev.copy(
            isActive = true,
            lanes = lanes,
            lastUpdatedMs = nowMs
        )
    }

    private fun parseFallbackTrafficLight(extras: Bundle, prev: HudSnapshot, nowMs: Long): HudSnapshot {
        val lights = extractTrafficLights(extras) ?: return prev
        return prev.copy(
            isActive = true,
            lights = lights,
            lastUpdatedMs = nowMs
        )
    }

    /**
     * Extracts traffic-light countdown states from either:
     * 1. JSON string extras (EXTRA_TRAFFIC_LIGHT / TRAFFIC_LIGHT_INFO / trafficLight / lightInfo)
     * 2. Flat integer extras (TRAFFIC_LIGHT_STATUS / TRAFFIC_LIGHT_COUNTDOWN / TRAFFIC_LIGHT_DIR)
     */
    private fun extractTrafficLights(extras: Bundle): List<TrafficLightState>? {
        val jsonCandidateKeys = listOf(
            "EXTRA_TRAFFIC_LIGHT",
            "TRAFFIC_LIGHT_INFO",
            "trafficLight",
            "traffic_light",
            "lightInfo"
        )
        for (key in jsonCandidateKeys) {
            val raw = extras.getString(key)
            if (!raw.isNullOrBlank()) {
                val parsed = parseTrafficLightJson(raw)
                if (parsed.isNotEmpty()) return parsed
            }
        }

        // Also scan any extra key containing "TRAFFIC_LIGHT" with JSON payload
        for (key in extras.keySet()) {
            if (key.contains("LIGHT", ignoreCase = true) && key != "TRAFFIC_LIGHT_NUM") {
                val raw = extras.getString(key)
                if (!raw.isNullOrBlank() && (raw.trim().startsWith("{") || raw.trim().startsWith("["))) {
                    val parsed = parseTrafficLightJson(raw)
                    if (parsed.isNotEmpty()) return parsed
                }
            }
        }

        // Flat extra format (used by simulator and simplified broadcast bridges)
        if (extras.containsKey("TRAFFIC_LIGHT_STATUS") || extras.containsKey("TRAFFIC_LIGHT_COUNTDOWN")) {
            val statusCode = extras.getInt("TRAFFIC_LIGHT_STATUS", 0)
            val countdown = extras.getInt("TRAFFIC_LIGHT_COUNTDOWN", -1)
            val dir = extras.getInt("TRAFFIC_LIGHT_DIR", 0)
            val waitRounds = extras.getInt("TRAFFIC_LIGHT_WAIT_NUM", 0)
            val color = mapLightColor(statusCode)
            if (color != LightColor.NONE && countdown >= 0) {
                return listOf(TrafficLightState(color, countdown, dir, waitRounds))
            }
            return emptyList()
        }

        return null
    }

    private fun parseTrafficLightJson(raw: String): List<TrafficLightState> {
        val result = mutableListOf<TrafficLightState>()
        runCatching {
            val trimmed = raw.trim()
            val array = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val obj = JSONObject(trimmed)
                obj.optJSONArray("lights")
                    ?: obj.optJSONArray("trafficLights")
                    ?: obj.optJSONArray("list")
                    ?: JSONArray().put(obj)
            }
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val statusCode = item.optInt(
                    "status",
                    item.optInt("lightStatus", item.optInt("color", 0))
                )
                val countdown = item.optInt(
                    "countdown",
                    item.optInt("redLightCountDownSeconds", item.optInt("remainTime", -1))
                )
                val dir = item.optInt("dir", item.optInt("direction", 0))
                val waitRounds = item.optInt("waitNum", item.optInt("waitRounds", 0))
                val color = mapLightColor(statusCode)
                if (color != LightColor.NONE && countdown >= 0) {
                    result.add(TrafficLightState(color, countdown, dir, waitRounds))
                }
            }
        }
        return result
    }

    private fun mapLightColor(code: Int): LightColor = when (code) {
        1 -> LightColor.RED
        2 -> LightColor.GREEN
        3 -> LightColor.YELLOW
        else -> LightColor.NONE
    }

    fun directionArrow(dir: Int): String = when (dir) {
        1 -> "←"
        2 -> "→"
        3 -> "↶"
        4 -> "↖"
        5 -> "↗"
        else -> "↑"
    }

    /**
     * Maps AMap Auto drive_way_icon codes to compact automotive lane arrows.
     */
    fun laneArrow(icon: Int): String = when (icon) {
        0 -> "↑"      // 直行
        1 -> "←"      // 左转
        2 -> "↰"      // 直行+左转
        3 -> "→"      // 右转
        4 -> "↱"      // 直行+右转
        5 -> "↶"      // 左转+调头
        6 -> "↔"      // 左转+右转
        7 -> "⇪"      // 直行+左转+右转
        8 -> "↶"      // 调头
        9 -> "⤿"      // 直行+调头
        10 -> "↰"     // 直行+左转+调头
        11 -> "↔"     // 左转+右转+调头
        13 -> "🚌"    // 公交专用道
        else -> "↑"
    }

    /**
     * Maps AMap Auto CAMERA_TYPE values to human-readable Chinese violation camera alerts.
     */
    fun cameraTypeName(type: Int, speedLimit: Int): String = when (type) {
        0 -> if (speedLimit > 0) "测速拍照 ${speedLimit}km/h" else "测速拍照"
        1 -> "监控拍照"
        2 -> "闯红灯拍照"
        3 -> "违章拍照"
        4 -> "公交道拍照"
        5 -> "应急车道拍照"
        6 -> "非机动车道拍照"
        7 -> "区间测速起点"
        8 -> "区间测速终点"
        9 -> if (speedLimit > 0) "区间测速 ${speedLimit}km/h" else "区间测速"
        10 -> "礼让行人拍照"
        11 -> "违停拍照"
        12 -> "压线/变道拍照"
        else -> if (speedLimit > 0) "电子眼限速 $speedLimit" else "违章拍照"
    }

    fun maneuverArrow(icon: Int): String = when (icon) {
        2 -> "←"
        3 -> "→"
        4 -> "↖"
        5 -> "↗"
        6 -> "↙"
        7 -> "↘"
        8 -> "↶"
        9 -> "↑"
        11, 12 -> "⟳"
        else -> "↑"
    }

    fun formatDistance(meters: Int): String = when {
        meters < 0 -> ""
        meters >= 1000 -> String.format("%.1fkm", meters / 1000.0)
        else -> "${meters}m"
    }
}
