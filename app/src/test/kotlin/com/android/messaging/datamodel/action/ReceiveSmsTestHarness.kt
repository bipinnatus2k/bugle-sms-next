package com.android.messaging.datamodel.action

import com.android.messaging.CharacterizationTestRule
import com.android.messaging.datamodel.LegacySmsReceiveOperationsImpl
import dev.bipinnatus.messaging.core.data.TelephonySmsGatewayImpl
import dev.bipinnatus.messaging.core.data.di.ReceiveSmsAccess
import dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCase

/**
 * Y4 test harness: installs the REAL receive chain into [ReceiveSmsAccess.testOverride] —
 * the :app legacy adapter ([LegacySmsReceiveOperationsImpl], which calls the
 * BugleDatabaseOperations.*InTransaction series verbatim) plus the real ContentResolver
 * gateway — built directly on the characterization rule's own context and bridged bugle_db.
 * Robolectric tests run without Hilt (CharacterizationTestApplication), hence the override
 * seam (same discipline as [QueueEngineTestHarness] for the queue engine).
 *
 * No fakes on this path: the flipped ReceiveSmsMessageAction must drive the exact production
 * objects, so the referee (ReceiveSmsMessageActionCharacterizationTest) keeps asserting the
 * W1c end states unchanged.
 *
 * Every test MUST clear in finally / @After: [clear] uninstalls the override (ReceiveSmsAccess
 * fast-fails when neither override nor Hilt graph is present, so a stale override would mask a
 * broken seam in another test class).
 */
object ReceiveSmsTestHarness {

    @JvmStatic
    fun install(rule: CharacterizationTestRule) {
        ReceiveSmsAccess.testOverride = ReceiveSmsUseCase(
            legacy = LegacySmsReceiveOperationsImpl(),
            gateway = TelephonySmsGatewayImpl(rule.getApplicationContext()),
        )
    }

    @JvmStatic
    fun clear() {
        ReceiveSmsAccess.testOverride = null
    }
}
