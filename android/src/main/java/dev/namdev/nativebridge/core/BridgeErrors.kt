package dev.namdev.nativebridge.core

/**
 * Error codes shared with JavaScript: a promise rejected by the module carries one of these names as its `code`,
 * and `HardwareError` in `src/errors.ts` lists the same set.
 */
enum class ErrorCode {
    /** A receipt block is malformed: unknown kind, bad barcode digits, missing text. */
    E_BAD_RECEIPT,

    /** No printer has that ID (unplugged, unpaired, or never added). */
    E_UNKNOWN_PRINTER,

    /** USB or Bluetooth permission is missing. */
    E_NO_PERMISSION,
    E_PAPER_OUT,
    E_COVER_OPEN,

    /** The printer cannot be reached, or reports itself offline. */
    E_OFFLINE,
    E_TIMEOUT,

    /** The connection broke while sending. Part of the receipt may have printed. */
    E_IO,
    E_UNSUPPORTED,
    E_SCANNER,
}

class BridgeException(val code: ErrorCode, message: String, cause: Throwable? = null) : Exception(message, cause)

internal fun fail(code: ErrorCode, message: String): Nothing = throw BridgeException(code, message)
