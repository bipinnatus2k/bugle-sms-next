package dev.bipinnatus.messaging.core.rcs

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.DeadObjectException
import android.os.IBinder
import dev.bipinnatus.messaging.core.domain.RcsUnavailableReason
import dev.bipinnatus.messaging.core.rcs.contract.IRcsProvider
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import dev.bipinnatus.messaging.core.rcs.contract.RcsContractLayout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Binds the Provider service, performs the prefix-compatible handshake and holds the
 * `attach()` token. Every Binder failure mode (`DeadObjectException`, `SecurityException`,
 * a null `asInterface`, a rejected handshake) funnels into a typed
 * [ConnectResult.Unavailable] — nothing escapes as a crash.
 */
class ProviderTransport(
    private val context: Context,
    private val registry: ProviderRegistry,
    private val availability: RcsAvailabilityStore,
    private val callbackRouter: RcsCallbackRouter,
    private val connectTimeoutMillis: Long = CONNECT_TIMEOUT_MILLIS,
) {

    /** Outcome of one [connect] attempt. */
    sealed interface ConnectResult {
        data class Connected(
            val provider: IRcsProvider,
            val token: String,
            val descriptor: RcsProviderDescriptor,
            val negotiation: RcsContractLayout.Negotiation,
        ) : ConnectResult

        data class Unavailable(
            val reason: RcsUnavailableReason,
            val detail: String? = null,
        ) : ConnectResult
    }

    private val lock = Any()
    private var connection: ActiveConnection? = null

    /**
     * Discovers, binds, handshakes and attaches to the best available Provider.
     * Idempotent: an existing healthy connection is returned as-is.
     */
    suspend fun connect(): ConnectResult {
        val existing = synchronized(lock) { connection }
        return if (existing?.alive?.get() == true) {
            ConnectResult.Connected(
                provider = existing.provider,
                token = existing.token,
                descriptor = existing.descriptor,
                negotiation = existing.negotiation,
            )
        } else {
            connectAnyCandidate()
        }
    }

    /** Releases the token and unbinds. Safe to call repeatedly. */
    fun disconnect() {
        val active = synchronized(lock) {
            connection.also { connection = null }
        } ?: return
        active.alive.set(false)
        runCatching { active.provider.detach(active.token) }
        runCatching { context.unbindService(active.serviceConnection) }
    }

    /** Drops the connection after a transport-level failure (ticket 05 retries). */
    fun invalidate(reason: RcsUnavailableReason, detail: String? = null) {
        disconnect()
        availability.markUnavailable(reason, detail)
    }

    /**
     * Runs one Binder call and converts every failure into a typed [Result]. A
     * `DeadObjectException` invalidates the connection so the next [connect] rebinds.
     */
    fun <T> call(block: (provider: IRcsProvider, token: String) -> T): Result<T> {
        val active = synchronized(lock) { connection }
            ?: return Result.failure(IllegalStateException("not attached"))
        return runCatching { block(active.provider, active.token) }
            .onFailure { error ->
                if (error is DeadObjectException) {
                    invalidate(RcsUnavailableReason.DEAD_OBJECT, error.message)
                }
            }
    }

    /** True while a token is held and the Provider has not been invalidated. */
    fun isAttached(): Boolean = synchronized(lock) { connection?.alive?.get() == true }

    /** Appended-method capability from the negotiated layout (ticket 06). */
    fun supportsProviderMethod(name: String): Boolean =
        synchronized(lock) { connection?.negotiation?.supportsProviderMethod(name) == true }

    private suspend fun connectAnyCandidate(): ConnectResult {
        var found: ConnectResult.Connected? = null
        val candidates = registry.discover()
        val trusted = candidates.filter { it.trusted }
        var last: ConnectResult.Unavailable = ConnectResult.Unavailable(
            when {
                trusted.isNotEmpty() -> RcsUnavailableReason.BIND_FAILED
                candidates.isNotEmpty() -> RcsUnavailableReason.SIGNATURE_MISMATCH
                else -> RcsUnavailableReason.NOT_INSTALLED
            },
        )

        for (descriptor in trusted) {
            if (found != null) break
            when (val result = connectTo(descriptor)) {
                is ConnectResult.Connected -> found = result
                is ConnectResult.Unavailable -> last = result
            }
        }
        // Every failure was already published by `rejectBound`/`markUnavailable`, so this
        // republish is idempotent; the no-candidate reasons set `last` above.
        return found ?: last.also { availability.markUnavailable(it.reason, it.detail) }
    }

    private suspend fun connectTo(descriptor: RcsProviderDescriptor): ConnectResult {
        val bound = bind(descriptor.component)
        val provider = bound?.let {
            runCatching { IRcsProvider.Stub.asInterface(it.binder) }.getOrNull()
        }
        return when {
            bound == null -> ConnectResult.Unavailable(
                RcsUnavailableReason.BIND_FAILED,
                descriptor.packageName,
            )

            provider == null -> rejectBound(
                serviceConnection = bound.serviceConnection,
                context = context,
                availability = availability,
                reason = RcsUnavailableReason.BIND_FAILED,
                detail = "asInterface returned null",
            )

            else -> attachTo(bound, provider, descriptor)
        }
    }

    private fun attachTo(
        bound: BoundService,
        provider: IRcsProvider,
        descriptor: RcsProviderDescriptor,
    ): ConnectResult =
        when (val handshake = provider.performHandshake(callbackRouter.binder, descriptor)) {
            is ProviderHandshake.Rejected -> rejectBound(
                serviceConnection = bound.serviceConnection,
                context = context,
                availability = availability,
                reason = handshake.reason,
                detail = handshake.detail,
            )

            is ProviderHandshake.Ready -> {
                val active = ActiveConnection(
                    provider = provider,
                    token = handshake.token,
                    descriptor = descriptor,
                    negotiation = handshake.negotiation,
                    serviceConnection = bound.serviceConnection,
                )
                synchronized(lock) {
                    connection?.alive?.set(false)
                    connection = active
                }
                availability.markConnected(
                    label = handshake.providerLabel,
                    contractVersion = handshake.contractVersion,
                    provisioningSupported = handshake.negotiation.supportsProviderMethod(
                        "submitOtp",
                    ) && handshake.negotiation.supportsProviderMethod("submitTosConsent") &&
                        handshake.negotiation.supportsCallbackMethod("onTosRequired"),
                )
                ConnectResult.Connected(
                    provider,
                    handshake.token,
                    descriptor,
                    handshake.negotiation,
                )
            }
        }

    private suspend fun bind(component: ComponentName): BoundService? {
        val deferred = CompletableDeferred<IBinder?>()
        val settled = AtomicBoolean(false)

        fun settle(binder: IBinder?) {
            if (settled.compareAndSet(false, true)) deferred.complete(binder)
        }

        val serviceConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                settle(service)
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                settle(null)
                invalidate(RcsUnavailableReason.DEAD_OBJECT, name?.className)
            }

            override fun onBindingDied(name: ComponentName?) {
                settle(null)
                invalidate(RcsUnavailableReason.DEAD_OBJECT, name?.className)
            }
        }

        val intent = Intent(RcsContract.ACTION_BIND_RCS_PROVIDER).setComponent(component)
        val bound = runCatching {
            context.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        val binder = if (bound) {
            withTimeoutOrNull(connectTimeoutMillis) { deferred.await() }
        } else {
            null
        }
        if (bound && binder == null) {
            runCatching { context.unbindService(serviceConnection) }
        }
        return binder?.let { BoundService(it, serviceConnection) }
    }

    private class BoundService(
        val binder: IBinder,
        val serviceConnection: ServiceConnection,
    )

    private class ActiveConnection(
        val provider: IRcsProvider,
        val token: String,
        val descriptor: RcsProviderDescriptor,
        val negotiation: RcsContractLayout.Negotiation,
        val serviceConnection: ServiceConnection,
    ) {
        val alive = AtomicBoolean(true)
    }

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 5_000L
    }
}

/** Unbinds a rejected candidate and publishes the typed failure. */
private fun rejectBound(
    serviceConnection: ServiceConnection,
    context: Context,
    availability: RcsAvailabilityStore,
    reason: RcsUnavailableReason,
    detail: String?,
): ProviderTransport.ConnectResult.Unavailable {
    runCatching { context.unbindService(serviceConnection) }
    return markUnavailable(availability, reason, detail)
}

private fun markUnavailable(
    availability: RcsAvailabilityStore,
    reason: RcsUnavailableReason,
    detail: String?,
): ProviderTransport.ConnectResult.Unavailable {
    availability.markUnavailable(reason, detail)
    return ProviderTransport.ConnectResult.Unavailable(reason, detail)
}
