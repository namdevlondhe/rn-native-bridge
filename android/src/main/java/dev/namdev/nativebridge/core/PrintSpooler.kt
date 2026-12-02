package dev.namdev.nativebridge.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class PrintJobResult(val jobId: Int, val bytes: Int, val durationMs: Long, val status: PrinterStatus)

/**
 * Sends jobs to printers, one at a time per printer: two receipts sent together come out one after the other,
 * not interleaved. Different printers work in parallel.
 *
 * Retries are safe by construction: only [PrinterTransport.open] is retried. Once a byte may have reached the
 * printer, a failure is reported instead, because retrying could print the receipt twice.
 */
class PrintSpooler(
    private val retryDelaysMs: List<Long> = listOf(RETRY_FIRST_MS, RETRY_SECOND_MS),
    private val clock: () -> Long = System::currentTimeMillis,
    private val onStatus: (printerId: String, PrinterStatus) -> Unit = { _, _ -> },
) {
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val jobIds = AtomicInteger(0)

    /** Runs [work] with the printer to itself and a fresh, open connection. */
    suspend fun <T> withPrinter(
        printerId: String,
        transport: () -> PrinterTransport,
        work: (PrinterTransport) -> T,
    ): T =
        locks.getOrPut(printerId) { Mutex() }.withLock {
            val connection = openWithRetry(transport)
            connection.use(work)
        }

    suspend fun print(printerId: String, transport: () -> PrinterTransport, payload: ByteArray): PrintJobResult {
        val jobId = jobIds.incrementAndGet()
        return withPrinter(printerId, transport) { connection ->
            val start = clock()
            val status = StatusQuery.query(connection)
            onStatus(printerId, status)
            status.blocker()?.let { throw it }
            currentJob.set(jobId)
            try {
                connection.write(payload)
            } finally {
                currentJob.remove()
            }
            PrintJobResult(jobId, payload.size, clock() - start, status)
        }
    }

    suspend fun status(printerId: String, transport: () -> PrinterTransport): PrinterStatus =
        withPrinter(printerId, transport) { StatusQuery.query(it) }.also { onStatus(printerId, it) }

    private suspend fun openWithRetry(factory: () -> PrinterTransport): PrinterTransport {
        var attempt = 0
        while (true) {
            val transport = factory()
            try {
                transport.open()
                return transport
            } catch (e: BridgeException) {
                transport.close()
                val wait = retryDelaysMs.getOrNull(attempt++)
                if (wait == null || e.code !in RETRYABLE) throw e
                delay(wait)
            }
        }
    }

    companion object {
        private val currentJob = ThreadLocal<Int>()

        /** The job being written on this thread, for transports that report per job (the simulator). */
        fun currentJobId(): Int? = currentJob.get()

        private val RETRYABLE = setOf(ErrorCode.E_OFFLINE, ErrorCode.E_TIMEOUT)
        private const val RETRY_FIRST_MS = 300L
        private const val RETRY_SECOND_MS = 900L
    }
}
