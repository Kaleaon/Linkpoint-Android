package app.linkpoint.core.util

import kotlinx.coroutines.CancellationException

/**
 * Executes [block] and encapsulates a successful return value or non-cancellation [Throwable]
 * in a [Result].
 *
 * Unlike Kotlin stdlib's [runCatching], any [CancellationException] thrown by [block] is
 * immediately rethrown so structured coroutine cancellation is never swallowed.
 */
inline fun <R> runCatchingCancellable(block: () -> R): Result<R> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}

/**
 * Receiver-scoped overload of [runCatchingCancellable] matching Kotlin stdlib's
 * `T.runCatching(block: T.() -> R)`.
 *
 * Unlike stdlib `runCatching`, any [CancellationException] thrown by [block] is immediately
 * rethrown so structured coroutine cancellation is never swallowed.
 */
inline fun <T, R> T.runCatchingCancellable(block: T.() -> R): Result<R> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}
