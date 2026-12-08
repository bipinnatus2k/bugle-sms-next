package dev.bipinnatus.messaging.rcs.provider

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import dev.bipinnatus.messaging.core.rcs.contract.IRcsProvider
import dev.bipinnatus.messaging.core.rcs.contract.IRcsProviderCallback
import dev.bipinnatus.messaging.core.rcs.contract.RcsCallerCheck
import dev.bipinnatus.messaging.core.rcs.contract.RcsCallerVerdict
import dev.bipinnatus.messaging.core.rcs.contract.RcsCallerVerifier
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import dev.bipinnatus.messaging.core.rcs.contract.RcsContractLayout
import dev.bipinnatus.messaging.core.rcs.contract.RcsIncomingMessage
import dev.bipinnatus.messaging.core.rcs.contract.RcsOutgoingMessage
import dev.bipinnatus.messaging.core.rcs.contract.RcsProviderCaps
import dev.bipinnatus.messaging.core.rcs.contract.RcsSendResult
import dev.bipinnatus.messaging.core.rcs.contract.RcsSubInfo
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * The only exported surface of the Provider APK. Responsibilities are deliberately narrow:
 * AIDL adaptation, caller trust (three gates, via [RcsCallerCheck]), and token lifecycle.
 * All protocol behavior lives behind [RcsEngine].
 *
 * Tokens are in-memory only and die with the process; a client callback that dies without
 * calling `detach()` is cleaned up through `linkToDeath`.
 */
class RcsProviderService : Service() {

    /** Test seams: set before the service binds (Robolectric constructs it in `create()`). */
    internal var engineFactory: () -> RcsEngine = { FakeRcsEngine() }
    internal var callerCheckFactory: () -> RcsCallerCheck = {
        RcsCallerVerifier(packageManager, packageName)
    }

    private val sessions = ConcurrentHashMap<String, Session>()
    private val random = SecureRandom()

    private var engine: RcsEngine? = null

    private val callerCheck: RcsCallerCheck by lazy { callerCheckFactory() }

    private val bridge = object : RcsEngineCallback {
        override fun onRegistrationStateChanged(subId: Int, state: Int, reason: String?) {
            broadcast { it.onRegistrationStateChanged(subId, state, reason) }
        }

        override fun onProvisioningStateChanged(subId: Int, state: Int) {
            broadcast { it.onProvisioningStateChanged(subId, state) }
        }

        override fun onIncomingMessage(message: RcsIncomingMessage) {
            broadcast { it.onIncomingMessage(message) }
        }

        override fun onMessageStatus(messageId: String, status: Int, reason: String?) {
            broadcast { it.onMessageStatus(messageId, status, reason) }
        }

        override fun onOtpRequired(subId: Int) {
            broadcast { it.onOtpRequired(subId) }
        }

        override fun onTosRequired(subId: Int, tosId: String) {
            broadcast { it.onTosRequired(subId, tosId) }
        }
    }

    // The AIDL Stub dictates one override per contract method (12 at v2); this is the
    // generated-interface shape, not a size problem to split.
    @Suppress("TooManyFunctions")
    private val binder = object : IRcsProvider.Stub() {

        override fun getContractVersion(): Int = RcsContract.VERSION

        override fun getContractLayout(): String =
            RcsContractLayout.encode(RcsContractLayout.localLayout())

        override fun getProviderCaps(): RcsProviderCaps = RcsProviderCaps(
            providerLabel = getString(R.string.rcs_provider_name),
            contractVersion = RcsContract.VERSION,
            featureFlags = RcsContract.FEATURE_TEXT,
            priority = 0,
        )

        override fun attach(callback: IRcsProviderCallback?, desiredContractVersion: Int): String? {
            val verdict = callerCheck.verify(Binder.getCallingUid())
            val versionAccepted = desiredContractVersion in MIN_CONTRACT_VERSION..RcsContract.VERSION
            return if (verdict is RcsCallerVerdict.Allowed && callback != null && versionAccepted) {
                issueSession(callback)
            } else {
                null
            }
        }

        override fun detach(token: String?) {
            detachSession(token)
        }

        override fun startForSub(token: String?, info: RcsSubInfo?) {
            val activeEngine = engine ?: return
            if (sessionOf(token) == null || info == null) return
            activeEngine.startForSub(info)
        }

        override fun stopForSub(token: String?, subId: Int) {
            val activeEngine = engine ?: return
            if (sessionOf(token) == null) return
            activeEngine.stopForSub(subId)
        }

        override fun canServeSub(token: String?, info: RcsSubInfo?): Int {
            val activeEngine = engine
            return if (sessionOf(token) == null || info == null || activeEngine == null) {
                RcsContract.LINE_UNKNOWN
            } else {
                activeEngine.canServe(info)
            }
        }

        override fun sendText(token: String?, message: RcsOutgoingMessage?): RcsSendResult {
            val activeEngine = engine
            return if (sessionOf(token) == null || message == null || activeEngine == null) {
                RcsSendResult(false, RcsContract.REASON_NOT_ATTACHED, "no session")
            } else {
                activeEngine.sendText(message)
            }
        }

        override fun ackInboundMessages(token: String?, messageIds: Array<out String>?) {
            val activeEngine = engine ?: return
            if (sessionOf(token) == null) return
            activeEngine.ackInbound(messageIds?.toList().orEmpty())
        }

        override fun submitOtp(token: String?, subId: Int, otp: String?): RcsSendResult {
            val activeEngine = engine
            return if (sessionOf(token) == null || otp == null || activeEngine == null) {
                RcsSendResult(false, RcsContract.REASON_NOT_ATTACHED, "no session")
            } else {
                activeEngine.submitOtp(subId, otp)
            }
        }

        override fun submitTosConsent(
            token: String?,
            subId: Int,
            tosId: String?,
            accepted: Boolean,
        ): RcsSendResult {
            val activeEngine = engine
            return if (sessionOf(token) == null || tosId == null || activeEngine == null) {
                RcsSendResult(false, RcsContract.REASON_NOT_ATTACHED, "no session")
            } else {
                activeEngine.submitTosConsent(subId, tosId, accepted)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        engine = engineFactory().also { it.callback = bridge }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onUnbind(intent: Intent?): Boolean {
        sessions.keys.toList().forEach(::detachSession)
        return false
    }

    override fun onDestroy() {
        sessions.keys.toList().forEach(::detachSession)
        engine?.shutdown()
        engine = null
        super.onDestroy()
    }

    private fun issueSession(callback: IRcsProviderCallback): String {
        val token = issueToken()
        val recipient = IBinder.DeathRecipient { detachSession(token) }
        runCatching { callback.asBinder().linkToDeath(recipient, 0) }
        sessions[token] = Session(callback, recipient)
        return token
    }

    private fun sessionOf(token: String?): Session? = token?.let(sessions::get)

    private fun detachSession(token: String?) {
        val session = token?.let(sessions::remove) ?: return
        runCatching { session.callback.asBinder().unlinkToDeath(session.deathRecipient, 0) }
    }

    private fun issueToken(): String {
        val bytes = ByteArray(TOKEN_BYTES).also(random::nextBytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun broadcast(deliver: (IRcsProviderCallback) -> Unit) {
        sessions.values.forEach { session -> runCatching { deliver(session.callback) } }
    }

    private class Session(
        val callback: IRcsProviderCallback,
        val deathRecipient: IBinder.DeathRecipient,
    )

    private companion object {
        const val MIN_CONTRACT_VERSION = 1
        const val TOKEN_BYTES = 24
    }
}
