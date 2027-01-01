package dev.snrtease.snapper.core

import android.content.Context
import android.util.Log
import io.nekohasekai.libbox.CommandClient
import io.nekohasekai.libbox.CommandClientHandler
import io.nekohasekai.libbox.CommandClientOptions
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LogIterator
import io.nekohasekai.libbox.OutboundGroupIterator
import io.nekohasekai.libbox.OutboundGroupItemIterator
import io.nekohasekai.libbox.StatusMessage
import io.nekohasekai.libbox.StringIterator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Live [LogStreamSource] backed by `libbox` [CommandClient] (`Libbox.CommandLog`) over the
 * private Unix domain socket initialized by [LibboxRuntime.ensureSetup].
 *
 * Strictly executes setup, blocking JNI [CommandClient.connect], and [CommandClient.disconnect]
 * on [Dispatchers.IO] so callers on the main thread (such as `viewModelScope`) never ANR.
 */
class LibboxLogStreamSource(
    context: Context,
) : LogStreamSource {

    private val appContext = context.applicationContext

    override val lines: Flow<String> = callbackFlow {
        LibboxRuntime.ensureSetup(appContext)
        val options = CommandClientOptions().apply {
            addCommand(Libbox.CommandLog)
        }
        val handler = object : CommandClientHandler {
            override fun clearLogs() = Unit
            override fun connected() {
                Log.d(TAG, "CommandClient log stream connected")
            }

            override fun disconnected(message: String) {
                Log.d(TAG, "CommandClient log stream disconnected: $message")
            }

            override fun initializeClashMode(modeList: StringIterator, currentMode: String) = Unit
            override fun setDefaultLogLevel(level: Int) = Unit
            override fun updateClashMode(newMode: String) = Unit
            override fun writeConnectionEvents(events: ConnectionEvents) = Unit
            override fun writeGroups(groups: OutboundGroupIterator) = Unit
            override fun writeLogs(messageList: LogIterator) {
                while (messageList.hasNext()) {
                    val entry = messageList.next() ?: continue
                    val message = entry.message
                    if (!message.isNullOrBlank()) {
                        trySend(message)
                    }
                }
            }

            override fun writeOutbounds(outbounds: OutboundGroupItemIterator) = Unit
            override fun writeStatus(message: StatusMessage) = Unit
        }

        val client = Libbox.newCommandClient(handler, options)
        val connectJob = launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    client.connect()
                    break
                } catch (error: Exception) {
                    Log.d(TAG, "Waiting for libbox command server: ${error.message}")
                    delay(RECONNECT_DELAY_MS)
                }
            }
        }

        awaitClose {
            connectJob.cancel()
            // Close on IO thread (outside the flow coroutine's cancellation) to unblock native connect().
            launchDisconnect(client)
        }
    }.flowOn(Dispatchers.IO)

    private fun launchDisconnect(client: CommandClient) {
        Thread {
            runCatching { client.disconnect() }
        }.apply {
            name = "libbox-log-disconnect"
            isDaemon = true
            start()
        }
    }

    private companion object {
        const val TAG = "LibboxLogStreamSource"
        const val RECONNECT_DELAY_MS = 1_000L
    }
}
