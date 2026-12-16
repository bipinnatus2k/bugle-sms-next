package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.data.db.MessageEntity
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.FailureReason
import dev.bipinnatus.messaging.arch.model.GateDecision
import dev.bipinnatus.messaging.arch.model.MessageProtocol
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.OutboxItem
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SendGate
import dev.bipinnatus.messaging.arch.model.SmsResultPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.util.UUID

/**
 * DB-as-queue send engine: prerequisite gate per row, per-subscription serial lane,
 * receipt-ledger settlement and crash reconciliation.
 */
class SendQueueEngine(
    private val db: ValidationDatabase,
    private val clock: EngineClock,
    private val snapshot: () -> PlatformSnapshot,
    private val transport: SmsTransport,
    private val gateway: TelephonyGateway,
    private val trigger: QueueTrigger,
    private val config: QueueConfig = QueueConfig(),
    private val processOwner: String = UUID.randomUUID().toString(),
) {
    private val outbox = db.outboxDao()
    private val messages = db.messageDao()
    private val settler = SendSettler(db, clock, gateway, trigger, config)
    private val receipts = SendReceiptProcessor(db, clock, settler, config)

    /** Heal in-flight rows left by a dead process/boot, then drain every pending lane. */
    suspend fun reconcile() {
        val snap = snapshot()
        val now = clock.nowMillis()
        for (row in outbox.inFlightRows()) {
            if (row.inFlightOwner == processOwner && row.inFlightBoot == snap.bootId) continue
            val uri = row.smsMessageUri
            if (uri != null) {
                receipts.settleIfComplete(uri, row.epoch, row.attemptId, now)
            }
            val fresh = outbox.findById(row.id) ?: continue
            if (fresh.status != MessageState.OUTGOING_SENDING.code &&
                fresh.status != MessageState.OUTGOING_RESENDING.code
            ) {
                continue
            }
            val nextAt = maxOf(now, row.lastAttemptAt + config.receiptGraceMs)
            val changed = outbox.markInterrupted(fresh.id, nextAt)
            if (changed > 0 && uri != null) {
                gateway.updateSmsStatus(uri, MessageState.OUTGOING_AWAITING_RETRY, now)
            }
        }
        drainAll()
    }

    /** Drain every pending subscription lane without healing in-flight rows first. */
    suspend fun drainAll() {
        for (subId in outbox.pendingSendSubIds()) {
            drain(subId)
        }
    }

    /** Drain one subscription lane in FIFO order, stopping at waits, backoff and in-flight. */
    suspend fun drain(subId: Int) {
        while (true) {
            val now = clock.nowMillis()
            val row = messages.peekQueuedForSub(subId) ?: break
            val item = row.toOutboxItem()
            if (now < item.nextAttemptAt) break
            val decision = SendGate.evaluate(
                item,
                snapshot(),
                now,
                config.resendWindowMs,
                config.downloadWindowMs,
            )
            when (decision) {
                is GateDecision.Expire -> {
                    val changed = outbox.markFailed(
                        row.id,
                        now,
                        MessageState.OUTGOING_FAILED.code,
                        decision.reason.name,
                    )
                    if (changed == 0) break
                    row.smsMessageUri?.let {
                        gateway.updateSmsStatus(it, MessageState.OUTGOING_FAILED, now)
                    }
                    continue
                }
                is GateDecision.Wait -> break
                GateDecision.Ready -> if (!dispatch(row)) break
            }
        }
    }

    /**
     * Executes one attempt for [row]: mirror sending status, claim the row atomically, arm
     * the receipt ledger, call the transport under timeout and settle from the receipts.
     * Returns false when the lane should stop (retry/wait/in-flight), true to continue.
     */
    suspend fun dispatch(row: MessageEntity): Boolean {
        val now = clock.nowMillis()
        val uri = row.smsMessageUri ?: return false
        val fromInitial = row.status == MessageState.OUTGOING_YET_TO_SEND.code
        val sendingState = if (fromInitial) {
            MessageState.OUTGOING_SENDING
        } else {
            MessageState.OUTGOING_RESENDING
        }
        if (!gateway.updateSmsStatus(uri, sendingState, now)) {
            outbox.markFailed(
                row.id,
                now,
                MessageState.OUTGOING_FAILED.code,
                FailureReason.TELEPHONY_LOST.name,
            )
            return true
        }
        val claimed = if (fromInitial) {
            outbox.markSending(row.id, now, processOwner, snapshot().bootId)
        } else {
            outbox.markResending(row.id, now, processOwner, snapshot().bootId)
        }
        if (claimed == 0) return false
        val fresh = outbox.findById(row.id) ?: return false
        receipts.arm(uri, fresh.epoch, fresh.attemptId, partsTotal = 1, now = now)
        val text = messages.partsForMessage(fresh.id).mapNotNull { it.text }.joinToString("")
        val request = SmsSendRequest(
            messageId = fresh.id,
            messageUri = uri,
            recipient = fresh.recipient,
            text = text,
            subId = fresh.routeSubId,
            epoch = fresh.epoch,
            attemptId = fresh.attemptId,
            partsTotal = 1,
        )
        val result = try {
            withTimeout(config.sendTimeoutMs) { transport.send(request) }
        } catch (e: TimeoutCancellationException) {
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val codes = result?.resultCodes
        if (result == null || result.timedOut || codes.isNullOrEmpty()) {
            settler.settleFailure(
                fresh,
                fresh.routeSubId,
                SmsResultPolicy.timeout(),
                fresh.retryStartTimestamp,
                now,
            )
        } else {
            if (codes.size > 1) {
                receipts.arm(uri, fresh.epoch, fresh.attemptId, partsTotal = codes.size, now = now)
            }
            codes.forEachIndexed { index, code ->
                receipts.onSentReceipt(uri, fresh.epoch, fresh.attemptId, index + 1, code, now)
            }
        }
        val after = outbox.findById(fresh.id) ?: return true
        return when (after.status) {
            MessageState.OUTGOING_YET_TO_SEND.code,
            MessageState.OUTGOING_SENDING.code,
            MessageState.OUTGOING_RESENDING.code,
            MessageState.OUTGOING_AWAITING_RETRY.code -> false
            else -> true
        }
    }

    private fun MessageEntity.toOutboxItem(): OutboxItem = OutboxItem(
        messageId = id,
        status = MessageState.fromCode(status) ?: MessageState.OUTGOING_YET_TO_SEND,
        protocol = MessageProtocol.fromCode(protocol),
        retryStartTimestamp = retryStartTimestamp,
        nextAttemptAt = nextAttemptAt,
        routeSubId = routeSubId,
        routeSimId = routeSimId,
        epoch = epoch,
        attemptId = attemptId,
        budgetUsed = budgetUsed,
        mmsExpiryMillis = mmsExpiry,
        smsMessageUri = smsMessageUri,
    )
}
