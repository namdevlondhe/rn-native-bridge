package dev.namdev.nativebridge.core

enum class Align(val id: String) {
    LEFT("left"),
    CENTER("center"),
    RIGHT("right"),
}

enum class BarcodeType(val id: String) {
    EAN13("ean13"),
    EAN8("ean8"),
    UPCA("upca"),
    CODE128("code128"),
}

/** What a receipt is made of. JavaScript sends these as flat maps; [ReceiptParser] turns them into blocks. */
sealed interface Block {
    data class Text(
        val text: String,
        val align: Align = Align.LEFT,
        val bold: Boolean = false,
        val large: Boolean = false,
        val underline: Boolean = false,
    ) : Block

    /** A label on the left and an amount on the right, like `Coffee ........ 3.50`. */
    data class Row(val left: String, val right: String, val bold: Boolean = false) : Block

    data class Divider(val char: Char = '-') : Block
    data class Feed(val lines: Int) : Block
    data class Barcode(val data: String, val type: BarcodeType, val align: Align = Align.CENTER) : Block
    data class Qr(val data: String, val align: Align = Align.CENTER) : Block
    data object Cut : Block
    data object Drawer : Block
}

/**
 * Checks receipt blocks from JavaScript before anything reaches a printer. A printer given a bad barcode prints
 * garbage or nothing, and it cannot say why, so every problem is reported here with the block's position.
 */
object ReceiptParser {

    const val MAX_BLOCKS = 500
    const val MAX_FEED = 20
    const val MAX_QR_LENGTH = 700
    const val MAX_CODE128_LENGTH = 40

    fun parse(maps: List<Map<String, Any?>>): List<Block> {
        if (maps.isEmpty()) fail(ErrorCode.E_BAD_RECEIPT, "The receipt is empty")
        if (maps.size > MAX_BLOCKS) fail(ErrorCode.E_BAD_RECEIPT, "A receipt has at most $MAX_BLOCKS blocks")
        return maps.mapIndexed { index, map ->
            val kind = map["kind"] as? String
            try {
                block(kind, map)
            } catch (e: IllegalArgumentException) {
                fail(ErrorCode.E_BAD_RECEIPT, "Block ${index + 1} (${kind ?: "no kind"}): ${e.message}")
            }
        }
    }

    private fun block(kind: String?, map: Map<String, Any?>): Block = when (kind) {
        "text" -> Block.Text(
            text = map.string("text"),
            align = map.align(Align.LEFT),
            bold = map.flag("bold"),
            large = map.flag("large"),
            underline = map.flag("underline"),
        )
        "row" -> Block.Row(map.string("text"), map.string("right"), map.flag("bold"))
        "divider" -> Block.Divider(divider(map["char"] as? String))
        "feed" -> {
            val lines = map.int("lines", default = 1)
            require(lines in 1..MAX_FEED) { "lines must be 1..$MAX_FEED" }
            Block.Feed(lines)
        }
        "barcode" -> barcode(map)
        "qr" -> {
            val text = map.string("text")
            require(text.length in 1..MAX_QR_LENGTH) { "QR text must be 1..$MAX_QR_LENGTH chars" }
            Block.Qr(text, map.align(Align.CENTER))
        }
        "cut" -> Block.Cut
        "drawer" -> Block.Drawer
        else -> throw IllegalArgumentException("unknown kind")
    }

    private fun barcode(map: Map<String, Any?>): Block.Barcode {
        val data = map.string("text")
        val typeId = (map["symbology"] as? String) ?: BarcodeType.EAN13.id
        val type = BarcodeType.entries.firstOrNull { it.id == typeId }
            ?: throw IllegalArgumentException("unsupported symbology '$typeId'")
        val length = when (type) {
            BarcodeType.EAN13 -> SymbologyDetector.EAN13_LENGTH
            BarcodeType.EAN8 -> SymbologyDetector.EAN8_LENGTH
            BarcodeType.UPCA -> SymbologyDetector.UPCA_LENGTH
            BarcodeType.CODE128 -> null
        }
        if (length != null) {
            require(data.length == length && data.all { it in '0'..'9' }) { "${type.id} needs $length digits" }
            require(Gs1.isValid(data)) { "check digit of $data is wrong" }
        } else {
            require(data.length in 1..MAX_CODE128_LENGTH) { "code128 needs 1..$MAX_CODE128_LENGTH characters" }
            require(data.all { it.code in PRINTABLE_ASCII }) { "code128 here takes printable ASCII only" }
        }
        return Block.Barcode(data, type, map.align(Align.CENTER))
    }

    private fun divider(char: String?): Char {
        if (char == null) return '-'
        require(char.length == 1 && char[0].code in PRINTABLE_ASCII) { "divider char must be one ASCII character" }
        return char[0]
    }

    private fun Map<String, Any?>.string(key: String): String =
        requireNotNull(this[key] as? String) { "'$key' is required" }

    private fun Map<String, Any?>.flag(key: String): Boolean = this[key] as? Boolean ?: false

    /** JavaScript numbers arrive as doubles. */
    private fun Map<String, Any?>.int(key: String, default: Int): Int {
        val value = this[key] as? Number ?: return default
        require(value.toDouble() == Math.floor(value.toDouble())) { "'$key' must be a whole number" }
        return value.toInt()
    }

    private fun Map<String, Any?>.align(default: Align): Align {
        val id = this["align"] as? String ?: return default
        return Align.entries.firstOrNull { it.id == id } ?: throw IllegalArgumentException("unknown align '$id'")
    }

    private val PRINTABLE_ASCII = 0x20..0x7E
}
