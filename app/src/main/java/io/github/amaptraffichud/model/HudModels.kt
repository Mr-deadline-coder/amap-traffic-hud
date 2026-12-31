package io.github.amaptraffichud.model

enum class LightColor {
    NONE,
    RED,
    GREEN,
    YELLOW
}

data class TrafficLightState(
    val color: LightColor = LightColor.NONE,
    val countdownSeconds: Int = -1,
    val direction: Int = 0, // 0=straight, 1=left, 2=right, 3=u-turn
    val waitRounds: Int = 0
)

data class LaneItem(
    val direction: Int,
    val isRecommended: Boolean
)

data class HudSnapshot(
    val isActive: Boolean = false,
    val currentRoad: String = "",
    val nextRoad: String = "",
    val currentSpeedKmh: Int = -1,
    val speedLimitKmh: Int = -1,
    val maneuverIcon: Int = 0,
    val segmentRemainMeters: Int = -1,
    val routeRemainMeters: Int = -1,
    val routeRemainSeconds: Int = -1,
    val cameraDistMeters: Int = -1,
    val cameraSpeedLimit: Int = -1,
    val cameraType: Int = -1,
    val remainingLightCount: Int = -1,
    val lights: List<TrafficLightState> = emptyList(),
    val lanes: List<LaneItem> = emptyList(),
    val isNightMode: Boolean = true,
    val lastUpdatedMs: Long = 0L
)

data class RawBroadcastEntry(
    val timestampMs: Long,
    val keyType: Int,
    val summary: String
)
