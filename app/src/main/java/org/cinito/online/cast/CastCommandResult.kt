package org.cinito.online.cast

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/** Outcome of a user-issued command sent to the TV (seek, volume, mute, play/pause, remote key). */
sealed interface CastCommandResult {
    data object Ok : CastCommandResult
    data class Failed(val cause: Throwable) : CastCommandResult

    companion object {
        /**
         * Runs [block] and maps failures to [Failed]. Real cancellation propagates; a client-side
         * `withTimeout` expiring is a command failure, not a cancellation of the caller.
         */
        suspend inline fun run(block: () -> Unit): CastCommandResult = try {
            block()
            Ok
        } catch (ce: CancellationException) {
            if (ce is TimeoutCancellationException && currentCoroutineContext().isActive) Failed(ce) else throw ce
        } catch (t: Throwable) {
            Failed(t)
        }
    }
}

/**
 * Cancellation-safe replacement for `runCatching` around suspending calls.
 * Always rethrows real coroutine [CancellationException]s while still returning failure
 * when a local `withTimeout` expires and the caller coroutine remains active.
 */
internal suspend inline fun <T> runCancellableCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (ce: CancellationException) {
    if (ce is TimeoutCancellationException && currentCoroutineContext().isActive) {
        Result.failure(ce)
    } else {
        throw ce
    }
} catch (t: Throwable) {
    Result.failure(t)
}
