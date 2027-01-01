package org.futo.voiceinput.s1

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class S1MiniServiceResult(val text: String, val nativeMetricsJson: String)

data class S1MiniBackendDiscovery(
    val devices: List<String>,
    val loaderErrors: List<String>
) {
    companion object {
        private const val LOADER_ERROR_PREFIX = "loader_error:"

        fun fromNativeEntries(entries: List<String>) = S1MiniBackendDiscovery(
            devices = entries.filterNot { it.startsWith(LOADER_ERROR_PREFIX) },
            loaderErrors = entries.mapNotNull { entry ->
                entry.takeIf { it.startsWith(LOADER_ERROR_PREFIX) }
                    ?.removePrefix(LOADER_ERROR_PREFIX)
            }
        )
    }
}

class S1MiniServiceException(val category: String) : Exception("S1-mini service failed: $category")

object S1MiniClient {
    private val nextRequestId = AtomicLong(1L)
    private val warmLease = S1MiniWarmBindingLease()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    suspend fun normalize(
        context: Context,
        modelPath: String,
        prompt: String,
        contextSize: Int,
        maxNewTokens: Int,
        threads: Int,
        runtime: String,
        warmTimeoutMs: Long,
        fastMode: Boolean
    ): S1MiniServiceResult = suspendCancellableCoroutine { continuation ->
        val appContext = context.applicationContext
        val requestId = nextRequestId.getAndIncrement()
        var remote: Messenger? = null

        lateinit var connection: ServiceConnection
        fun finish(block: () -> Unit) {
            if (continuation.isActive) block()
            runCatching { appContext.unbindService(connection) }
        }

        val replies = Messenger(Handler(Looper.getMainLooper()) { message ->
            if (message.data.getLong(S1MiniProtocol.KEY_REQUEST_ID) != requestId) return@Handler true
            when (message.what) {
                S1MiniProtocol.MSG_RESULT -> finish {
                    retainWarmBinding(appContext, warmTimeoutMs)
                    continuation.resume(
                        S1MiniServiceResult(
                            text = message.data.getString(S1MiniProtocol.KEY_TEXT).orEmpty(),
                            nativeMetricsJson = message.data.getString(S1MiniProtocol.KEY_METRICS) ?: "{}"
                        )
                    )
                }
                S1MiniProtocol.MSG_ERROR -> finish {
                    continuation.resumeWithException(
                        S1MiniServiceException(
                            message.data.getString(S1MiniProtocol.KEY_ERROR_CATEGORY) ?: "unknown"
                        )
                    )
                }
            }
            true
        })

        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                remote = Messenger(binder)
                try {
                    remote?.send(Message.obtain(null, S1MiniProtocol.MSG_NORMALIZE).apply {
                        replyTo = replies
                        data = Bundle().apply {
                            putLong(S1MiniProtocol.KEY_REQUEST_ID, requestId)
                            putString(S1MiniProtocol.KEY_MODEL_PATH, modelPath)
                            putString(S1MiniProtocol.KEY_PROMPT, prompt)
                            putInt(S1MiniProtocol.KEY_CONTEXT_SIZE, contextSize)
                            putInt(S1MiniProtocol.KEY_MAX_NEW_TOKENS, maxNewTokens)
                            putInt(S1MiniProtocol.KEY_THREADS, threads)
                            putString(S1MiniProtocol.KEY_RUNTIME, runtime)
                            putBoolean(S1MiniProtocol.KEY_FAST_MODE, fastMode)
                        }
                    })
                } catch (error: RemoteException) {
                    finish { continuation.resumeWithException(error) }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                finish { continuation.resumeWithException(S1MiniServiceException("process_died")) }
            }

            override fun onBindingDied(name: ComponentName?) = onServiceDisconnected(name)
            override fun onNullBinding(name: ComponentName?) = onServiceDisconnected(name)
        }

        continuation.invokeOnCancellation {
            runCatching { remote?.send(Message.obtain(null, S1MiniProtocol.MSG_CANCEL)) }
            runCatching { appContext.unbindService(connection) }
        }

        val bound = appContext.bindService(
            Intent(appContext, S1MiniService::class.java),
            connection,
            Context.BIND_AUTO_CREATE
        )
        if (!bound) finish { continuation.resumeWithException(S1MiniServiceException("bind_failed")) }
    }

    suspend fun unload(context: Context) {
        warmLease.release()
        sendOneWay(context, S1MiniProtocol.MSG_UNLOAD)
    }

    /** [includeGpu] opens the phone's GPU driver, which can end the cleanup process if the driver is faulty. */
    suspend fun discoverBackends(context: Context, includeGpu: Boolean = false): S1MiniBackendDiscovery =
        suspendCancellableCoroutine { continuation ->
            val appContext = context.applicationContext
            lateinit var connection: ServiceConnection
            fun finish(discovery: S1MiniBackendDiscovery) {
                runCatching { appContext.unbindService(connection) }
                if (continuation.isActive) continuation.resume(discovery)
            }
            val replies = Messenger(Handler(Looper.getMainLooper()) { message ->
                if (message.what == S1MiniProtocol.MSG_BACKENDS) {
                    finish(
                        S1MiniBackendDiscovery.fromNativeEntries(
                            message.data.getStringArray(S1MiniProtocol.KEY_BACKENDS).orEmpty().toList()
                        )
                    )
                }
                true
            })
            connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    runCatching {
                        Messenger(service).send(Message.obtain(null, S1MiniProtocol.MSG_BACKENDS).apply {
                            arg1 = if (includeGpu) 1 else 0
                            replyTo = replies
                        })
                    }.onFailure { finish(S1MiniBackendDiscovery(emptyList(), listOf("service_send_failed"))) }
                }

                override fun onServiceDisconnected(name: ComponentName?) =
                    finish(S1MiniBackendDiscovery(emptyList(), listOf("service_disconnected")))
                override fun onBindingDied(name: ComponentName?) =
                    finish(S1MiniBackendDiscovery(emptyList(), listOf("service_binding_died")))
                override fun onNullBinding(name: ComponentName?) =
                    finish(S1MiniBackendDiscovery(emptyList(), listOf("service_null_binding")))
            }
            continuation.invokeOnCancellation { runCatching { appContext.unbindService(connection) } }
            if (!appContext.bindService(
                    Intent(appContext, S1MiniService::class.java),
                    connection,
                    Context.BIND_AUTO_CREATE
                )
            ) finish(S1MiniBackendDiscovery(emptyList(), listOf("service_bind_failed")))
        }

    suspend fun availableBackends(context: Context): List<String> = discoverBackends(context).devices

    private fun retainWarmBinding(context: Context, timeoutMs: Long) {
        warmLease.retain(
            timeoutMs = timeoutMs,
            bind = { bindWarmService(context) },
            scheduleRelease = { delayMs, release ->
                val runnable = Runnable(release)
                val cancellation: () -> Unit = { mainHandler.removeCallbacks(runnable) }
                mainHandler.postDelayed(runnable, delayMs)
                cancellation
            }
        )
    }

    private fun bindWarmService(context: Context): (() -> Unit)? {
        lateinit var connection: ServiceConnection
        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit
            override fun onServiceDisconnected(name: ComponentName?) = warmLease.release()
            override fun onBindingDied(name: ComponentName?) = warmLease.release()
            override fun onNullBinding(name: ComponentName?) = warmLease.release()
        }
        return if (context.bindService(
                Intent(context, S1MiniService::class.java),
                connection,
                Context.BIND_AUTO_CREATE
            )
        ) {
            { runCatching { context.unbindService(connection) } }
        } else null
    }

    private suspend fun sendOneWay(context: Context, what: Int) =
        suspendCancellableCoroutine<Unit> { continuation ->
            val appContext = context.applicationContext
            lateinit var connection: ServiceConnection
            connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    runCatching { Messenger(service).send(Message.obtain(null, what)) }
                    runCatching { appContext.unbindService(this) }
                    if (continuation.isActive) continuation.resume(Unit)
                }
                override fun onServiceDisconnected(name: ComponentName?) = Unit
            }
            continuation.invokeOnCancellation { runCatching { appContext.unbindService(connection) } }
            if (!appContext.bindService(
                    Intent(appContext, S1MiniService::class.java),
                    connection,
                    Context.BIND_AUTO_CREATE
                )
            ) {
                continuation.resume(Unit)
            }
        }
}

internal class S1MiniWarmBindingLease {
    private var releaseBinding: (() -> Unit)? = null
    private var cancelScheduledRelease: (() -> Unit)? = null

    @Synchronized
    fun retain(
        timeoutMs: Long,
        bind: () -> (() -> Unit)?,
        scheduleRelease: (Long, () -> Unit) -> (() -> Unit)
    ) {
        cancelScheduledRelease?.invoke()
        cancelScheduledRelease = null
        if (timeoutMs == 0L) {
            release()
            return
        }
        if (releaseBinding == null) releaseBinding = bind()
        if (releaseBinding != null && timeoutMs > 0L) {
            cancelScheduledRelease = scheduleRelease(timeoutMs, ::release)
        }
    }

    @Synchronized
    fun release() {
        cancelScheduledRelease?.invoke()
        cancelScheduledRelease = null
        releaseBinding?.invoke()
        releaseBinding = null
    }
}
