package dev.namdev.nativebridge.printer

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import dev.namdev.nativebridge.core.BridgeException
import dev.namdev.nativebridge.core.ErrorCode
import dev.namdev.nativebridge.core.PrinterTransport

/** The interface and endpoints of a USB device that make it usable as a printer. */
internal class UsbPrinterPort(
    val device: UsbDevice,
    val usbInterface: UsbInterface,
    val output: UsbEndpoint,
    val input: UsbEndpoint?,
) {
    companion object {
        /** A printer-class interface with a bulk OUT endpoint, or null. Status needs a bulk IN endpoint too. */
        fun find(device: UsbDevice): UsbPrinterPort? = (0 until device.interfaceCount)
            .map(device::getInterface)
            .filter { it.interfaceClass == UsbConstants.USB_CLASS_PRINTER }
            .firstNotNullOfOrNull { intf -> port(device, intf) }

        private fun port(device: UsbDevice, intf: UsbInterface): UsbPrinterPort? {
            val bulk = (0 until intf.endpointCount).map(intf::getEndpoint)
                .filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
            val out = bulk.firstOrNull { it.direction == UsbConstants.USB_DIR_OUT } ?: return null
            return UsbPrinterPort(device, intf, out, bulk.firstOrNull { it.direction == UsbConstants.USB_DIR_IN })
        }
    }
}

/** USB host mode, printer class. Data goes out in bulk transfers of at most [CHUNK] bytes. */
internal class UsbPrinterTransport(private val usb: UsbManager, private val port: UsbPrinterPort) : PrinterTransport {

    private var connection: UsbDeviceConnection? = null

    override val canReadStatus get() = port.input != null

    override fun open() {
        if (!usb.hasPermission(port.device)) {
            val name = port.device.productName ?: "the USB printer"
            throw BridgeException(ErrorCode.E_NO_PERMISSION, "Allow access to $name first")
        }
        val c = usb.openDevice(port.device)
            ?: throw BridgeException(ErrorCode.E_OFFLINE, "The USB printer was unplugged")
        if (!c.claimInterface(port.usbInterface, true)) {
            c.close()
            throw BridgeException(ErrorCode.E_OFFLINE, "Another app is using the USB printer")
        }
        connection = c
    }

    override fun write(bytes: ByteArray) {
        val c = connection ?: throw BridgeException(ErrorCode.E_IO, "Not connected")
        var offset = 0
        while (offset < bytes.size) {
            val length = minOf(CHUNK, bytes.size - offset)
            val sent = c.bulkTransfer(port.output, bytes, offset, length, TIMEOUT_MS)
            if (sent <= 0) {
                throw BridgeException(ErrorCode.E_IO, "USB transfer failed after $offset of ${bytes.size} bytes")
            }
            offset += sent
        }
    }

    override fun read(max: Int, timeoutMs: Long): ByteArray {
        val c = connection ?: return ByteArray(0)
        val input = port.input ?: return ByteArray(0)
        val buffer = ByteArray(maxOf(max, input.maxPacketSize))
        val count = c.bulkTransfer(input, buffer, buffer.size, timeoutMs.toInt())
        return if (count <= 0) ByteArray(0) else buffer.copyOf(minOf(count, max))
    }

    override fun close() {
        connection?.let {
            it.releaseInterface(port.usbInterface)
            it.close()
        }
        connection = null
    }

    private companion object {
        const val CHUNK = 4096
        const val TIMEOUT_MS = 5_000
    }
}
