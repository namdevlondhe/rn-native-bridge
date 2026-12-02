package dev.namdev.nativebridge.printer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.os.SystemClock
import dev.namdev.nativebridge.core.BridgeException
import dev.namdev.nativebridge.core.ErrorCode
import dev.namdev.nativebridge.core.PrinterTransport
import java.io.IOException
import java.util.UUID

/**
 * Bluetooth Classic, Serial Port Profile: how most portable receipt printers connect. The device must already be
 * paired in system settings. [PrinterRegistry] checks the `BLUETOOTH_CONNECT` permission before creating this.
 */
@SuppressLint("MissingPermission")
internal class BluetoothPrinterTransport(
    private val adapter: BluetoothAdapter,
    private val address: String,
) : PrinterTransport {

    private var socket: BluetoothSocket? = null

    override val canReadStatus = true

    override fun open() {
        if (!adapter.isEnabled) throw BridgeException(ErrorCode.E_OFFLINE, "Bluetooth is off")
        val s = adapter.getRemoteDevice(address).createRfcommSocketToServiceRecord(SPP)
        try {
            s.connect()
        } catch (e: IOException) {
            runCatching { s.close() }
            throw BridgeException(
                ErrorCode.E_OFFLINE,
                "Can't connect to the Bluetooth printer. Is it on and in range?",
                e,
            )
        }
        socket = s
    }

    override fun write(bytes: ByteArray) {
        val s = socket ?: throw BridgeException(ErrorCode.E_IO, "Not connected")
        try {
            s.outputStream.write(bytes)
            s.outputStream.flush()
        } catch (e: IOException) {
            throw BridgeException(ErrorCode.E_IO, "The Bluetooth connection broke while sending", e)
        }
    }

    /** A Bluetooth socket's read has no timeout, so this polls [java.io.InputStream.available] instead of blocking. */
    override fun read(max: Int, timeoutMs: Long): ByteArray {
        val input = socket?.inputStream ?: return ByteArray(0)
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        return try {
            while (input.available() == 0) {
                if (SystemClock.uptimeMillis() >= deadline) return ByteArray(0)
                Thread.sleep(POLL_MS)
            }
            val buffer = ByteArray(minOf(max, input.available()))
            buffer.copyOf(input.read(buffer).coerceAtLeast(0))
        } catch (_: IOException) {
            ByteArray(0)
        }
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
    }

    private companion object {
        val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        const val POLL_MS = 20L
    }
}
