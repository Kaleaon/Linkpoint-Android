package app.linkpoint.viewer.world

import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.Buffer
import java.util.concurrent.Executor

/**
 * Centralized Filament texture upload helpers isolating `Texture.PixelBufferDescriptor`.
 *
 * Filament `1.81.0` (`gradle/libs.versions.toml`) marks `Texture.PixelBufferDescriptor` as
 * `@Deprecated` in `Texture.java` (`L870-L1154`), yet all three `Texture.setImage` overloads
 * still require a `Texture.PixelBufferDescriptor` parameter. Routing all world-renderer uploads
 * through these internal extensions keeps the single required `@Suppress("DEPRECATION")` in one
 * file so future Filament upgrades only need to update this file.
 */
@Suppress("DEPRECATION")
private object FilamentPixelBufferFactory {
    fun create(
        buffer: Buffer,
        format: Texture.Format,
        type: Texture.Type,
    ): Texture.PixelBufferDescriptor = Texture.PixelBufferDescriptor(buffer, format, type)

    fun create(
        buffer: Buffer,
        format: Texture.Format,
        type: Texture.Type,
        handler: Executor,
        callback: Runnable,
    ): Texture.PixelBufferDescriptor = Texture.PixelBufferDescriptor(buffer, format, type, handler, callback)
}

private fun pixelBufferDescriptor(
    buffer: Buffer,
    format: Texture.Format,
    type: Texture.Type,
) = FilamentPixelBufferFactory.create(buffer, format, type)

/** Create a pixel buffer descriptor with a completion callback for staged GPU uploads. */
internal fun createPixelBufferDescriptor(
    buffer: Buffer,
    format: Texture.Format,
    type: Texture.Type,
    handler: Executor,
    callback: Runnable,
) = FilamentPixelBufferFactory.create(buffer, format, type, handler, callback)

/** Upload a full 2D mip [level] from [buffer] into this Filament [Texture]. */
internal fun Texture.uploadImage(
    engine: Engine,
    level: Int,
    buffer: Buffer,
    format: Texture.Format,
    type: Texture.Type,
) {
    setImage(engine, level, pixelBufferDescriptor(buffer, format, type))
}

/** Upload a 2D sub-rectangle at ([xOffset], [yOffset]) into mip [level] of this [Texture]. */
internal fun Texture.uploadImage(
    engine: Engine,
    level: Int,
    xOffset: Int,
    yOffset: Int,
    width: Int,
    height: Int,
    buffer: Buffer,
    format: Texture.Format,
    type: Texture.Type,
) {
    setImage(engine, level, xOffset, yOffset, width, height, pixelBufferDescriptor(buffer, format, type))
}

/** Upload a 3D slice or cubemap face ([zOffset] = face index, [depth] = 1) into mip [level]. */
internal fun Texture.uploadImage(
    engine: Engine,
    level: Int,
    xOffset: Int,
    yOffset: Int,
    zOffset: Int,
    width: Int,
    height: Int,
    depth: Int,
    buffer: Buffer,
    format: Texture.Format,
    type: Texture.Type,
) {
    setImage(
        engine,
        level,
        xOffset,
        yOffset,
        zOffset,
        width,
        height,
        depth,
        pixelBufferDescriptor(buffer, format, type),
    )
}
