package dev.namdev.nativebridge.core

object Symbology {
    const val EAN13 = "ean13"
    const val EAN8 = "ean8"
    const val UPCA = "upca"
    const val CODE128 = "code128"
    const val GS1_128 = "gs1-128"
    const val CODE39 = "code39"
    const val ITF = "itf"
    const val QR = "qr"
    const val DATAMATRIX = "datamatrix"
    const val GS1_DATAMATRIX = "gs1-datamatrix"
    const val UNKNOWN = "unknown"
}

data class DecodedScan(val data: String, val symbology: String)

/**
 * Works out what kind of barcode a scan came from. Keyboard-wedge scanners only send characters, so there are
 * three sources, best first:
 * 1. an AIM symbology identifier (`]E0…`), which most scanners can be configured to prefix;
 * 2. the label type that a scan-to-intent broadcast carries;
 * 3. the data itself: 8, 12 or 13 digits with a valid GS1 check digit are EAN-8, UPC-A or EAN-13.
 */
object SymbologyDetector {

    private val aimIds = mapOf(
        "]E0" to Symbology.EAN13,
        "]E4" to Symbology.EAN8,
        "]C0" to Symbology.CODE128,
        "]C1" to Symbology.GS1_128,
        "]A0" to Symbology.CODE39,
        "]I0" to Symbology.ITF,
        "]Q1" to Symbology.QR,
        "]Q3" to Symbology.QR,
        "]d1" to Symbology.DATAMATRIX,
        "]d2" to Symbology.GS1_DATAMATRIX,
    )

    /** Broadcast label types vary by vendor (`LABEL-TYPE-EAN13`, `EAN_13`, `ean-13`…): compared without noise. */
    private val hintAliases = mapOf(
        "ean13" to Symbology.EAN13,
        "ean8" to Symbology.EAN8,
        "upca" to Symbology.UPCA,
        "code128" to Symbology.CODE128,
        "gs1128" to Symbology.GS1_128,
        "ean128" to Symbology.GS1_128,
        "code39" to Symbology.CODE39,
        "i2of5" to Symbology.ITF,
        "itf" to Symbology.ITF,
        "qrcode" to Symbology.QR,
        "qr" to Symbology.QR,
        "datamatrix" to Symbology.DATAMATRIX,
        "gs1datamatrix" to Symbology.GS1_DATAMATRIX,
    )

    fun detect(raw: String, hint: String? = null): DecodedScan {
        val text = raw.trimEnd('\r', '\n')
        if (text.length > AIM_LENGTH && text[0] == ']') {
            aimIds[text.take(AIM_LENGTH)]?.let { return DecodedScan(text.drop(AIM_LENGTH), it) }
        }
        hint?.let(::fromHint)?.let { return DecodedScan(text, it) }
        return DecodedScan(text, fromData(text))
    }

    private fun fromHint(hint: String): String? {
        val key = hint.lowercase().removePrefix("label-type-").filter { it.isLetterOrDigit() }
        return hintAliases[key]
    }

    private fun fromData(data: String): String {
        if (!Gs1.isValid(data)) return Symbology.UNKNOWN
        return when (data.length) {
            EAN13_LENGTH -> Symbology.EAN13
            UPCA_LENGTH -> Symbology.UPCA
            EAN8_LENGTH -> Symbology.EAN8
            else -> Symbology.UNKNOWN
        }
    }

    private const val AIM_LENGTH = 3
    const val EAN13_LENGTH = 13
    const val UPCA_LENGTH = 12
    const val EAN8_LENGTH = 8
}

/** The GS1 mod-10 check digit used by EAN-13, EAN-8 and UPC-A. */
object Gs1 {
    fun checkDigit(body: String): Int {
        require(body.isNotEmpty() && body.all { it in '0'..'9' }) { "Digits only: $body" }
        // Weights 3 and 1 alternate, starting with 3 at the digit next to the check digit.
        val sum = body.reversed().mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) WEIGHT_ODD else 1 }.sum()
        return (MOD - sum % MOD) % MOD
    }

    fun isValid(code: String): Boolean =
        code.length >= 2 && code.all { it in '0'..'9' } && checkDigit(code.dropLast(1)) == code.last() - '0'

    private const val WEIGHT_ODD = 3
    private const val MOD = 10
}
