package dev.namdev.nativebridge.core

enum class WedgeDevices(val id: String) {
    /** Only physical keyboards plugged in or paired: a wedge scanner is one. */
    EXTERNAL("external"),

    /** Any keyboard, including virtual ones: the emulator's, or keys injected with `adb shell input`. */
    ANY("any"),
}

/** Scan-to-intent: the device's built-in scanner broadcasts each code with this action. */
data class BroadcastConfig(val action: String, val dataExtra: String, val symbologyExtra: String?)

data class ScannerConfig(
    val keyboardWedge: Boolean = true,
    val wedgeDevices: WedgeDevices = WedgeDevices.EXTERNAL,
    val maxKeyIntervalMs: Long = DEFAULT_INTERVAL_MS,
    val minLength: Int = DEFAULT_MIN_LENGTH,
    val broadcast: BroadcastConfig? = null,
) {
    companion object {
        const val DEFAULT_INTERVAL_MS = 60L
        const val DEFAULT_MIN_LENGTH = 4
        private val INTERVAL_RANGE = 5L..1_000L
        private val LENGTH_RANGE = 1..100

        fun fromMap(map: Map<String, Any?>): ScannerConfig {
            val devicesId = map["wedgeDevices"] as? String ?: WedgeDevices.EXTERNAL.id
            val devices = WedgeDevices.entries.firstOrNull { it.id == devicesId }
                ?: bad("wedgeDevices must be 'external' or 'any'")
            val interval = (map["maxKeyIntervalMs"] as? Number)?.toLong() ?: DEFAULT_INTERVAL_MS
            if (interval !in INTERVAL_RANGE) bad("maxKeyIntervalMs must be in $INTERVAL_RANGE")
            val minLength = (map["minLength"] as? Number)?.toInt() ?: DEFAULT_MIN_LENGTH
            if (minLength !in LENGTH_RANGE) bad("minLength must be in $LENGTH_RANGE")
            val action = (map["broadcastAction"] as? String)?.takeIf { it.isNotBlank() }
            val dataExtra = (map["broadcastDataExtra"] as? String)?.takeIf { it.isNotBlank() }
            if (action != null && dataExtra == null) bad("broadcastDataExtra is needed with broadcastAction")
            val symbologyExtra = (map["broadcastSymbologyExtra"] as? String)?.takeIf { it.isNotBlank() }
            val broadcast = if (action != null && dataExtra != null) {
                BroadcastConfig(action, dataExtra, symbologyExtra)
            } else {
                null
            }
            val wedge = map["keyboardWedge"] as? Boolean ?: true
            if (!wedge && broadcast == null) bad("Turn on keyboardWedge or give a broadcastAction")
            return ScannerConfig(wedge, devices, interval, minLength, broadcast)
        }

        private fun bad(message: String): Nothing = fail(ErrorCode.E_SCANNER, message)
    }
}
