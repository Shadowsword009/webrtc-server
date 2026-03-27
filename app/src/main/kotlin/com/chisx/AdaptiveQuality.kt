package com.example.chisx

data class QualityProfile(
    val label: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val videoBps: Int,
    val audioBps: Int,
    val fecEnabled: Boolean
)

object AdaptiveQuality {

    // 6 tiers based on available bandwidth in Mbps
    fun getTier(bandwidthMbps: Double, packetLossPct: Double, rttMs: Double): Int {
        // Packet loss or high RTT forces a downgrade regardless of bandwidth
        if (packetLossPct > 8.0 || rttMs > 400) return 1

        return when {
            bandwidthMbps >= 20.0 -> 6
            bandwidthMbps >= 12.0 -> 5
            bandwidthMbps >= 4.0  -> 4
            bandwidthMbps >= 1.0  -> 3
            bandwidthMbps >= 0.3  -> 2
            else                  -> 1
        }
    }

    fun getProfile(tier: Int): QualityProfile = when (tier) {
        6 -> QualityProfile(
            label = "Max · 1080p60",
            width = 1920, height = 1080, fps = 60,
            videoBps = 15_000_000, audioBps = 32_000,
            fecEnabled = false
        )
        5 -> QualityProfile(
            label = "Ultra · 1080p30",
            width = 1920, height = 1080, fps = 30,
            videoBps = 8_000_000, audioBps = 32_000,
            fecEnabled = false
        )
        4 -> QualityProfile(
            label = "High · 720p30",
            width = 1280, height = 720, fps = 30,
            videoBps = 4_000_000, audioBps = 32_000,
            fecEnabled = false
        )
        3 -> QualityProfile(
            label = "Medium · 480p30",
            width = 854, height = 480, fps = 30,
            videoBps = 2_000_000, audioBps = 32_000,
            fecEnabled = true
        )
        2 -> QualityProfile(
            label = "Low · 360p15",
            width = 640, height = 360, fps = 15,
            videoBps = 600_000, audioBps = 24_000,
            fecEnabled = true
        )
        else -> QualityProfile(
            label = "Critical · 180p10",
            width = 320, height = 180, fps = 10,
            videoBps = 180_000, audioBps = 16_000,
            fecEnabled = true
        )
    }
}
