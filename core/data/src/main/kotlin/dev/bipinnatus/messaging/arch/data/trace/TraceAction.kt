package dev.bipinnatus.messaging.arch.data.trace

import dev.bipinnatus.messaging.arch.model.PlatformSnapshot

/**
 * External inputs to the system under test. A journal is an ordered list of these;
 * replaying the same actions from the same initial state must yield identical state.
 */
sealed interface TraceAction {
    val kind: String
    fun payload(): Map<String, String>

    data class Incoming(
        val threadId: Long,
        val sender: String,
        val body: String,
        val receivedAt: Long,
        val subId: Int,
        val uri: String,
        val intercepted: Boolean = false,
        val suppressAlert: Boolean = false,
    ) : TraceAction {
        override val kind: String get() = "INCOMING"
        override fun payload(): Map<String, String> = mapOf(
            "threadId" to threadId.toString(),
            "sender" to sender,
            "body" to body,
            "receivedAt" to receivedAt.toString(),
            "subId" to subId.toString(),
            "uri" to uri,
            "intercepted" to intercepted.toString(),
            "suppressAlert" to suppressAlert.toString(),
        )
    }

    data class Send(
        val conversationId: Long,
        val body: String,
        val subId: Int,
        val simId: String,
        val protocol: Int = 0,
        val mmsExpiry: Long? = null,
        val recipient: String? = null,
    ) : TraceAction {
        override val kind: String get() = "SEND"
        override fun payload(): Map<String, String> = buildMap {
            put("conversationId", conversationId.toString())
            put("body", body)
            put("subId", subId.toString())
            put("simId", simId)
            put("protocol", protocol.toString())
            put("mmsExpiry", mmsExpiry?.toString() ?: "")
            put("recipient", recipient ?: "")
        }
    }

    data class SetSnapshot(val snapshot: PlatformSnapshot) : TraceAction {
        override val kind: String get() = "SET_SNAPSHOT"
        override fun payload(): Map<String, String> = mapOf("snapshot" to SnapshotCodec.encode(snapshot))
    }

    data class SetTransportMode(val mode: String) : TraceAction {
        override val kind: String get() = "SET_TRANSPORT_MODE"
        override fun payload(): Map<String, String> = mapOf("mode" to mode)
    }

    data class SetGatewayFail(val fail: Boolean) : TraceAction {
        override val kind: String get() = "SET_GATEWAY_FAIL"
        override fun payload(): Map<String, String> = mapOf("fail" to fail.toString())
    }

    data class Receipt(
        val uri: String,
        val epoch: Int,
        val attemptId: Int,
        val partId: Int,
        val code: Int,
    ) : TraceAction {
        override val kind: String get() = "RECEIPT"
        override fun payload(): Map<String, String> = mapOf(
            "uri" to uri,
            "epoch" to epoch.toString(),
            "attemptId" to attemptId.toString(),
            "partId" to partId.toString(),
            "code" to code.toString(),
        )
    }

    data class DeliveryReport(
        val uri: String,
        val resultCode: Int,
        val format: String?,
    ) : TraceAction {
        override val kind: String get() = "DELIVERY_REPORT"
        override fun payload(): Map<String, String> = mapOf(
            "uri" to uri,
            "resultCode" to resultCode.toString(),
            "format" to (format ?: ""),
        )
    }

    data class Resend(val messageId: Long) : TraceAction {
        override val kind: String get() = "RESEND"
        override fun payload(): Map<String, String> = mapOf("messageId" to messageId.toString())
    }

    data class MarkRead(val conversationId: Long) : TraceAction {
        override val kind: String get() = "MARK_READ"
        override fun payload(): Map<String, String> = mapOf("conversationId" to conversationId.toString())
    }

    data class MarkSeen(val conversationId: Long) : TraceAction {
        override val kind: String get() = "MARK_SEEN"
        override fun payload(): Map<String, String> = mapOf("conversationId" to conversationId.toString())
    }

    data class Dismiss(val conversationId: Long) : TraceAction {
        override val kind: String get() = "DISMISS"
        override fun payload(): Map<String, String> = mapOf("conversationId" to conversationId.toString())
    }

    data object Reconcile : TraceAction {
        override val kind: String get() = "RECONCILE"
        override fun payload(): Map<String, String> = emptyMap()
    }

    data class AdvanceClock(val ms: Long) : TraceAction {
        override val kind: String get() = "ADVANCE_CLOCK"
        override fun payload(): Map<String, String> = mapOf("ms" to ms.toString())
    }

    data object ProcessKill : TraceAction {
        override val kind: String get() = "PROCESS_KILL"
        override fun payload(): Map<String, String> = emptyMap()
    }

    data object Reboot : TraceAction {
        override val kind: String get() = "REBOOT"
        override fun payload(): Map<String, String> = emptyMap()
    }

    /** Simulates a process dying between markSending and settlement (row left in-flight). */
    data class InterruptInFlight(val messageId: Long) : TraceAction {
        override val kind: String get() = "INTERRUPT_IN_FLIGHT"
        override fun payload(): Map<String, String> = mapOf("messageId" to messageId.toString())
    }

    data class ProviderAdd(
        val id: Long,
        val threadId: Long,
        val address: String,
        val body: String,
        val dateMillis: Long,
        val subId: Int,
    ) : TraceAction {
        override val kind: String get() = "PROVIDER_ADD"
        override fun payload(): Map<String, String> = mapOf(
            "id" to id.toString(),
            "threadId" to threadId.toString(),
            "address" to address,
            "body" to body,
            "dateMillis" to dateMillis.toString(),
            "subId" to subId.toString(),
        )
    }

    data object Sync : TraceAction {
        override val kind: String get() = "SYNC"
        override fun payload(): Map<String, String> = emptyMap()
    }

    data object ReconcileUnlock : TraceAction {
        override val kind: String get() = "RECONCILE_UNLOCK"
        override fun payload(): Map<String, String> = emptyMap()
    }

    companion object {
        fun fromEvent(kind: String, p: Map<String, String>): TraceAction? = when (kind) {
            "INCOMING" -> Incoming(
                threadId = p.getValue("threadId").toLong(),
                sender = p.getValue("sender"),
                body = p.getValue("body"),
                receivedAt = p.getValue("receivedAt").toLong(),
                subId = p.getValue("subId").toInt(),
                uri = p.getValue("uri"),
                intercepted = p["intercepted"]?.toBoolean() ?: false,
                suppressAlert = p["suppressAlert"]?.toBoolean() ?: false,
            )
            "SEND" -> Send(
                conversationId = p.getValue("conversationId").toLong(),
                body = p.getValue("body"),
                subId = p.getValue("subId").toInt(),
                simId = p.getValue("simId"),
                protocol = p["protocol"]?.toInt() ?: 0,
                mmsExpiry = p["mmsExpiry"]?.takeIf { it.isNotEmpty() }?.toLong(),
                recipient = p["recipient"]?.takeIf { it.isNotEmpty() },
            )
            "SET_SNAPSHOT" -> SetSnapshot(SnapshotCodec.decode(p.getValue("snapshot")))
            "SET_TRANSPORT_MODE" -> SetTransportMode(p.getValue("mode"))
            "SET_GATEWAY_FAIL" -> SetGatewayFail(p.getValue("fail").toBoolean())
            "RECEIPT" -> Receipt(
                uri = p.getValue("uri"),
                epoch = p.getValue("epoch").toInt(),
                attemptId = p.getValue("attemptId").toInt(),
                partId = p.getValue("partId").toInt(),
                code = p.getValue("code").toInt(),
            )
            "DELIVERY_REPORT" -> DeliveryReport(
                uri = p.getValue("uri"),
                resultCode = p.getValue("resultCode").toInt(),
                format = p["format"]?.takeIf { it.isNotEmpty() },
            )
            "RESEND" -> Resend(p.getValue("messageId").toLong())
            "MARK_READ" -> MarkRead(p.getValue("conversationId").toLong())
            "MARK_SEEN" -> MarkSeen(p.getValue("conversationId").toLong())
            "DISMISS" -> Dismiss(p.getValue("conversationId").toLong())
            "RECONCILE" -> Reconcile
            "ADVANCE_CLOCK" -> AdvanceClock(p.getValue("ms").toLong())
            "PROCESS_KILL" -> ProcessKill
            "REBOOT" -> Reboot
            "INTERRUPT_IN_FLIGHT" -> InterruptInFlight(p.getValue("messageId").toLong())
            "PROVIDER_ADD" -> ProviderAdd(
                id = p.getValue("id").toLong(),
                threadId = p.getValue("threadId").toLong(),
                address = p.getValue("address"),
                body = p.getValue("body"),
                dateMillis = p.getValue("dateMillis").toLong(),
                subId = p.getValue("subId").toInt(),
            )
            "SYNC" -> Sync
            "RECONCILE_UNLOCK" -> ReconcileUnlock
            else -> null
        }
    }
}
