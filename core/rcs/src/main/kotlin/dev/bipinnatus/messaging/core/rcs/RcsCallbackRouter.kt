package dev.bipinnatus.messaging.core.rcs

import dev.bipinnatus.messaging.core.domain.RcsEvent
import dev.bipinnatus.messaging.core.domain.RcsIncoming
import dev.bipinnatus.messaging.core.rcs.contract.IRcsProviderCallback
import dev.bipinnatus.messaging.core.rcs.contract.RcsIncomingMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Adapts the Provider's `oneway` AIDL callback into domain events. Binder threads must
 * never run app logic, so every callback is posted onto [scope]; the buffer is bounded
 * and drops the oldest event under pressure (ticket 03's re-delivery is the safety net:
 * an ack is only sent after commit, so a dropped event is re-sent by the Provider).
 */
class RcsCallbackRouter(private val scope: CoroutineScope) {

    private val mutableEvents = MutableSharedFlow<RcsEvent>(
        replay = 0,
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val events: Flow<RcsEvent> = mutableEvents.asSharedFlow()

    /** The binder object handed to `IRcsProvider.attach()`. */
    val binder: IRcsProviderCallback.Stub = object : IRcsProviderCallback.Stub() {
        override fun onRegistrationStateChanged(subId: Int, state: Int, reason: String?) {
            emit(RcsEvent.Registration(subId, RcsContractMapper.registrationState(state), reason))
        }

        override fun onProvisioningStateChanged(subId: Int, state: Int) {
            emit(RcsEvent.Provisioning(subId, RcsContractMapper.provisioningState(state)))
        }

        override fun onIncomingMessage(message: RcsIncomingMessage?) {
            val incoming = message?.toDomain() ?: return
            emit(RcsEvent.Incoming(incoming))
        }

        override fun onMessageStatus(messageId: String?, status: Int, reason: String?) {
            val id = messageId ?: return
            emit(RcsEvent.Status(id, RcsContractMapper.messageStatus(status), reason))
        }

        override fun onOtpRequired(subId: Int) {
            emit(RcsEvent.OtpRequired(subId))
        }

        override fun onTosRequired(subId: Int, tosId: String?) {
            emit(RcsEvent.TosRequired(subId, tosId.orEmpty()))
        }
    }

    private fun emit(event: RcsEvent) {
        scope.launch { mutableEvents.emit(event) }
    }

    private fun RcsIncomingMessage.toDomain() = RcsIncoming(
        messageId = messageId,
        subId = subId,
        from = fromUri,
        contentType = contentType,
        body = body,
        timestampMillis = serverTimestampMillis,
        groupId = groupId,
    )

    private companion object {
        const val EVENT_BUFFER = 64
    }
}
