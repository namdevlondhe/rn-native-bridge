package dev.namdev.nativebridge

import android.util.Log
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReadableArray
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap
import com.facebook.react.module.annotations.ReactModule
import dev.namdev.nativebridge.core.Block
import dev.namdev.nativebridge.core.BridgeException
import dev.namdev.nativebridge.core.DecodedScan
import dev.namdev.nativebridge.core.ErrorCode
import dev.namdev.nativebridge.core.Paper
import dev.namdev.nativebridge.core.PrintSpooler
import dev.namdev.nativebridge.core.PrinterInfo
import dev.namdev.nativebridge.core.PrinterStatus
import dev.namdev.nativebridge.core.ReceiptEncoder
import dev.namdev.nativebridge.core.ReceiptParser
import dev.namdev.nativebridge.core.ScannerConfig
import dev.namdev.nativebridge.core.SimulatedPrinter
import dev.namdev.nativebridge.core.SymbologyDetector
import dev.namdev.nativebridge.printer.PrinterRegistry
import dev.namdev.nativebridge.scanner.ScanSource
import dev.namdev.nativebridge.scanner.ScannerSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The Turbo Module. It implements the codegen class `NativeHardwareBridgeSpec`, so a method missing here, or with
 * the wrong types, fails the build instead of failing at run time.
 *
 * Threading: methods are called on the JS thread and return at once. Printer work runs on [Dispatchers.IO] and
 * settles its promise from there; [PrintSpooler] keeps jobs for one printer in order. Events may be emitted from
 * any thread. [invalidate] (a reload, or the app closing) stops the scanner and cancels pending work.
 */
@ReactModule(name = NativeHardwareBridgeSpec.NAME)
class HardwareBridgeModule(private val context: ReactApplicationContext) : NativeHardwareBridgeSpec(context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val simulator = SimulatedPrinter(onPaper = { paper ->
        emitOnPaper(paperEvent(PrinterRegistry.SIMULATOR_ID, PrintSpooler.currentJobId() ?: 0, paper))
    })
    private val printers = PrinterRegistry(context, simulator)
    private val spooler = PrintSpooler(onStatus = { id, status -> emitOnPrinterStatus(statusMap(id, status)) })
    private var scanner: ScannerSession? = null

    override fun getTypedExportedConstants(): Map<String, Any> = mapOf(
        "simulatorPrinterId" to PrinterRegistry.SIMULATOR_ID,
        "usbHostSupported" to PrinterRegistry.hasUsbHost(context),
        "bluetoothSupported" to PrinterRegistry.hasBluetooth(context),
    )

    // ---- Scanner ----

    override fun startScanner(options: ReadableMap, promise: Promise) = settle(promise) {
        val config = ScannerConfig.fromMap(options.toHashMap())
        synchronized(this) {
            scanner?.stop()
            scanner = ScannerSession(context, config, ::emitScan) { raw, reason ->
                // Length only: scanned data can be personal (IDs, tickets). Helps tune maxKeyIntervalMs.
                Log.d(TAG, "Ignored keyboard input of ${raw.length} characters: $reason")
            }.also { it.start() }
        }
        null
    }

    override fun stopScanner() = synchronized(this) {
        scanner?.stop()
        scanner = null
    }

    override fun simulateScan(data: String) =
        emitScan(SymbologyDetector.detect(data), ScanSource("simulated", "Simulator"))

    private fun emitScan(scan: DecodedScan, source: ScanSource) {
        emitOnScan(
            Arguments.createMap().apply {
                putString("data", scan.data)
                putString("symbology", scan.symbology)
                putString("source", source.id)
                putString("deviceName", source.deviceName)
                putDouble("timestamp", System.currentTimeMillis().toDouble())
            },
        )
    }

    // ---- Printers ----

    override fun listPrinters(promise: Promise) = background(promise) {
        Arguments.createArray().apply { printers.list().forEach { pushMap(printerMap(it)) } }
    }

    override fun addNetworkPrinter(host: String, port: Double, columns: Double, promise: Promise) = settle(promise) {
        val columnCount = columns.toInt()
        if (columnCount !in ReceiptEncoder.MIN_COLUMNS..ReceiptEncoder.MAX_COLUMNS) {
            val range = "${ReceiptEncoder.MIN_COLUMNS}..${ReceiptEncoder.MAX_COLUMNS}"
            throw BridgeException(ErrorCode.E_BAD_RECEIPT, "columns must be $range")
        }
        val info = runCatching { printers.addNetwork(host.trim(), port.toInt(), columnCount) }
            .getOrElse {
                throw BridgeException(ErrorCode.E_UNKNOWN_PRINTER, "Give a host name and a port from 1 to 65535")
            }
        printerMap(info)
    }

    override fun requestUsbPermission(printerId: String, promise: Promise) {
        try {
            printers.requestUsbPermission(printerId) { granted -> promise.resolve(granted) }
        } catch (e: BridgeException) {
            promise.reject(e.code.name, e.message, e)
        }
    }

    override fun print(printerId: String, blocks: ReadableArray, promise: Promise) {
        // Parsed on the JS thread: a bad receipt is rejected before any printer is touched.
        val parsed: List<Block>
        try {
            @Suppress("UNCHECKED_CAST")
            parsed = ReceiptParser.parse(blocks.toArrayList().map { it as? Map<String, Any?> ?: emptyMap() })
        } catch (e: BridgeException) {
            promise.reject(e.code.name, e.message, e)
            return
        }
        background(promise) {
            val info = printers.find(printerId)
            val payload = ReceiptEncoder(info.columns).encode(parsed)
            val result = spooler.print(info.id, { printers.transport(info) }, payload)
            Arguments.createMap().apply {
                putInt("jobId", result.jobId)
                putInt("bytes", result.bytes)
                putDouble("durationMs", result.durationMs.toDouble())
            }
        }
    }

    override fun openCashDrawer(printerId: String, promise: Promise) = background(promise) {
        val info = printers.find(printerId)
        spooler.print(info.id, { printers.transport(info) }, ReceiptEncoder(info.columns).encode(listOf(Block.Drawer)))
        null
    }

    override fun getPrinterStatus(printerId: String, promise: Promise) = background(promise) {
        val info = printers.find(printerId)
        statusMap(info.id, spooler.status(info.id) { printers.transport(info) })
    }

    override fun setSimulatorPaperOut(paperOut: Boolean) {
        simulator.paperOut = paperOut
        val status = PrinterStatus(online = !paperOut, paperOut = paperOut)
        emitOnPrinterStatus(statusMap(PrinterRegistry.SIMULATOR_ID, status))
    }

    override fun invalidate() {
        stopScanner()
        scope.cancel()
        super.invalidate()
    }

    private companion object {
        const val TAG = "HardwareBridge"
    }

    // ---- Helpers ----

    /** Runs [work] now and settles [promise]: a [BridgeException] becomes a rejection with its code. */
    private fun settle(promise: Promise, work: () -> Any?) {
        try {
            promise.resolve(work())
        } catch (e: BridgeException) {
            promise.reject(e.code.name, e.message, e)
        }
    }

    private fun background(promise: Promise, work: suspend () -> Any?) {
        scope.launch {
            try {
                promise.resolve(work())
            } catch (e: BridgeException) {
                promise.reject(e.code.name, e.message, e)
            } catch (e: SecurityException) {
                promise.reject(ErrorCode.E_NO_PERMISSION.name, e.message, e)
            }
        }
    }

    private fun printerMap(info: PrinterInfo): WritableMap = Arguments.createMap().apply {
        putString("id", info.id)
        putString("name", info.name)
        putString("kind", info.kind.id)
        putString("address", info.address)
        putInt("columns", info.columns)
        putBoolean("needsPermission", info.needsPermission)
    }

    private fun statusMap(printerId: String, status: PrinterStatus): WritableMap = Arguments.createMap().apply {
        putString("printerId", printerId)
        putBoolean("online", status.online)
        putBoolean("paperOut", status.paperOut)
        putBoolean("paperLow", status.paperLow)
        putBoolean("coverOpen", status.coverOpen)
        putBoolean("known", status.known)
    }

    private fun paperEvent(printerId: String, jobId: Int, paper: Paper): WritableMap = Arguments.createMap().apply {
        putString("printerId", printerId)
        putInt("jobId", jobId)
        putBoolean("drawerOpened", paper.drawerKicks > 0)
        putArray(
            "lines",
            Arguments.createArray().apply {
                paper.lines.forEach { line ->
                    pushMap(
                        Arguments.createMap().apply {
                            putString("kind", line.kind.id)
                            putString("text", line.text)
                            putString("align", line.align.id)
                            putBoolean("bold", line.bold)
                            putBoolean("large", line.large)
                            putBoolean("underline", line.underline)
                            putString("modules", line.modules)
                        },
                    )
                }
            },
        )
    }
}
