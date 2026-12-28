package app.linkpoint.viewer.world.shared

/**
 * Stream-0 vertex buffer attribute layout used by Filament mesh buffers.
 *
 * Filament unpacks both [FLOAT] and [COMPACT_HALF] directly in hardware without changing any
 * `.mat` shader files.
 */
enum class FilamentVertexLayout(
    val strideBytes: Int,
    val tangentOffsetBytes: Int,
    val uvOffsetBytes: Int,
) {
    /** 28-byte layout: `POSITION` `FLOAT3` (0), normalized `TANGENTS` `SHORT4` (12), `UV0` `FLOAT2` (20). */
    FLOAT(strideBytes = 28, tangentOffsetBytes = 12, uvOffsetBytes = 20),

    /** 20-byte layout: `POSITION` `HALF4` (0, `w = 1.0`), normalized `TANGENTS` `SHORT4` (8), `UV0` `HALF2` (16). */
    COMPACT_HALF(strideBytes = 20, tangentOffsetBytes = 8, uvOffsetBytes = 16),
}
