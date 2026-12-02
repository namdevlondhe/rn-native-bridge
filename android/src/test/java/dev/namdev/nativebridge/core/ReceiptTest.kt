package dev.namdev.nativebridge.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptParserTest {

    private fun error(vararg blocks: Map<String, Any?>): String {
        val e = runCatching { ReceiptParser.parse(blocks.toList()) }.exceptionOrNull() as BridgeException
        assertEquals(ErrorCode.E_BAD_RECEIPT, e.code)
        return e.message!!
    }

    @Test
    fun `flat JavaScript records become blocks`() {
        val blocks = ReceiptParser.parse(
            listOf(
                mapOf("kind" to "text", "text" to "Corner Shop", "align" to "center", "bold" to true, "large" to true),
                mapOf("kind" to "row", "text" to "Coffee", "right" to "3.50"),
                mapOf("kind" to "divider", "char" to "="),
                mapOf("kind" to "feed", "lines" to 2.0),
                mapOf("kind" to "barcode", "text" to "4006381333931"),
                mapOf("kind" to "barcode", "text" to "R-1042", "symbology" to "code128", "align" to "left"),
                mapOf("kind" to "qr", "text" to "https://example.com/r/1042"),
                mapOf("kind" to "cut"),
                mapOf("kind" to "drawer"),
            ),
        )
        assertEquals(
            listOf(
                Block.Text("Corner Shop", Align.CENTER, bold = true, large = true),
                Block.Row("Coffee", "3.50"),
                Block.Divider('='),
                Block.Feed(2),
                Block.Barcode("4006381333931", BarcodeType.EAN13),
                Block.Barcode("R-1042", BarcodeType.CODE128, Align.LEFT),
                Block.Qr("https://example.com/r/1042"),
                Block.Cut,
                Block.Drawer,
            ),
            blocks,
        )
    }

    @Test
    fun `errors say which block is wrong and why`() {
        val ok = mapOf("kind" to "text", "text" to "ok")
        fun barcode(text: String, symbology: String? = null) =
            mapOf("kind" to "barcode", "text" to text, "symbology" to symbology)
        assertEquals("Block 2 (barcode): check digit of 4006381333932 is wrong", error(ok, barcode("4006381333932")))
        assertEquals("Block 1 (stamp): unknown kind", error(mapOf("kind" to "stamp")))
        assertEquals("Block 1 (no kind): unknown kind", error(mapOf("text" to "hi")))
        assertEquals("Block 1 (row): 'right' is required", error(mapOf("kind" to "row", "text" to "Coffee")))
        assertEquals("Block 1 (feed): lines must be 1..20", error(mapOf("kind" to "feed", "lines" to 50.0)))
        assertEquals("Block 1 (feed): 'lines' must be a whole number", error(mapOf("kind" to "feed", "lines" to 1.5)))
        assertEquals(
            "Block 1 (text): unknown align 'middle'",
            error(mapOf("kind" to "text", "text" to "x", "align" to "middle")),
        )
        assertEquals("Block 1 (barcode): ean8 needs 8 digits", error(barcode("123", "ean8")))
        assertEquals("Block 1 (barcode): code128 here takes printable ASCII only", error(barcode("café", "code128")))
        assertEquals("Block 1 (barcode): unsupported symbology 'pdf417'", error(barcode("x", "pdf417")))
        assertEquals("The receipt is empty", error())
    }
}

class LayoutTest {

    @Test
    fun `words wrap at the width and long words are split`() {
        assertEquals(listOf("Thank you for", "shopping with", "us"), Layout.wrap("Thank you for shopping with us", 13))
        assertEquals(listOf("abcdefghij", "klm"), Layout.wrap("abcdefghijklm", 10))
        assertEquals(listOf("one", "", "two"), Layout.wrap("one\n\ntwo", 10))
        assertEquals(listOf(""), Layout.wrap("", 10))
    }

    @Test
    fun `a row fills the line exactly, with the amount on the right`() {
        val lines = Layout.row("Coffee", "3.50", 20)
        assertEquals(listOf("Coffee          3.50"), lines)
        assertEquals(20, lines[0].length)
    }

    @Test
    fun `a long label wraps beside the amount`() {
        assertEquals(
            listOf("Organic oat    12.00", "milk 1 litre"),
            Layout.row("Organic oat milk 1 litre", "12.00", 20),
        )
    }

    @Test
    fun `an amount too wide for a label beside it goes on its own line`() {
        assertEquals(listOf("Total", "  EUR 1,234,567.00"), Layout.row("Total", "EUR 1,234,567.00", 18))
    }
}

class PrinterTextTest {

    @Test
    fun `text becomes ASCII the printer can show`() {
        assertEquals("Cafe creme", PrinterText.toAscii("Café crème"))
        assertEquals("EUR 5 - \"ok\"...", PrinterText.toAscii("€ 5 — “ok”…"))
        assertEquals("Strasse", PrinterText.toAscii("Straße"))
        assertEquals("Rs.120", PrinterText.toAscii("₹120"))
        assertEquals("tea ?", PrinterText.toAscii("tea 茶"))
    }

    @Test
    fun `layout is measured after conversion, so columns stay aligned`() {
        val bytes = ReceiptEncoder(20).encode(listOf(Block.Row("Crème brûlée", "€4")))
        val line = EscPosInterpreter().read(bytes).lines.single()
        assertEquals("Creme brulee    EUR4", line.text)
        assertEquals(20, line.text.length)
    }
}

class EscPosTest {

    @Test
    fun `barcode and QR commands have the documented bytes`() {
        assertArrayEquals(
            EscPos.bytes(0x1D, 0x6B, 67, 13) + "4006381333931".toByteArray(),
            EscPos.barcode(BarcodeType.EAN13, "4006381333931"),
        )
        assertArrayEquals(
            EscPos.bytes(0x1D, 0x6B, 73, 5) + "{BA-1".toByteArray(),
            EscPos.barcode(BarcodeType.CODE128, "A-1"),
        )
        val qr = EscPos.qr("hi")
        // Store command: GS ( k, pL pH = data + 3, cn 49, fn 80, m 48, then the data.
        val store = EscPos.bytes(0x1D, 0x28, 0x6B, 5, 0, 49, 80, 48) + "hi".toByteArray()
        assertTrue(qr.toList().windowed(store.size).any { it == store.toList() })
        // Model 2 comes first and print comes last.
        assertArrayEquals(EscPos.bytes(0x1D, 0x28, 0x6B, 4, 0, 49, 65, 50, 0), qr.copyOfRange(0, 9))
        assertArrayEquals(EscPos.bytes(0x1D, 0x28, 0x6B, 3, 0, 49, 81, 48), qr.copyOfRange(qr.size - 8, qr.size))
    }

    @Test
    fun `QR data longer than 252 bytes uses the high length byte`() {
        val data = "x".repeat(300)
        val qr = EscPos.qr(data)
        val paper = EscPosInterpreter().read(qr)
        assertEquals(data, paper.lines.single().text)
    }

    @Test
    fun `the interpreter refuses commands it does not know, and data cut short`() {
        val unknown = runCatching { EscPosInterpreter().read(EscPos.bytes(0x1B, 'Z'.code)) }.exceptionOrNull()
        assertEquals("Unsupported ESC/POS command ESC Z at byte 1", unknown?.message)
        val cutShort = EscPos.bytes(0x1D, 0x6B, 67, 13, '4'.code)
        val short = runCatching { EscPosInterpreter().read(cutShort) }.exceptionOrNull()
        assertEquals("Command cut short at the end of the data", short?.message)
    }
}

/** The encoder is checked by reading its bytes back the way a printer would. */
class ReceiptRoundTripTest {

    private fun print(columns: Int, vararg blocks: Block) =
        EscPosInterpreter().read(ReceiptEncoder(columns).encode(blocks.toList()))

    @Test
    fun `styles, alignment and layout survive the trip`() {
        val paper = print(
            32,
            Block.Text("Corner Shop", Align.CENTER, bold = true, large = true),
            Block.Text("12 Market Street", Align.CENTER),
            Block.Divider(),
            Block.Row("Coffee beans 500 g", "9.80"),
            Block.Row("Total", "9.80", bold = true),
            Block.Feed(1),
            Block.Text("Thanks!", underline = true),
        )
        val text = paper.lines.map { it.text }
        assertEquals(
            listOf(
                "Corner Shop",
                "12 Market Street",
                "--------------------------------",
                "Coffee beans 500 g          9.80",
                "Total                       9.80",
                "",
                "Thanks!",
            ),
            text,
        )
        val title = PaperLine(PaperLine.Kind.TEXT, "Corner Shop", Align.CENTER, bold = true, large = true)
        assertEquals(title, paper.lines[0])
        assertEquals(Align.CENTER, paper.lines[1].align)
        assertEquals(false, paper.lines[1].bold) // styles are reset after each block
        assertTrue(paper.lines[4].bold)
        assertTrue(paper.lines[6].underline)
    }

    @Test
    fun `large text wraps at half the width`() {
        val lines = print(32, Block.Text("Thank you for shopping", large = true)).lines
        assertEquals(listOf("Thank you for", "shopping"), lines.map { it.text })
        assertTrue(lines.all { it.text.length <= 16 })
    }

    @Test
    fun `barcodes, QR codes, cuts and the drawer come back`() {
        val paper = print(
            48,
            Block.Barcode("4006381333931", BarcodeType.EAN13),
            Block.Barcode("R-1042", BarcodeType.CODE128, Align.LEFT),
            Block.Qr("https://example.com/r/1042"),
            Block.Cut,
            Block.Drawer,
        )
        assertEquals(
            listOf(PaperLine.Kind.BARCODE, PaperLine.Kind.BARCODE, PaperLine.Kind.QR, PaperLine.Kind.CUT),
            paper.lines.map { it.kind },
        )
        assertEquals(Ean.ean13("4006381333931"), paper.lines[0].modules)
        assertEquals(Align.CENTER, paper.lines[0].align)
        assertEquals("R-1042", paper.lines[1].text)
        assertEquals(Align.LEFT, paper.lines[1].align)
        assertEquals("https://example.com/r/1042", paper.lines[2].text)
        assertEquals(1, paper.drawerKicks)
    }
}

class EanTest {

    /** Reads bars back to digits, independently of the encoder's tables. */
    private fun decodeEan13(modules: String): String {
        val l = listOf(
            "0001101", "0011001", "0010011", "0111101", "0100011",
            "0110001", "0101111", "0111011", "0110111", "0001011",
        )
        val g = l.map { code -> code.map { if (it == '0') '1' else '0' }.joinToString("").reversed() }
        val r = l.map { code -> code.map { if (it == '0') '1' else '0' }.joinToString("") }
        val parities = listOf(
            "LLLLLL", "LLGLGG", "LLGGLG", "LLGGGL", "LGLLGG",
            "LGGLLG", "LGGGLL", "LGLGLG", "LGLGGL", "LGGLGL",
        )
        val left = (0 until 6).map { modules.substring(3 + it * 7, 10 + it * 7) }
        val right = (0 until 6).map { modules.substring(50 + it * 7, 57 + it * 7) }
        val parity = left.joinToString("") { if (it in l) "L" else "G" }
        val leftDigits = left.map { code -> l.indexOf(code).takeIf { it >= 0 } ?: g.indexOf(code) }
        val rightDigits = right.joinToString("") { r.indexOf(it).toString() }
        return parities.indexOf(parity).toString() + leftDigits.joinToString("") + rightDigits
    }

    @Test
    fun `EAN-13 bars decode back to the same digits`() {
        listOf("4006381333931", "5901234123457", "0012345678905", "9780201379624").forEach { code ->
            val modules = Ean.ean13(code)
            assertEquals(95, modules.length)
            assertTrue(modules.startsWith("101") && modules.endsWith("101") && modules.substring(45, 50) == "01010")
            assertEquals(code, decodeEan13(modules))
        }
    }

    @Test
    fun `UPC-A is EAN-13 with a leading zero, and EAN-8 has 67 modules`() {
        assertEquals(Ean.ean13("0036000291452"), Ean.modules(BarcodeType.UPCA, "036000291452"))
        assertEquals(67, Ean.ean8("96385074").length)
        assertEquals("", Ean.modules(BarcodeType.CODE128, "abc"))
    }
}
