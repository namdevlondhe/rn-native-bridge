package dev.namdev.nativebridge.core

/**
 * A printer in memory, so the library works on any phone or emulator. It receives the same bytes as a real
 * printer, answers `DLE EOT` status requests the same way, and reads each job back with [EscPosInterpreter]:
 * a receipt that shows up correctly here was encoded correctly.
 *
 * Like a real printer that has run out of paper, it accepts data but prints nothing.
 */
class SimulatedPrinter(
    private val onPaper: (Paper) -> Unit,
    private val msPerLine: Long = MS_PER_LINE,
    private val sleep: (Long) -> Unit = Thread::sleep,
) : PrinterTransport {

    @Volatile var paperOut = false

    @Volatile var coverOpen = false

    private val replies = ArrayDeque<Byte>()

    override val canReadStatus = true

    override fun open() = Unit

    @Suppress("MagicNumber")
    override fun write(bytes: ByteArray) {
        if (bytes.size == 3 && bytes[0].toInt() == EscPos.DLE && bytes[1].toInt() == 0x04) {
            synchronized(replies) { replies.addLast(status(bytes[2].toInt())) }
            return
        }
        if (paperOut || coverOpen) return
        val paper = EscPosInterpreter().read(bytes)
        sleep(msPerLine * paper.lines.size)
        onPaper(paper)
    }

    override fun read(max: Int, timeoutMs: Long): ByteArray = synchronized(replies) {
        val count = minOf(max, replies.size)
        ByteArray(count) { replies.removeFirst() }
    }

    override fun close() = synchronized(replies) { replies.clear() }

    /** Answers in the documented bit layout, so [StatusQuery] is exercised for real. */
    @Suppress("MagicNumber")
    private fun status(n: Int): Byte {
        var b = 0x12
        when (n) {
            1 -> if (paperOut || coverOpen) b = b or 0x08
            2 -> {
                if (coverOpen) b = b or 0x04
                if (paperOut) b = b or 0x20
            }
            4 -> if (paperOut) b = b or 0x60 or 0x0C
        }
        return b.toByte()
    }

    private companion object {
        const val MS_PER_LINE = 25L
    }
}
