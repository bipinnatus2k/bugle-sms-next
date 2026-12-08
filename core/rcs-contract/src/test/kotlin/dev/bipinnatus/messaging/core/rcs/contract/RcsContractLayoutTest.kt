package dev.bipinnatus.messaging.core.rcs.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsContractLayoutTest {

    /**
     * Locks the positional AIDL layout against the frozen production copy. Insert/delete/
     * reorder flips this red while the wire is still compilable — the intended prompt to
     * either append (and bump [RcsContract.VERSION]) or consciously break the contract.
     */
    @Test
    fun providerLayout_matchesFrozenV1() {
        assertEquals(
            RcsContractLayout.PROVIDER_LAYOUT,
            RcsContractLayout.methodNames(IRcsProvider.Stub::class.java),
        )
    }

    @Test
    fun callbackLayout_matchesFrozenV1() {
        assertEquals(
            RcsContractLayout.CALLBACK_LAYOUT,
            RcsContractLayout.methodNames(IRcsProviderCallback.Stub::class.java),
        )
    }

    @Test
    fun localLayout_isAnchoredToFrozenLayout() {
        assertEquals(
            RcsContractLayout.Layout(RcsContractLayout.PROVIDER_LAYOUT, RcsContractLayout.CALLBACK_LAYOUT),
            RcsContractLayout.localLayout(),
        )
    }

    @Test
    fun encodeDecode_roundTrips() {
        val layout = RcsContractLayout.Layout(
            providerMethods = RcsContractLayout.PROVIDER_LAYOUT,
            callbackMethods = RcsContractLayout.CALLBACK_LAYOUT,
        )
        assertEquals(layout, RcsContractLayout.decode(RcsContractLayout.encode(layout)))
    }

    @Test
    fun decode_rejectsMalformedOrEmptyDescriptors() {
        assertNull(RcsContractLayout.decode(null))
        assertNull(RcsContractLayout.decode(""))
        assertNull(RcsContractLayout.decode("provider=a,b"))
        assertNull(RcsContractLayout.decode("provider=;callback=b"))
        assertNull(RcsContractLayout.decode("garbage"))
    }

    @Test
    fun negotiate_acceptsOlderProviderPrefix_newAppKnowsAppendedMethod() {
        // Simulate a v3 app: the current v2 layout plus one future method.
        val local = RcsContractLayout.Layout(
            providerMethods = RcsContractLayout.PROVIDER_LAYOUT + "futureMethod",
            callbackMethods = RcsContractLayout.CALLBACK_LAYOUT + "futureCallback",
        )
        val remote = currentLayout()

        val negotiation = RcsContractLayout.negotiate(remote, local)

        assertNotNull(negotiation)
        assertEquals(RcsContractLayout.PROVIDER_LAYOUT, negotiation!!.providerMethods)
        assertEquals(RcsContractLayout.CALLBACK_LAYOUT, negotiation.callbackMethods)
        assertTrue(negotiation.supportsProviderMethod("sendText"))
        assertTrue("v2 methods are within the negotiated prefix", negotiation.supportsProviderMethod("submitOtp"))
        assertFalse(negotiation.supportsProviderMethod("futureMethod"))
        assertFalse(negotiation.supportsCallbackMethod("futureCallback"))
    }

    @Test
    fun negotiate_acceptsNewerProviderAppend_oldAppIgnoresUnknownTail() {
        val remote = RcsContractLayout.Layout(
            providerMethods = RcsContractLayout.PROVIDER_LAYOUT + "futureMethod",
            callbackMethods = RcsContractLayout.CALLBACK_LAYOUT + "futureCallback",
        )

        val negotiation = RcsContractLayout.negotiate(remote, currentLayout())

        assertNotNull(negotiation)
        assertEquals(RcsContractLayout.PROVIDER_LAYOUT, negotiation!!.providerMethods)
        assertEquals(RcsContractLayout.CALLBACK_LAYOUT, negotiation.callbackMethods)
        assertFalse(negotiation.supportsProviderMethod("futureMethod"))
    }

    @Test
    fun negotiate_rejectsInsertedMethod() {
        val remote = RcsContractLayout.Layout(
            providerMethods = listOf("getContractVersion", "injected", "getContractLayout"),
            callbackMethods = RcsContractLayout.CALLBACK_LAYOUT,
        )
        assertNull(RcsContractLayout.negotiate(remote, currentLayout()))
    }

    @Test
    fun negotiate_rejectsReorderedMethods() {
        val reordered = RcsContractLayout.PROVIDER_LAYOUT.toMutableList().apply {
            val first = removeAt(0)
            add(1, first)
        }
        val remote = RcsContractLayout.Layout(
            providerMethods = reordered,
            callbackMethods = RcsContractLayout.CALLBACK_LAYOUT,
        )
        assertNull(RcsContractLayout.negotiate(remote, currentLayout()))
    }

    @Test
    fun negotiate_rejectsMissingOrSilentSide() {
        assertNull(RcsContractLayout.negotiate(null, currentLayout()))
        assertNull(
            RcsContractLayout.negotiate(
                RcsContractLayout.Layout(emptyList(), RcsContractLayout.CALLBACK_LAYOUT),
                currentLayout(),
            ),
        )
    }

    @Test
    fun negotiatedVersion_takesMinimumAndClampsNegative() {
        assertEquals(1, RcsContractLayout.negotiatedVersion(remoteVersion = 1))
        assertEquals(0, RcsContractLayout.negotiatedVersion(remoteVersion = 0))
        assertEquals(
            0,
            RcsContractLayout.negotiatedVersion(remoteVersion = 99, localVersion = -1),
        )
    }

    private fun currentLayout() = RcsContractLayout.Layout(
        providerMethods = RcsContractLayout.PROVIDER_LAYOUT,
        callbackMethods = RcsContractLayout.CALLBACK_LAYOUT,
    )
}
