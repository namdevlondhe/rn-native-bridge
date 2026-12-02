package dev.namdev.nativebridge.core

import java.io.ByteArrayOutputStream
import java.text.Normalizer

/** The ESC/POS commands this library sends. Every printer that claims ESC/POS support understands these. */
@Suppress("MagicNumber")
object EscPos {
    const val ESC = 0x1B
    const val GS = 0x1D
    const val DLE = 0x10
    const val LF = 0x0A

    val INIT = bytes(ESC, '@'.code)

    fun align(align: Align) = bytes(ESC, 'a'.code, align.ordinal)
    fun bold(on: Boolean) = bytes(ESC, 'E'.code, if (on) 1 else 0)
    fun underline(on: Boolean) = bytes(ESC, '-'.code, if (on) 1 else 0)

    /** Double width and height, or normal. */
    fun large(on: Boolean) = bytes(GS, '!'.code, if (on) 0x11 else 0x00)

    fun feed(lines: Int) = bytes(ESC, 'd'.code, lines)

    /** Feed to the cutter and make a partial cut (function B, `GS V 66 n`). */
    fun cut() = bytes(GS, 'V'.code, 66, 3)

    /** Pulse drawer pin 2 for 50 ms on, 500 ms off (units of 2 ms). */
    fun drawerPulse() = bytes(ESC, 'p'.code, 0, 25, 250)

    /** `DLE EOT n`: 1 printer, 2 offline cause, 4 paper roll sensor. The printer answers with one byte. */
    fun statusRequest(n: Int) = bytes(DLE, 0x04, n)

    /** Height in dots, module width 2, human-readable digits below the bars. */
    fun barcodeSetup() = bytes(GS, 'h'.code, 80) + bytes(GS, 'w'.code, 2) + bytes(GS, 'H'.code, 2)

    /** `GS k m n data` (function B). Code 128 data starts with `{B` to select code set B. */
    fun barcode(type: BarcodeType, data: String): ByteArray {
        val payload = (if (type == BarcodeType.CODE128) "{B$data" else data).toByteArray(Charsets.US_ASCII)
        return bytes(GS, 'k'.code, barcodeId(type), payload.size) + payload
    }

    fun barcodeId(type: BarcodeType) = when (type) {
        BarcodeType.UPCA -> 65
        BarcodeType.EAN13 -> 67
        BarcodeType.EAN8 -> 68
        BarcodeType.CODE128 -> 73
    }

    /** QR model 2, module size 6, error correction M: store the data, then print it (`GS ( k`). */
    fun qr(data: String): ByteArray {
        val payload = data.toByteArray(Charsets.UTF_8)
        val stored = payload.size + 3
        return qrFunction(65, 50, 0) + // model 2
            qrFunction(67, 6) + // module size
            qrFunction(69, 49) + // error correction M
            bytes(GS, '('.code, 'k'.code, stored and 0xFF, stored shr 8, 49, 80, 48) + payload +
            qrFunction(81, 48) // print
    }

    private fun qrFunction(fn: Int, vararg params: Int): ByteArray {
        val length = params.size + 2
        return bytes(GS, '('.code, 'k'.code, length and 0xFF, length shr 8, 49, fn, *params)
    }

    fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}

/**
 * Receipt printers start in code page 437, which has ASCII but not much else. Text is turned into plain ASCII:
 * accents are dropped (`café` → `cafe`), common symbols are spelled out (`€` → `EUR`), and anything else
 * becomes `?`.
 * Layout works on the result, so column widths stay right.
 */
object PrinterText {
    private val replacements = mapOf(
        '€' to "EUR",
        '£' to "GBP",
        '₹' to "Rs.",
        '¥' to "JPY",
        '“' to "\"",
        '”' to "\"",
        '‘' to "'",
        '’' to "'",
        '–' to "-",
        '—' to "-",
        '…' to "...",
        '×' to "x",
        '•' to "*",
        ' ' to " ",
        '\t' to " ",
        'ß' to "ss",
        'æ' to "ae",
        'ø' to "o",
    )

    fun toAscii(text: String): String = buildString {
        for (char in text) {
            when {
                char == '\n' || char.code in PRINTABLE -> append(char)
                char in replacements -> append(replacements.getValue(char))
                else -> {
                    val stripped = Normalizer.normalize(char.toString(), Normalizer.Form.NFD)
                        .filter { it.code in PRINTABLE }
                    append(stripped.ifEmpty { "?" })
                }
            }
        }
    }

    private val PRINTABLE = 0x20..0x7E
}

/** Lays out [Block]s for a paper [columns] characters wide and writes the ESC/POS bytes. */
class ReceiptEncoder(private val columns: Int) {

    init {
        require(columns in MIN_COLUMNS..MAX_COLUMNS) { "columns must be $MIN_COLUMNS..$MAX_COLUMNS" }
    }

    fun encode(blocks: List<Block>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(EscPos.INIT)
        blocks.forEach { out.write(encode(it)) }
        return out.toByteArray()
    }

    private fun encode(block: Block): ByteArray {
        val out = ByteArrayOutputStream()
        when (block) {
            is Block.Text -> out.text(block)
            is Block.Row -> {
                if (block.bold) out.write(EscPos.bold(true))
                Layout.row(PrinterText.toAscii(block.left), PrinterText.toAscii(block.right), columns)
                    .forEach { out.line(it) }
                if (block.bold) out.write(EscPos.bold(false))
            }
            is Block.Divider -> out.line(block.char.toString().repeat(columns))
            is Block.Feed -> out.write(EscPos.feed(block.lines))
            is Block.Barcode -> {
                out.write(EscPos.align(block.align))
                out.write(EscPos.barcodeSetup())
                out.write(EscPos.barcode(block.type, block.data))
                out.write(EscPos.align(Align.LEFT))
            }
            is Block.Qr -> {
                out.write(EscPos.align(block.align))
                out.write(EscPos.qr(block.data))
                out.write(EscPos.align(Align.LEFT))
            }
            Block.Cut -> out.write(EscPos.cut())
            Block.Drawer -> out.write(EscPos.drawerPulse())
        }
        return out.toByteArray()
    }

    /** Sets the style, writes the wrapped lines, and resets the style so the next block starts plain. */
    private fun ByteArrayOutputStream.text(block: Block.Text) {
        write(EscPos.align(block.align))
        if (block.bold) write(EscPos.bold(true))
        if (block.underline) write(EscPos.underline(true))
        if (block.large) write(EscPos.large(true))
        val width = if (block.large) columns / 2 else columns
        Layout.wrap(PrinterText.toAscii(block.text), width).forEach { line(it) }
        write(EscPos.large(false))
        write(EscPos.underline(false))
        write(EscPos.bold(false))
        write(EscPos.align(Align.LEFT))
    }

    private fun ByteArrayOutputStream.line(text: String) {
        write(text.toByteArray(Charsets.US_ASCII))
        write(EscPos.LF)
    }

    companion object {
        const val MIN_COLUMNS = 16
        const val MAX_COLUMNS = 64
    }
}

/** Fixed-width text layout. Works on ASCII, so one character is one column. */
object Layout {

    /** Word wrap to [width]; words longer than a line are split; explicit newlines are kept. */
    fun wrap(text: String, width: Int): List<String> = text.split('\n').flatMap { paragraph ->
        val lines = mutableListOf<String>()
        var line = StringBuilder()
        for (word in paragraph.split(' ').filter { it.isNotEmpty() }) {
            var rest = word
            while (rest.isNotEmpty()) {
                val gap = if (line.isEmpty()) 0 else 1
                when {
                    line.length + gap + rest.length <= width -> {
                        if (gap == 1) line.append(' ')
                        line.append(rest)
                        rest = ""
                    }
                    line.isEmpty() -> {
                        lines += rest.take(width)
                        rest = rest.drop(width)
                    }
                    else -> {
                        lines += line.toString()
                        line = StringBuilder()
                    }
                }
            }
        }
        if (line.isNotEmpty() || lines.isEmpty()) lines += line.toString()
        lines
    }

    /**
     * The left text wraps in the space the right text leaves; the right text sits on the first line. If the right
     * text is so long that little room is left, the left text gets whole lines and the right text its own line.
     */
    fun row(left: String, right: String, columns: Int): List<String> {
        val amount = right.trim()
        val leftWidth = columns - amount.length - 1
        if (leftWidth < MIN_LEFT_WIDTH) {
            return wrap(left, columns) + wrap(amount, columns).map { it.padStart(columns) }
        }
        val leftLines = wrap(left, leftWidth)
        return leftLines.mapIndexed { i, line -> if (i == 0) line.padEnd(leftWidth) + " " + amount else line }
    }

    private const val MIN_LEFT_WIDTH = 8
}
