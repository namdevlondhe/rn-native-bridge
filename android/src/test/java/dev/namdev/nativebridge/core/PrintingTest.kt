package dev.namdev.nativebridge.core

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** A printer that records what it is sent and can be told to fail. */
private class FakeTransport(
    private val openFailure: ErrorCode? = null,
    private val writeFailure: Boolean = false,
    private val statusReplies: List<Int>? = null,
    private val active: AtomicInteger = AtomicInteger(),
    private val maxActive: AtomicInteger = AtomicInteger(),
) : PrinterTransport {
    val written = ByteArrayOutputStream()
    var opened = false
    var closed = false
    private val replies = ArrayDeque(statusReplies.orEmpty())

    override val canReadStatus = statusReplies != null

    override fun open() {
        openFailure?.let { throw BridgeException(it, "open failed") }
        opened = true
    }

    override fun write(bytes: ByteArray) {
        if (bytes.size == 3 && bytes[0].toInt() == EscPos.DLE) return // status request: answered by read()
        maxActive.accumulateAndGet(active.incrementAndGet(), ::maxOf)
        Thread.sleep(20)
        active.decrementAndGet()
        if (writeFailure) throw BridgeException(ErrorCode.E_IO, "cable pulled")
        written.write(bytes)
    }

    override fun read(max: Int, timeoutMs: Long): ByteArray =
        replies.removeFirstOrNull()?.let { byteArrayOf(it.toByte()) } ?: ByteArray(0)

    override fun close() {
        closed = true
    }
}

class StatusQueryTest {

    @Test
    fun `status bits are read as documented`() {
        assertEquals(PrinterStatus(online = true), StatusQuery.parse(0x12, 0x12, 0x12))
        assertEquals(PrinterStatus(online = false, coverOpen = true), StatusQuery.parse(0x1A, 0x16, 0x12))
        assertEquals(PrinterStatus(online = true, paperLow = true), StatusQuery.parse(0x12, 0x12, 0x1E))
        val empty = PrinterStatus(online = false, paperOut = true, paperLow = true)
        assertEquals(empty, StatusQuery.parse(0x1A, 0x32, 0x7E))
    }

    @Test
    fun `a silent printer, or one answering with junk, has unknown status and does not block printing`() {
        val silent = FakeTransport(statusReplies = emptyList())
        val junk = FakeTransport(statusReplies = listOf(0xFF))
        assertEquals(PrinterStatus.UNKNOWN, StatusQuery.query(silent, timeoutMs = 1))
        assertEquals(PrinterStatus.UNKNOWN, StatusQuery.query(junk, timeoutMs = 1))
        assertEquals(null, PrinterStatus.UNKNOWN.blocker())
    }

    @Test
    fun `the simulator answers like a real printer`() {
        val printer = SimulatedPrinter(onPaper = {}, sleep = {})
        assertEquals(PrinterStatus(online = true), StatusQuery.query(printer))
        printer.paperOut = true
        val status = StatusQuery.query(printer)
        assertTrue(status.paperOut)
        assertEquals(ErrorCode.E_PAPER_OUT, status.blocker()?.code)
        printer.paperOut = false
        printer.coverOpen = true
        assertEquals(ErrorCode.E_COVER_OPEN, StatusQuery.query(printer).blocker()?.code)
    }
}

class PrintSpoolerTest {

    private val receipt = ReceiptEncoder(32).encode(listOf(Block.Text("hello"), Block.Cut))

    @Test
    fun `a busy printer is tried again, and the job goes through`() = runTest {
        val attempts = mutableListOf<FakeTransport>()
        val result = PrintSpooler().print("p", {
            FakeTransport(openFailure = if (attempts.size < 2) ErrorCode.E_OFFLINE else null).also { attempts += it }
        }, receipt)
        assertEquals(3, attempts.size)
        assertTrue(attempts.all { it.closed })
        assertEquals(receipt.size, attempts.last().written.size())
        assertEquals(receipt.size, result.bytes)
    }

    @Test
    fun `missing permission is not retried`() = runTest {
        var attempts = 0
        val e = runCatching {
            PrintSpooler().print("p", { attempts++; FakeTransport(openFailure = ErrorCode.E_NO_PERMISSION) }, receipt)
        }.exceptionOrNull() as BridgeException
        assertEquals(ErrorCode.E_NO_PERMISSION, e.code)
        assertEquals(1, attempts)
    }

    @Test
    fun `a failure after sending started is never retried, so nothing prints twice`() = runTest {
        var attempts = 0
        val e = runCatching {
            PrintSpooler().print("p", { attempts++; FakeTransport(writeFailure = true) }, receipt)
        }.exceptionOrNull() as BridgeException
        assertEquals(ErrorCode.E_IO, e.code)
        assertEquals(1, attempts)
    }

    @Test
    fun `a printer out of paper is reported before anything is sent`() = runTest {
        val transport = FakeTransport(statusReplies = listOf(0x1A, 0x32, 0x7E))
        val statuses = mutableListOf<PrinterStatus>()
        val e = runCatching {
            PrintSpooler(onStatus = { _, s -> statuses += s }).print("p", { transport }, receipt)
        }.exceptionOrNull() as BridgeException
        assertEquals(ErrorCode.E_PAPER_OUT, e.code)
        assertEquals(0, transport.written.size())
        assertTrue(statuses.single().paperOut)
        assertTrue(transport.closed)
    }

    @Test
    fun `jobs for one printer run one at a time, other printers in parallel`() = runBlocking {
        val spooler = PrintSpooler()
        val samePrinter = AtomicInteger()
        val samePrinterMax = AtomicInteger()
        val allMax = AtomicInteger()
        val all = AtomicInteger()
        coroutineScopeJobs(spooler, "a", 4, samePrinter, samePrinterMax)
        assertEquals(1, samePrinterMax.get())

        val jobs = listOf("a", "b", "c").map { id ->
            async(kotlinx.coroutines.Dispatchers.IO) {
                spooler.print(id, { FakeTransport(active = all, maxActive = allMax) }, receipt)
            }
        }
        jobs.awaitAll()
        assertTrue("printers should overlap, max was ${allMax.get()}", allMax.get() > 1)
    }

    private suspend fun coroutineScopeJobs(
        spooler: PrintSpooler,
        id: String,
        count: Int,
        active: AtomicInteger,
        max: AtomicInteger,
    ) = kotlinx.coroutines.coroutineScope {
        (1..count).map {
            async(kotlinx.coroutines.Dispatchers.IO) {
                spooler.print(id, { FakeTransport(active = active, maxActive = max) }, receipt)
            }
        }.awaitAll()
    }

    @Test
    fun `job IDs increase and the simulator sees which job it is printing`() = runTest {
        val seen = mutableListOf<Int?>()
        val simulator = SimulatedPrinter(onPaper = { seen += PrintSpooler.currentJobId() }, sleep = {})
        val spooler = PrintSpooler()
        val first = spooler.print(PRINTER, { simulator }, receipt)
        val second = spooler.print(PRINTER, { simulator }, receipt)
        assertEquals(first.jobId + 1, second.jobId)
        assertEquals(listOf<Int?>(first.jobId, second.jobId), seen)
        assertEquals(null, PrintSpooler.currentJobId())
    }

    @Test
    fun `the simulator prints nothing without paper, and says so`() = runTest {
        val printed = mutableListOf<Paper>()
        val simulator = SimulatedPrinter(onPaper = { printed += it }, sleep = {})
        simulator.paperOut = true
        val e = runCatching { PrintSpooler().print(PRINTER, { simulator }, receipt) }
            .exceptionOrNull() as BridgeException
        assertEquals(ErrorCode.E_PAPER_OUT, e.code)
        simulator.paperOut = false
        PrintSpooler().print(PRINTER, { simulator }, receipt)
        assertEquals(listOf("hello", ""), printed.single().lines.map { it.text })
    }

    private companion object {
        const val PRINTER = "simulator"
    }
}

/** The TCP transport against a real socket on localhost: a stand-in for a network printer on port 9100. */
class TcpPrinterTransportTest {

    @Test
    fun `a receipt reaches the printer and status answers come back`() = runBlocking {
        ServerSocket(0).use { server ->
            val received = ByteArrayOutputStream()
            val printer = thread {
                server.accept().use { socket ->
                    val input = socket.getInputStream()
                    val output = socket.getOutputStream()
                    var b = input.read()
                    while (b >= 0) {
                        if (b == EscPos.DLE) {
                            input.read() // EOT
                            input.read() // n
                            output.write(0x12) // all good
                            output.flush()
                        } else {
                            received.write(b)
                        }
                        b = input.read()
                    }
                }
            }
            val receipt = ReceiptEncoder(32).encode(listOf(Block.Text("Order 1042", Align.CENTER), Block.Cut))
            val result = PrintSpooler().print("net", { TcpPrinterTransport("127.0.0.1", server.localPort) }, receipt)
            printer.join(2_000)
            assertTrue(result.status.known)
            assertEquals("Order 1042", EscPosInterpreter().read(received.toByteArray()).lines.first().text)
        }
    }

    @Test
    fun `nobody listening is E_OFFLINE, after the retries`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort } // closed again: nothing listens there
        var attempts = 0
        val e = runCatching {
            PrintSpooler(retryDelaysMs = listOf(1, 1)).print("net", {
                attempts++
                TcpPrinterTransport("127.0.0.1", port)
            }, ByteArray(1))
        }.exceptionOrNull() as BridgeException
        assertEquals(ErrorCode.E_OFFLINE, e.code)
        assertEquals(3, attempts)
    }

    @Test
    fun `read gives up quietly when the printer says nothing`() {
        ServerSocket(0).use { server ->
            val transport = TcpPrinterTransport("127.0.0.1", server.localPort)
            transport.open()
            server.accept().use {
                assertEquals(0, transport.read(1, timeoutMs = 50).size)
                assertFalse(transport.read(1, timeoutMs = 50).isNotEmpty())
            }
            transport.close()
        }
    }
}
