package me.ghui.v2er.v3.core.data.preferences

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.network.client.NetworkConfigProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Thread-safe synchronous [NetworkConfigProvider] backed by an in-memory snapshot
 * that stays synchronized with [SettingsDataStore.networkExitConfig].
 */
@Singleton
class NetworkConfigSnapshotProvider @Inject constructor(
    settingsDataStore: SettingsDataStore,
) : NetworkConfigProvider {

    private val snapshot = AtomicReference(NetworkExitConfig())
    private val hydrated = AtomicBoolean(false)
    private val initialHydrationLatch = CountDownLatch(1)
    private val initialHydrationDeferred = CompletableDeferred<Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            try {
                settingsDataStore.networkExitConfig.collectLatest { config ->
                    snapshot.set(config)
                    markHydrated()
                }
            } finally {
                markHydrated()
            }
        }
    }

    suspend fun awaitConfig(): NetworkExitConfig {
        if (!hydrated.get()) {
            withTimeoutOrNull(2_000L) { initialHydrationDeferred.await() }
        }
        return snapshot.get()
    }

    override fun currentConfig(): NetworkExitConfig {
        if (!hydrated.get()) {
            runCatching { initialHydrationLatch.await(2L, TimeUnit.SECONDS) }
        }
        return snapshot.get()
    }

    fun updateSnapshot(config: NetworkExitConfig) {
        snapshot.set(config)
        markHydrated()
    }

    private fun markHydrated() {
        if (hydrated.compareAndSet(false, true)) {
            initialHydrationLatch.countDown()
            initialHydrationDeferred.complete(Unit)
        }
    }
}
