package dev.namdev.nativebridge.printer

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import dev.namdev.nativebridge.core.BridgeException
import dev.namdev.nativebridge.core.ErrorCode
import dev.namdev.nativebridge.core.PrinterInfo
import dev.namdev.nativebridge.core.PrinterKind
import dev.namdev.nativebridge.core.PrinterTransport
import dev.namdev.nativebridge.core.SimulatedPrinter
import dev.namdev.nativebridge.core.TcpPrinterTransport
import java.util.concurrent.ConcurrentHashMap

/**
 * Every printer the app can use right now, with a stable ID for each:
 * `simulator`, `network:<host>:<port>`, `usb:<vendor>:<product>:<device name>`, `bt:<MAC address>`.
 * USB and Bluetooth printers are looked up again on each call, so unplugged ones disappear.
 */
internal class PrinterRegistry(private val context: Context, val simulator: SimulatedPrinter) {

    private val network = ConcurrentHashMap<String, PrinterInfo>()
    private val usb get() = context.getSystemService(UsbManager::class.java)
    private val bluetooth get() = context.getSystemService(BluetoothManager::class.java)?.adapter

    fun list(): List<PrinterInfo> =
        listOf(SIMULATOR) + network.values.sortedBy { it.name } + usbPrinters() + bluetoothPrinters()

    fun find(id: String): PrinterInfo = list().firstOrNull { it.id == id }
        ?: throw BridgeException(
            ErrorCode.E_UNKNOWN_PRINTER,
            "No printer with ID '$id'. It may be unplugged or unpaired.",
        )

    fun addNetwork(host: String, port: Int, columns: Int): PrinterInfo {
        require(host.isNotBlank() && port in 1..MAX_PORT)
        val address = "$host:$port"
        val info = PrinterInfo("network:$address", "Network printer $host", PrinterKind.NETWORK, address, columns)
        network[info.id] = info
        return info
    }

    /** A new, unopened connection for one job. The simulator is shared: it is one printer. */
    fun transport(info: PrinterInfo): PrinterTransport = when (info.kind) {
        PrinterKind.SIMULATOR -> simulator
        PrinterKind.NETWORK ->
            TcpPrinterTransport(info.address.substringBeforeLast(':'), info.address.substringAfterLast(':').toInt())
        PrinterKind.USB -> {
            val port = usbPorts()[info.id]
                ?: throw BridgeException(ErrorCode.E_UNKNOWN_PRINTER, "The USB printer was unplugged")
            UsbPrinterTransport(requireNotNull(usb), port)
        }
        PrinterKind.BLUETOOTH -> {
            if (!hasBluetoothPermission()) {
                throw BridgeException(ErrorCode.E_NO_PERMISSION, "Allow nearby devices (Bluetooth) first")
            }
            val adapter = bluetooth ?: throw BridgeException(ErrorCode.E_UNSUPPORTED, "This device has no Bluetooth")
            BluetoothPrinterTransport(adapter, info.address)
        }
    }

    /** Asks the user (once per device and app run) to allow the app to use a USB printer. */
    fun requestUsbPermission(id: String, onResult: (Boolean) -> Unit) {
        val manager = usb ?: throw BridgeException(ErrorCode.E_UNSUPPORTED, "This device has no USB host support")
        val device = usbPorts()[id]?.device
            ?: throw BridgeException(ErrorCode.E_UNKNOWN_PRINTER, "The USB printer was unplugged")
        if (manager.hasPermission(device)) return onResult(true)
        val action = "${context.packageName}.USB_PRINTER_PERMISSION"
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                context.unregisterReceiver(this)
                onResult(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        // Mutable because the system adds the result extras; explicit (package set) so no other app receives it.
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val intent = PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName), flags)
        manager.requestPermission(device, intent)
    }

    private fun usbPorts(): Map<String, UsbPrinterPort> = usb?.deviceList?.values.orEmpty()
        .mapNotNull(UsbPrinterPort::find)
        .associateBy { usbId(it.device) }

    private fun usbPrinters(): List<PrinterInfo> {
        val manager = usb ?: return emptyList()
        return usbPorts().map { (id, port) ->
            PrinterInfo(
                id = id,
                name = port.device.productName ?: "USB printer",
                kind = PrinterKind.USB,
                address = port.device.deviceName,
                columns = DEFAULT_COLUMNS,
                needsPermission = !manager.hasPermission(port.device),
            )
        }
    }

    @SuppressLint("MissingPermission") // checked by hasBluetoothPermission()
    private fun bluetoothPrinters(): List<PrinterInfo> {
        val adapter = bluetooth ?: return emptyList()
        if (!hasBluetoothPermission() || !adapter.isEnabled) return emptyList()
        return adapter.bondedDevices.orEmpty()
            .filter { it.bluetoothClass?.majorDeviceClass in PRINTER_CLASSES }
            .map {
                val name = it.name ?: "Bluetooth printer"
                PrinterInfo("bt:${it.address}", name, PrinterKind.BLUETOOTH, it.address, PORTABLE_COLUMNS)
            }
    }

    private fun hasBluetoothPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
        PackageManager.PERMISSION_GRANTED

    private fun usbId(device: UsbDevice) = "usb:${device.vendorId}:${device.productId}:${device.deviceName}"

    companion object {
        const val SIMULATOR_ID = "simulator"
        const val DEFAULT_COLUMNS = 48
        const val PORTABLE_COLUMNS = 32
        private const val MAX_PORT = 65_535

        val SIMULATOR =
            PrinterInfo(SIMULATOR_ID, "Simulated printer (80 mm)", PrinterKind.SIMULATOR, "in app", DEFAULT_COLUMNS)

        /** Most portable printers say "imaging"; some cheap ones say nothing. */
        private val PRINTER_CLASSES =
            setOf(BluetoothClass.Device.Major.IMAGING, BluetoothClass.Device.Major.UNCATEGORIZED)

        fun hasUsbHost(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)
        fun hasBluetooth(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)
    }
}
