package dev.namdev.nativebridge.scanner

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.widget.EditText
import androidx.core.content.ContextCompat
import com.facebook.react.bridge.ReactApplicationContext
import dev.namdev.nativebridge.HardwareBridge
import dev.namdev.nativebridge.core.DecodedScan
import dev.namdev.nativebridge.core.ScannerConfig
import dev.namdev.nativebridge.core.SymbologyDetector

data class ScanSource(val id: String, val deviceName: String)

/**
 * One running scanner configuration: a keyboard wedge, a scan-to-intent receiver, or both. [stop] removes both,
 * so nothing stays registered after the module is torn down.
 */
internal class ScannerSession(
    private val context: ReactApplicationContext,
    private val config: ScannerConfig,
    private val deliver: (DecodedScan, ScanSource) -> Unit,
    private val reject: (raw: String, reason: String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var keyHandler: ((KeyEvent) -> Boolean)? = null
    private var receiver: BroadcastReceiver? = null

    fun start() {
        if (config.keyboardWedge) {
            val wedge = KeyboardWedge(
                config = config,
                textFieldFocused = { context.currentActivity?.currentFocus is EditText },
                onScan = { raw, device -> deliver(SymbologyDetector.detect(raw), ScanSource("wedge", device)) },
                onRejected = reject,
            )
            val handler: (KeyEvent) -> Boolean = wedge::handle
            keyHandler = handler
            main.post { HardwareBridge.keyHandler = handler }
        }
        config.broadcast?.let { broadcast ->
            val r = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    val data = intent.getStringExtra(broadcast.dataExtra) ?: return
                    val hint = broadcast.symbologyExtra?.let(intent::getStringExtra)
                    deliver(SymbologyDetector.detect(data, hint), ScanSource("broadcast", "Built-in scanner"))
                }
            }
            // Exported: the built-in scanner is another app. What it sends is untrusted input, like any scan.
            ContextCompat.registerReceiver(context, r, IntentFilter(broadcast.action), ContextCompat.RECEIVER_EXPORTED)
            receiver = r
        }
    }

    fun stop() {
        val handler = keyHandler
        if (handler != null) {
            main.post { if (HardwareBridge.keyHandler === handler) HardwareBridge.keyHandler = null }
        }
        keyHandler = null
        receiver?.let { runCatching { context.unregisterReceiver(it) } }
        receiver = null
    }
}
