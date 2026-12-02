package dev.namdev.nativebridge.core

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * A network printer on raw TCP, usually port 9100 ("JetDirect"). Most such printers take one connection at a
 * time, so a busy printer refuses: that is [ErrorCode.E_OFFLINE], which the spooler may retry because nothing
 * was printed yet.
 */
class TcpPrinterTransport(
    private val host: String,
    private val port: Int,
    private val connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
    private val writeTimeoutMs: Int = WRITE_TIMEOUT_MS,
) : PrinterTransport {

    private var socket: Socket? = null

    override val canReadStatus = true

    override fun open() {
        val s = Socket()
        try {
            s.connect(InetSocketAddress(host, port), connectTimeoutMs)
            s.soTimeout = writeTimeoutMs
            s.tcpNoDelay = true
        } catch (e: SocketTimeoutException) {
            s.close()
            throw BridgeException(ErrorCode.E_TIMEOUT, "No answer from $host:$port", e)
        } catch (e: IOException) {
            s.close()
            throw BridgeException(ErrorCode.E_OFFLINE, "Can't connect to $host:$port (${e.message})", e)
        }
        socket = s
    }

    override fun write(bytes: ByteArray) {
        val s = socket ?: fail(ErrorCode.E_IO, "Not connected")
        try {
            s.getOutputStream().apply {
                write(bytes)
                flush()
            }
        } catch (e: IOException) {
            throw BridgeException(ErrorCode.E_IO, "Connection to $host:$port broke while sending", e)
        }
    }

    override fun read(max: Int, timeoutMs: Long): ByteArray {
        val s = socket ?: return ByteArray(0)
        val buffer = ByteArray(max)
        return try {
            s.soTimeout = timeoutMs.toInt().coerceAtLeast(1)
            val count = s.getInputStream().read(buffer)
            if (count <= 0) ByteArray(0) else buffer.copyOf(count)
        } catch (_: SocketTimeoutException) {
            ByteArray(0)
        } catch (_: IOException) {
            ByteArray(0)
        } finally {
            s.soTimeout = writeTimeoutMs
        }
    }

    override fun close() {
        socket?.close()
        socket = null
    }

    companion object {
        const val DEFAULT_PORT = 9100
        const val CONNECT_TIMEOUT_MS = 3_000
        const val WRITE_TIMEOUT_MS = 10_000
    }
}
