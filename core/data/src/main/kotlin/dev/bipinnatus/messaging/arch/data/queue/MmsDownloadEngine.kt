package dev.bipinnatus.messaging.arch.data.queue

import dev.bipinnatus.messaging.arch.data.db.MessageEntity
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.FailureReason
import dev.bipinnatus.messaging.arch.model.GateDecision
import dev.bipinnatus.messaging.arch.model.MessageProtocol
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.MmsErrorKind
import dev.bipinnatus.messaging.arch.model.MmsFailurePolicy
import dev.bipinnatus.messaging.arch.model.OutboxItem
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SendGate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

data class MmsDownloadRequest(
    val messageId: Long,
    val contentLocation: String?,
    val subId: Int,
    val autoDownload: Boolean,
)

data class MmsDownloadResult(
    val errorKind: MmsErrorKind = MmsErrorKind.NONE,
    val rawStatus: Int = 0,
    /** True only for transport-level failures; carrier rejections must not degrade. */
    val transportFailure: Boolean = false,
)

fun interface MmsDownloadTransport {
    suspend fun download(request: MmsDownloadRequest): MmsDownloadResult
}

/**
 * MMS download lane: placeholder row is visible first; prerequisite gate (expiry, window,
 * SIM identity, network) is evaluated before every attempt; transient failures retry with
 * backoff inside the window; permanent failures terminate; an interrupted download heals
 * back to a retry/manual state instead of being blanket-failed.
 */
class MmsDownloadEngine(
    private val db: ValidationDatabase,
    private val clock: EngineClock,
    private val snapshot: () -> PlatformSnapshot,
    private val primary: MmsDownloadTransport,
    private val fallback: MmsDownloadTransport? = null,
    private val trigger: QueueTrigger,
    private val config: QueueConfig = QueueConfig(),
    private val processOwner: String = UUID.randomUUID().toString(),
) {
    private val outbox = db.outboxDao()

    suspend fun reconcile() {
        val snap = snapshot()
        val now = clock.nowMillis()
        for (row in outbox.inFlightDownloadRows()) {
            if (row.inFlightOwner == processOwner && row.inFlightBoot == snap.bootId) continue
            when (row.status) {
                MessageState.INCOMING_AUTO_DOWNLOADING.code -> {
                    val nextAt = maxOf(now, row.lastAttemptAt + config.receiptGraceMs)
                    outbox.markDownloadRetry(
                        row.id,
                        MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD.code,
                        nextAt,
                        row.budgetUsed,
                        FailureReason.INTERRUPTED.name,
                    )
                }
                MessageState.INCOMING_MANUAL_DOWNLOADING.code -> outbox.markManualWaiting(row.id, now)
            }
        }
        drainAll()
    }

    suspend fun drainAll() {
        for (subId in outbox.pendingDownloadSubIds()) {
            drain(subId)
        }
    }

    suspend fun drain(subId: Int) {
        while (true) {
            val now = clock.nowMillis()
            val row = outbox.peekDownloadForSub(subId) ?: break
            if (now < row.nextAttemptAt) break
            val item = OutboxItem(
                messageId = row.id,
                status = MessageState.fromCode(row.status) ?: MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD,
                protocol = MessageProtocol.MMS,
                retryStartTimestamp = row.retryStartTimestamp,
                nextAttemptAt = row.nextAttemptAt,
                routeSubId = row.routeSubId,
                routeSimId = row.routeSimId,
                epoch = row.epoch,
                attemptId = row.attemptId,
                budgetUsed = row.budgetUsed,
                mmsExpiryMillis = row.mmsExpiry,
                smsMessageUri = row.smsMessageUri,
            )
            when (
                val decision = SendGate.evaluate(
                    item,
                    snapshot(),
                    now,
                    config.resendWindowMs,
                    config.downloadWindowMs,
                    permissionGranted = snapshot().permissions.smsReceive,
                )
            ) {
                is GateDecision.Expire -> {
                    val terminal = if (decision.reason == FailureReason.MMS_EXPIRED) {
                        MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE.code
                    } else {
                        MessageState.INCOMING_DOWNLOAD_FAILED.code
                    }
                    outbox.markDownloadTerminal(row.id, terminal, decision.reason.name)
                    continue
                }
                is GateDecision.Wait -> break
                GateDecision.Ready -> if (!dispatch(row)) break
            }
        }
    }

    private suspend fun dispatch(row: MessageEntity): Boolean {
        val now = clock.nowMillis()
        val auto = row.status == MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD.code
        val downloadingStatus = if (auto) {
            MessageState.INCOMING_AUTO_DOWNLOADING.code
        } else {
            MessageState.INCOMING_MANUAL_DOWNLOADING.code
        }
        val claimed = outbox.markDownloading(
            row.id,
            downloadingStatus,
            processOwner,
            snapshot().bootId,
            now,
        )
        if (claimed == 0) return false

        val request = MmsDownloadRequest(row.id, row.smsMessageUri, row.routeSubId, auto)
        var result = runDownload(primary, request)
        val fallbackTransport = fallback
        if (result.errorKind != MmsErrorKind.NONE &&
            fallbackTransport != null &&
            MmsFailurePolicy.shouldFallback(result.transportFailure)
        ) {
            result = runDownload(fallbackTransport, request)
        }

        if (result.errorKind == MmsErrorKind.NONE) {
            outbox.markDownloadComplete(row.id, now)
            return true
        }

        val budget = row.budgetUsed + 1
        val inWindow = now - row.retryStartTimestamp < config.downloadWindowMs
        val retryable = result.errorKind == MmsErrorKind.AUTO_RETRY && inWindow && budget <= config.maxSendRetries
        if (retryable) {
            val retryStatus = if (auto) {
                MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD.code
            } else {
                MessageState.INCOMING_RETRYING_MANUAL_DOWNLOAD.code
            }
            val delay = dev.bipinnatus.messaging.arch.model.RetryLimits.backoffDelayMs(budget)
            outbox.markDownloadRetry(
                row.id,
                retryStatus,
                now + delay,
                budget,
                FailureReason.MMS_TRANSIENT.name,
            )
            trigger.pokeAfter(delay, row.routeSubId)
            return false
        }
        val terminal = if (result.errorKind == MmsErrorKind.NO_RETRY) {
            MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE.code
        } else {
            MessageState.INCOMING_DOWNLOAD_FAILED.code
        }
        val reason = when {
            !inWindow -> FailureReason.WINDOW_EXPIRED
            result.errorKind == MmsErrorKind.NO_RETRY -> FailureReason.MMS_PERMANENT
            budget > config.maxSendRetries -> FailureReason.MMS_PERMANENT
            else -> FailureReason.MMS_PERMANENT
        }
        outbox.markDownloadTerminal(row.id, terminal, reason.name)
        return true
    }

    private suspend fun runDownload(
        transport: MmsDownloadTransport,
        request: MmsDownloadRequest,
    ): MmsDownloadResult = try {
        withTimeout(config.sendTimeoutMs) { transport.download(request) }
    } catch (e: TimeoutCancellationException) {
        MmsDownloadResult(MmsErrorKind.AUTO_RETRY, transportFailure = true)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MmsDownloadResult(MmsErrorKind.AUTO_RETRY, transportFailure = true)
    }
}
