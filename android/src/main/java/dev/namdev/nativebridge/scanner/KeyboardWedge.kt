package dev.namdev.nativebridge.scanner

import android.os.Build
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import dev.namdev.nativebridge.core.ScannerConfig
import dev.namdev.nativebridge.core.WedgeAssembler
import dev.namdev.nativebridge.core.WedgeDevices

/**
 * Reads keyboard-wedge scanners from key events. Keys it takes never reach the focused view, so a scan does not
 * end up typed into a text field. Two exceptions keep normal typing working:
 * - keys from devices that [ScannerConfig.wedgeDevices] excludes pass through;
 * - while a text field has focus, every key passes through and scanning pauses.
 */
internal class KeyboardWedge(
    private val config: ScannerConfig,
    private val textFieldFocused: () -> Boolean,
    private val onScan: (raw: String, deviceName: String) -> Unit,
    private val onRejected: (raw: String, reason: String) -> Unit,
) {
    private val assembler = WedgeAssembler(config.maxKeyIntervalMs, config.minLength)

    /** Whether the last Enter/Tab press was taken, so its release goes the same way. */
    private var terminatorTaken = false

    fun handle(event: KeyEvent): Boolean {
        if (!accepts(event.device) || textFieldFocused()) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        return when {
            event.keyCode in TERMINATORS -> {
                if (down) terminatorTaken = terminate(event)
                terminatorTaken
            }
            KeyEvent.isModifierKey(event.keyCode) -> true // scanners press Shift for capitals
            else -> {
                val char = event.getUnicodeChar(event.metaState)
                val printable = char > 0 && char and KeyCharacterMap.COMBINING_ACCENT == 0
                if (printable && down) assembler.onChar(char.toChar(), event.eventTime)
                printable
            }
        }
    }

    /** Enter or Tab ends a code. Returns false for a plain Enter with nothing before it, so the app gets it. */
    private fun terminate(event: KeyEvent): Boolean =
        when (val result = assembler.onTerminator(event.eventTime)) {
            is WedgeAssembler.Result.Scanned -> {
                onScan(result.raw, event.device?.name ?: "Keyboard")
                true
            }
            is WedgeAssembler.Result.Rejected -> {
                if (result.raw.isNotEmpty()) onRejected(result.raw, result.reason)
                result.raw.isNotEmpty()
            }
            WedgeAssembler.Result.Pending -> true
        }

    fun reset() = assembler.reset()

    private fun accepts(device: InputDevice?): Boolean {
        if (device == null) return config.wedgeDevices == WedgeDevices.ANY
        if (device.sources and InputDevice.SOURCE_KEYBOARD != InputDevice.SOURCE_KEYBOARD) return false
        return when (config.wedgeDevices) {
            WedgeDevices.ANY -> true
            WedgeDevices.EXTERNAL -> !device.isVirtual &&
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || device.isExternal)
        }
    }

    private companion object {
        val TERMINATORS = setOf(KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_TAB)
    }
}
