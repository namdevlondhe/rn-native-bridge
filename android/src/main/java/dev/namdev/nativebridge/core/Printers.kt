package dev.namdev.nativebridge.core

import java.io.Closeable

enum class PrinterKind(val id: String) {
    SIMULATOR("simulator"),
    NETWORK("network"),
    USB("usb"),
    BLUETOOTH("bluetooth"),
}

data class PrinterInfo(
    val id: String,
    val name: String,
    val kind: PrinterKind,
    val address: String,
    val columns: Int,
    val needsPermission: Boolean = false,
)

data class PrinterStatus(
    val online: Boolean,
    val paperOut: Boolean = false,
    val paperLow: Boolean = false,
    val coverOpen: Boolean = false,
    /** False when the printer did not answer; the flags then say nothing. */
    val known: Boolean = true,
) {
    /** Why printing would fail now, or null if it would not. */
    fun blocker(): BridgeException? = when {
        !known -> null
        coverOpen -> BridgeException(ErrorCode.E_COVER_OPEN, "The printer cover is open")
        paperOut -> BridgeException(ErrorCode.E_PAPER_OUT, "The printer is out of paper")
        !online -> BridgeException(ErrorCode.E_OFFLINE, "The printer reports itself offline")
        else -> null
    }

    companion object {
        val UNKNOWN = PrinterStatus(online = true, known = false)
    }
}

/** A connection to one printer. Opened per job and closed after it, so a printer is never held between jobs. */
interface PrinterTransport : Closeable {
    /** Whether [read] can return answers to `DLE EOT` status requests. */
    val canReadStatus: Boolean

    /** Throws [BridgeException] with [ErrorCode.E_OFFLINE], [ErrorCode.E_TIMEOUT] or [ErrorCode.E_NO_PERMISSION]. */
    fun open()

    /** Throws [BridgeException] with [ErrorCode.E_IO] if the connection breaks. */
    fun write(bytes: ByteArray)

    /** Up to [max] bytes, waiting at most [timeoutMs]; empty if nothing arrived. */
    fun read(max: Int, timeoutMs: Long): ByteArray
}

/**
 * Real-time status over `DLE EOT`. Each answer is one byte whose bits 1 and 4 are set and bits 0 and 7 clear,
 * which is how an answer is told apart from other data a printer may send.
 */
@Suppress("MagicNumber")
object StatusQuery {

    fun isStatusByte(b: Int) = b and 0x93 == 0x12

    /** Asks for printer, offline-cause and paper status. Printers that stay silent get [PrinterStatus.UNKNOWN]. */
    fun query(transport: PrinterTransport, timeoutMs: Long = DEFAULT_TIMEOUT_MS): PrinterStatus {
        if (!transport.canReadStatus) return PrinterStatus.UNKNOWN
        val printer = ask(transport, 1, timeoutMs) ?: return PrinterStatus.UNKNOWN
        val cause = ask(transport, 2, timeoutMs) ?: 0x12
        val paper = ask(transport, 4, timeoutMs) ?: 0x12
        return parse(printer, cause, paper)
    }

    fun parse(printer: Int, offlineCause: Int, paper: Int) = PrinterStatus(
        online = printer and 0x08 == 0,
        coverOpen = offlineCause and 0x04 != 0,
        paperOut = paper and 0x60 != 0 || offlineCause and 0x20 != 0,
        paperLow = paper and 0x0C != 0,
    )

    private fun ask(transport: PrinterTransport, n: Int, timeoutMs: Long): Int? {
        transport.write(EscPos.statusRequest(n))
        return transport.read(1, timeoutMs).firstOrNull()?.toInt()?.and(0xFF)?.takeIf(::isStatusByte)
    }

    const val DEFAULT_TIMEOUT_MS = 800L
}
