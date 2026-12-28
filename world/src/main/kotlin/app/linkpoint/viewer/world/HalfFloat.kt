package app.linkpoint.viewer.world

/** IEEE-754 binary16 bit pattern for `+0.0`. */
internal const val HALF_ZERO_BITS: Short = 0x0000

/** IEEE-754 binary16 bit pattern for `+1.0`. */
internal const val HALF_ONE_BITS: Short = 0x3C00

/**
 * Encodes a 32-bit IEEE-754 float into IEEE-754 binary16 (half-precision) bits without heap
 * allocations. Non-finite inputs are clamped cleanly (`NaN` -> `0.0`, `±Inf` or overflow -> `±65504.0`).
 */
internal fun floatToHalfBits(value: Float): Short {
    if (value.isNaN()) return 0
    val bits = java.lang.Float.floatToRawIntBits(value)
    val sign = (bits ushr 16) and 0x8000
    val absBits = bits and 0x7FFF_FFFF
    if (absBits >= 0x477F_E000) {
        return (sign or 0x7BFF).toShort()
    }
    if (absBits < 0x3300_0000) {
        return sign.toShort()
    }
    val exp = (absBits ushr 23) - 127
    val mantissa = absBits and 0x007F_FFFF
    if (exp < -14) {
        val shift = (-14 - exp) + 13
        val fullMantissa = mantissa or 0x0080_0000
        val roundBit = 1 shl (shift - 1)
        var halfMant = fullMantissa ushr shift
        val remainder = fullMantissa and ((1 shl shift) - 1)
        if (remainder > roundBit || (remainder == roundBit && (halfMant and 1) != 0)) {
            halfMant++
        }
        return (sign or halfMant).toShort()
    }
    val halfExp = exp + 15
    var halfMant = mantissa ushr 13
    val remainder = mantissa and 0x1FFF
    if (remainder > 0x1000 || (remainder == 0x1000 && (halfMant and 1) != 0)) {
        halfMant++
        if (halfMant == 0x400) {
            halfMant = 0
            val nextExp = halfExp + 1
            if (nextExp >= 31) return (sign or 0x7BFF).toShort()
            return (sign or (nextExp shl 10)).toShort()
        }
    }
    return (sign or (halfExp shl 10) or halfMant).toShort()
}

/**
 * Decodes IEEE-754 binary16 (half-precision) bits back into a 32-bit IEEE-754 float without heap
 * allocations. Used when widening compact half-float vertex buffers into float buffers for mixed
 * consolidated uploads.
 */
internal fun decodeHalfBitsToFloat(bits: Short): Float {
    val h = bits.toInt() and 0xFFFF
    val sign = (h and 0x8000) shl 16
    val exp = (h ushr 10) and 0x1F
    val mant = h and 0x03FF
    return when (exp) {
        0 -> {
            if (mant == 0) {
                java.lang.Float.intBitsToFloat(sign)
            } else {
                var m = mant
                var e = -14
                while ((m and 0x0400) == 0) {
                    m = m shl 1
                    e--
                }
                m = m and 0x03FF
                val fExp = (e + 127) shl 23
                java.lang.Float.intBitsToFloat(sign or fExp or (m shl 13))
            }
        }

        31 -> {
            if (mant == 0) {
                java.lang.Float.intBitsToFloat(sign or 0x7F80_0000)
            } else {
                Float.NaN
            }
        }

        else -> {
            val fExp = (exp - 15 + 127) shl 23
            java.lang.Float.intBitsToFloat(sign or fExp or (mant shl 13))
        }
    }
}
