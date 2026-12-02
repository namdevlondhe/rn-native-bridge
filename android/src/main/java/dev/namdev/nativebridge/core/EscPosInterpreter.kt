package dev.namdev.nativebridge.core

data class PaperLine(
    val kind: Kind,
    val text: String,
    val align: Align = Align.LEFT,
    val bold: Boolean = false,
    val large: Boolean = false,
    val underline: Boolean = false,
    /** Bars as `1`/`0` modules for EAN/UPC barcodes; empty otherwise. */
    val modules: String = "",
) {
    enum class Kind(val id: String) {
        TEXT("text"),
        BARCODE("barcode"),
        QR("qr"),
        CUT("cut"),
    }
}

data class Paper(val lines: List<PaperLine>, val drawerKicks: Int)

/**
 * Reads ESC/POS bytes back into printed lines, as a printer would. The simulated printer uses it to show what a
 * receipt looks like, and tests use it to check the encoder: encode, then read back. It is strict: a command it
 * does not know is an error, not something to skip.
 */
class EscPosInterpreter {

    private var align = Align.LEFT
    private var bold = false
    private var large = false
    private var underline = false
    private var storedQr: String? = null

    private val lines = mutableListOf<PaperLine>()
    private val text = StringBuilder()
    private var lineStyle: PaperLine? = null
    private var drawerKicks = 0

    /** Reads one job. An interpreter is a printer: styles carry over between jobs until `ESC @`. */
    fun read(bytes: ByteArray): Paper {
        lines.clear()
        text.clear()
        drawerKicks = 0
        val reader = Reader(bytes)
        while (reader.hasMore()) {
            when (val b = reader.next()) {
                EscPos.LF -> flush(force = true)
                EscPos.ESC -> esc(reader)
                EscPos.GS -> gs(reader)
                EscPos.DLE -> reader.skip(2) // status request: nothing printed
                else -> {
                    if (b < SPACE) reader.unsupported("control byte 0x%02X".format(b))
                    if (text.isEmpty()) lineStyle = currentStyle()
                    text.append(b.toChar())
                }
            }
        }
        flush(force = false)
        return Paper(lines.toList(), drawerKicks)
    }

    private fun esc(reader: Reader) {
        when (val cmd = reader.next().toChar()) {
            '@' -> reset()
            'a' -> align = Align.entries[reader.next().coerceIn(0, Align.entries.size - 1)]
            'E' -> bold = reader.next() and 1 == 1
            '-' -> underline = reader.next() != 0
            'd' -> {
                flush(force = false)
                repeat(reader.next()) { lines += currentStyle() }
            }
            'p' -> {
                reader.skip(DRAWER_PARAMS)
                drawerKicks++
            }
            else -> reader.unsupported("ESC $cmd")
        }
    }

    private fun gs(reader: Reader) {
        when (val cmd = reader.next().toChar()) {
            '!' -> large = reader.next() and DOUBLE_SIZE != 0
            'h', 'w', 'H' -> reader.skip(1)
            'V' -> {
                if (reader.next() >= CUT_WITH_FEED) reader.skip(1)
                emit(PaperLine(PaperLine.Kind.CUT, ""))
            }
            'k' -> emit(barcode(reader))
            '(' -> {
                if (reader.next().toChar() != 'k') reader.unsupported("GS ( other than k")
                qrFunction(reader)?.let(::emit)
            }
            else -> reader.unsupported("GS $cmd")
        }
    }

    private fun emit(line: PaperLine) {
        flush(force = false)
        lines += line
    }

    /** Ends the current text line. An empty line is kept only when the printer was told to feed one. */
    private fun flush(force: Boolean) {
        if (text.isEmpty() && !force) return
        lines += (lineStyle ?: currentStyle()).copy(text = text.toString())
        text.clear()
        lineStyle = null
    }

    private fun currentStyle() = PaperLine(PaperLine.Kind.TEXT, "", align, bold, large, underline)

    private fun reset() {
        align = Align.LEFT
        bold = false
        large = false
        underline = false
    }

    private fun barcode(reader: Reader): PaperLine {
        val id = reader.next()
        val type = BarcodeType.entries.firstOrNull { EscPos.barcodeId(it) == id }
            ?: reader.unsupported("barcode type $id")
        val length = reader.next()
        var data = String(ByteArray(length) { reader.next().toByte() }, Charsets.US_ASCII)
        if (type == BarcodeType.CODE128) data = data.removePrefix("{B")
        return PaperLine(PaperLine.Kind.BARCODE, data, align, modules = Ean.modules(type, data))
    }

    private fun qrFunction(reader: Reader): PaperLine? {
        val length = reader.next() or (reader.next() shl Byte.SIZE_BITS)
        val body = ByteArray(length) { reader.next().toByte() }
        if (body.size < 2 || body[0].toInt() != QR_SYMBOL) reader.unsupported("2D symbol other than QR")
        return when (body[1].toInt()) {
            QR_STORE -> {
                storedQr = String(body, QR_STORE_HEADER, body.size - QR_STORE_HEADER, Charsets.UTF_8)
                null
            }
            QR_PRINT -> PaperLine(PaperLine.Kind.QR, storedQr.orEmpty(), align)
            else -> null // model, size, error correction: no effect on what we show
        }
    }

    private class Reader(private val bytes: ByteArray) {
        private var pos = 0
        fun hasMore() = pos < bytes.size
        fun next(): Int {
            require(pos < bytes.size) { "Command cut short at the end of the data" }
            return bytes[pos++].toInt() and BYTE_MASK
        }
        fun skip(count: Int) = repeat(count) { next() }
        fun unsupported(what: String): Nothing =
            throw IllegalArgumentException("Unsupported ESC/POS command $what at byte ${pos - 1}")
    }

    private companion object {
        const val SPACE = 0x20
        const val BYTE_MASK = 0xFF
        const val DOUBLE_SIZE = 0x11
        const val DRAWER_PARAMS = 3
        const val CUT_WITH_FEED = 65
        const val QR_SYMBOL = 49
        const val QR_STORE = 80
        const val QR_PRINT = 81
        const val QR_STORE_HEADER = 3
    }
}

/** EAN-13, EAN-8 and UPC-A bar patterns, so a simulated receipt can draw real, scannable bars. */
object Ean {
    private val L = listOf(
        "0001101", "0011001", "0010011", "0111101", "0100011",
        "0110001", "0101111", "0111011", "0110111", "0001011",
    )
    private val R = L.map { code -> code.map { if (it == '0') '1' else '0' }.joinToString("") }
    private val G = R.map { it.reversed() }

    /** Which left-half digits of an EAN-13 use the G set, chosen by the first digit (which has no bars). */
    private val parity = listOf(
        "LLLLLL", "LLGLGG", "LLGGLG", "LLGGGL", "LGLLGG",
        "LGGLLG", "LGGGLL", "LGLGLG", "LGLGGL", "LGGLGL",
    )

    /** Digits per half of an EAN-13 (the first digit is encoded in the left half's parity). */
    private const val HALF = 6
    private const val GUARD = "101"
    private const val CENTER = "01010"

    fun modules(type: BarcodeType, data: String): String = when (type) {
        BarcodeType.EAN13 -> ean13(data)
        BarcodeType.UPCA -> ean13("0$data")
        BarcodeType.EAN8 -> ean8(data)
        BarcodeType.CODE128 -> ""
    }

    fun ean13(code: String): String {
        require(code.length == SymbologyDetector.EAN13_LENGTH && code.all(Char::isDigit))
        val digits = code.map { it - '0' }
        val sets = parity[digits[0]]
        val left = (1..HALF).joinToString("") { i -> if (sets[i - 1] == 'L') L[digits[i]] else G[digits[i]] }
        val right = (HALF + 1..2 * HALF).joinToString("") { R[digits[it]] }
        return GUARD + left + CENTER + right + GUARD
    }

    fun ean8(code: String): String {
        require(code.length == SymbologyDetector.EAN8_LENGTH && code.all(Char::isDigit))
        val digits = code.map { it - '0' }
        val half = SymbologyDetector.EAN8_LENGTH / 2
        return GUARD + (0 until half).joinToString("") { L[digits[it]] } + CENTER +
            (half until 2 * half).joinToString("") { R[digits[it]] } + GUARD
    }
}
