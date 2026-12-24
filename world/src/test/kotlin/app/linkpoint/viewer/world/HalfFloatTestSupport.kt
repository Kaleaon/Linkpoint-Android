package app.linkpoint.viewer.world

/** Decodes IEEE-754 binary16 bits back to a 32-bit float (used for validation and tests). */
internal fun halfBitsToFloat(bits: Short): Float {
    val raw = bits.toInt() and 0xFFFF
    val sign = (raw and 0x8000) shl 16
    val exp = (raw ushr 10) and 0x1F
    val mant = raw and 0x03FF
    val floatBits = when (exp) {
        0 -> {
            if (mant == 0) {
                sign
            } else {
                var e = -14
                var m = mant
                while ((m and 0x0400) == 0) {
                    m = m shl 1
                    e--
                }
                m = m and 0x03FF
                sign or ((e + 127) shl 23) or (m shl 13)
            }
        }

        31 -> sign or 0x7F80_0000 or (mant shl 13)

        else -> sign or ((exp - 15 + 127) shl 23) or (mant shl 13)
    }
    return java.lang.Float.intBitsToFloat(floatBits)
}
