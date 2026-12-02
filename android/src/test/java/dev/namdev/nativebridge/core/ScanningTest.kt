package dev.namdev.nativebridge.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SymbologyTest {

    @Test
    fun `GS1 check digits match published examples`() {
        assertEquals(1, Gs1.checkDigit("400638133393")) // EAN-13 4006381333931
        assertEquals(2, Gs1.checkDigit("03600029145")) // UPC-A 036000291452
        assertEquals(4, Gs1.checkDigit("9638507")) // EAN-8 96385074
        assertTrue(Gs1.isValid("4006381333931"))
        assertFalse(Gs1.isValid("4006381333932"))
        assertFalse(Gs1.isValid("40063813339A1"))
    }

    @Test
    fun `the data alone tells EAN-13, UPC-A and EAN-8 apart, if the check digit is right`() {
        assertEquals(Symbology.EAN13, SymbologyDetector.detect("4006381333931").symbology)
        assertEquals(Symbology.UPCA, SymbologyDetector.detect("036000291452").symbology)
        assertEquals(Symbology.EAN8, SymbologyDetector.detect("96385074").symbology)
        assertEquals(Symbology.UNKNOWN, SymbologyDetector.detect("4006381333932").symbology)
        assertEquals(Symbology.UNKNOWN, SymbologyDetector.detect("ORDER-1042").symbology)
    }

    @Test
    fun `an AIM identifier wins and is removed from the data`() {
        val qr = SymbologyDetector.detect("]Q1https://example.com/r/42")
        assertEquals(DecodedScan("https://example.com/r/42", Symbology.QR), qr)
        val gs1 = SymbologyDetector.detect("]C1(01)09501101530003")
        assertEquals(DecodedScan("(01)09501101530003", Symbology.GS1_128), gs1)
        // Unknown identifiers are left alone.
        assertEquals("]Z9abc", SymbologyDetector.detect("]Z9abc").data)
    }

    @Test
    fun `broadcast label types are understood in their vendor spellings`() {
        assertEquals(Symbology.EAN13, SymbologyDetector.detect("123", hint = "LABEL-TYPE-EAN13").symbology)
        assertEquals(Symbology.QR, SymbologyDetector.detect("x", hint = "QR_CODE").symbology)
        assertEquals(Symbology.GS1_128, SymbologyDetector.detect("x", hint = "gs1-128").symbology)
        // An unknown hint falls back to the data.
        assertEquals(Symbology.EAN8, SymbologyDetector.detect("96385074", hint = "SOMETHING").symbology)
    }

    @Test
    fun `a trailing newline from the scanner is not part of the code`() {
        assertEquals("96385074", SymbologyDetector.detect("96385074\r\n").data)
    }
}

class WedgeAssemblerTest {

    private val wedge = WedgeAssembler(maxKeyIntervalMs = 50, minLength = 4)

    private fun type(text: String, startMs: Long, stepMs: Long): Long {
        text.forEachIndexed { i, c -> wedge.onChar(c, startMs + i * stepMs) }
        return startMs + text.length * stepMs
    }

    @Test
    fun `a fast burst ending in Enter is a scan`() {
        val end = type("4006381333931", startMs = 1_000, stepMs = 4)
        assertEquals(WedgeAssembler.Result.Scanned("4006381333931"), wedge.onTerminator(end))
    }

    @Test
    fun `a person typing is not a scan`() {
        val end = type("1234", startMs = 0, stepMs = 180)
        assertTrue(wedge.onTerminator(end) is WedgeAssembler.Result.Rejected)
    }

    @Test
    fun `one slow key anywhere spoils the code`() {
        wedge.onChar('1', 0)
        wedge.onChar('2', 5)
        wedge.onChar('3', 300)
        wedge.onChar('4', 305)
        val result = wedge.onTerminator(310) as WedgeAssembler.Result.Rejected
        assertEquals("typed too slowly for a scanner (295 ms gap)", result.reason)
    }

    @Test
    fun `Enter that comes late also spoils it`() {
        val end = type("12345", startMs = 0, stepMs = 5)
        assertTrue(wedge.onTerminator(end + 500) is WedgeAssembler.Result.Rejected)
    }

    @Test
    fun `short codes and a lone Enter are rejected, and the next scan still works`() {
        assertTrue(wedge.onTerminator(type("12", 0, 5)) is WedgeAssembler.Result.Rejected)
        assertEquals("nothing before Enter", (wedge.onTerminator(100) as WedgeAssembler.Result.Rejected).reason)
        assertEquals(WedgeAssembler.Result.Scanned("96385074"), wedge.onTerminator(type("96385074", 1_000, 3)))
    }
}

class ScannerConfigTest {

    @Test
    fun `defaults suit a USB or Bluetooth wedge scanner`() {
        val config = ScannerConfig.fromMap(emptyMap())
        assertEquals(WedgeDevices.EXTERNAL, config.wedgeDevices)
        assertEquals(60L, config.maxKeyIntervalMs)
        assertNull(config.broadcast)
    }

    @Test
    fun `JavaScript numbers and nulls are read`() {
        val config = ScannerConfig.fromMap(
            mapOf(
                "keyboardWedge" to false,
                "wedgeDevices" to "any",
                "maxKeyIntervalMs" to 80.0,
                "minLength" to 6.0,
                "broadcastAction" to "com.example.SCAN",
                "broadcastDataExtra" to "data",
                "broadcastSymbologyExtra" to null,
            ),
        )
        assertEquals(BroadcastConfig("com.example.SCAN", "data", null), config.broadcast)
        assertEquals(80L, config.maxKeyIntervalMs)
        assertEquals(6, config.minLength)
    }

    @Test
    fun `bad options are rejected with E_SCANNER`() {
        listOf(
            mapOf("wedgeDevices" to "bluetooth"),
            mapOf("maxKeyIntervalMs" to 0.0),
            mapOf("broadcastAction" to "com.example.SCAN"),
            mapOf("keyboardWedge" to false),
        ).forEach { options ->
            val e = runCatching { ScannerConfig.fromMap(options) }.exceptionOrNull() as BridgeException
            assertEquals(options.toString(), ErrorCode.E_SCANNER, e.code)
        }
    }
}

/** The core package is plain Kotlin, so all of it runs in these JVM tests. This keeps it that way. */
class CoreBoundaryTest {

    @Test
    fun `core does not import Android or React Native`() {
        val dir = File("src/main/java/dev/namdev/nativebridge/core")
        val files = dir.listFiles().orEmpty().filter { it.extension == "kt" }
        assertTrue("core sources not found from ${File(".").absolutePath}", files.size >= 8)
        val offenders = files.filter { file ->
            file.readLines().any { it.startsWith("import android") || it.startsWith("import com.facebook") }
        }
        assertEquals(emptyList<File>(), offenders)
    }
}
