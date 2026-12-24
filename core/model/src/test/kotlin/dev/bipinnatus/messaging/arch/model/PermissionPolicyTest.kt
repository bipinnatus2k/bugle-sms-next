package dev.bipinnatus.messaging.arch.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionPolicyTest {

    private fun item(protocol: MessageProtocol = MessageProtocol.SMS) = OutboxItem(
        messageId = 1L,
        status = MessageState.OUTGOING_YET_TO_SEND,
        protocol = protocol,
        retryStartTimestamp = 1_000L,
        nextAttemptAt = 1_000L,
        routeSubId = 0,
        routeSimId = "sim-A",
    )

    private val baseSnapshot = PlatformSnapshot(
        activeSims = listOf(SimIdentity(0, "sim-A")),
        permissions = PermissionSnapshot(smsSend = true, smsReceive = true),
    )

    @Test
    fun sendGate_missingSendPermissionWaitsPermissionDenied() {
        val snapshot = baseSnapshot.copy(permissions = baseSnapshot.permissions.copy(smsSend = false))
        val decision = SendGate.evaluate(item(), snapshot, now = 2_000L)
        assertEquals(GateDecision.Wait(FailureReason.PERMISSION_DENIED), decision)
    }

    @Test
    fun sendGate_permissionCheckPrecedesExpiryAndWindow() {
        val snapshot = baseSnapshot.copy(permissions = baseSnapshot.permissions.copy(smsSend = false))
        val expired = item().copy(retryStartTimestamp = 0L)
        val decision = SendGate.evaluate(expired, snapshot, now = 10_000_000L)
        assertEquals(GateDecision.Wait(FailureReason.PERMISSION_DENIED), decision)
    }

    @Test
    fun sendGate_explicitPermissionOverride() {
        val snapshot = baseSnapshot.copy(permissions = baseSnapshot.permissions.copy(smsSend = false))
        assertEquals(
            GateDecision.Ready,
            SendGate.evaluate(item(), snapshot, now = 2_000L, permissionGranted = true),
        )
        assertEquals(
            GateDecision.Wait(FailureReason.PERMISSION_DENIED),
            SendGate.evaluate(item(), baseSnapshot, now = 2_000L, permissionGranted = false),
        )
    }

    @Test
    fun sendGate_receivePermissionDoesNotBlockSendGateByDefault() {
        val snapshot = baseSnapshot.copy(permissions = baseSnapshot.permissions.copy(smsReceive = false))
        assertEquals(GateDecision.Ready, SendGate.evaluate(item(), snapshot, now = 2_000L))
    }

    @Test
    fun capabilities_requirePermissions() {
        assertTrue(baseSnapshot.canMutateMessages())
        assertTrue(baseSnapshot.canReceiveMessages())
        assertFalse(
            baseSnapshot.copy(permissions = baseSnapshot.permissions.copy(smsSend = false))
                .canMutateMessages(),
        )
        assertFalse(
            baseSnapshot.copy(permissions = baseSnapshot.permissions.copy(smsReceive = false))
                .canReceiveMessages(),
        )
    }

    @Test
    fun sendGate_lockedDeviceWaitsWithoutBudgetAndBlocksMutation() {
        val locked = baseSnapshot.copy(lockState = LockState.LOCKED)
        val expired = item().copy(retryStartTimestamp = 0L)
        assertEquals(
            GateDecision.Wait(FailureReason.DEVICE_LOCKED),
            SendGate.evaluate(expired, locked, now = 10_000_000L),
        )
        assertEquals(
            GateDecision.Wait(FailureReason.DEVICE_LOCKED),
            SendGate.evaluate(item(), locked, now = 2_000L),
        )
        assertFalse(locked.canMutateMessages())
        assertEquals(
            GateDecision.Ready,
            SendGate.evaluate(item(), baseSnapshot, now = 2_000L),
        )
    }
}
