package dev.snrtease.snapper.core

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Source of raw core log lines consumed by [DomainCaptureBuffer].
 */
interface LogStreamSource {
    val lines: Flow<String>
}

/**
 * Stub log source used while `app/libs/libbox.aar` is absent.
 *
 * TODO(libbox): After placing `app/libs/libbox.aar`, extract `classes.jar` and inspect the real
 * API signatures with `javap` before creating a `LibboxLogStreamSource`. Do NOT invent `libbox`
 * callback or command-client methods.
 */
class StubLogStreamSource : LogStreamSource {
    override val lines: Flow<String> = emptyFlow()
}
