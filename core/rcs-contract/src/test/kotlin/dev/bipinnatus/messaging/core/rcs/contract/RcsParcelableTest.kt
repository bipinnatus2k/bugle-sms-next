package dev.bipinnatus.messaging.core.rcs.contract

import android.os.Parcel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsParcelableTest {

    @Test
    fun outgoingMessage_roundTripsThroughParcel() {
        val original = RcsOutgoingMessage(
            messageId = "message-1",
            subId = 7,
            toUri = "+8613800000000",
            contentType = "text/plain",
            body = "hello",
            groupId = null,
        )
        val parcel = Parcel.obtain()
        try {
            parcel.writeParcelable(original, 0)
            parcel.setDataPosition(0)
            val restored = parcel.readParcelable<RcsOutgoingMessage>(
                RcsOutgoingMessage::class.java.classLoader,
            )
            assertEquals(original, restored)
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun incomingMessage_roundTripsThroughParcel() {
        val original = RcsIncomingMessage(
            messageId = "message-2",
            subId = 7,
            fromUri = "+8613800000001",
            contentType = "text/plain",
            body = "reply",
            serverTimestampMillis = 1234L,
            groupId = "group-1",
        )
        val parcel = Parcel.obtain()
        try {
            parcel.writeParcelable(original, 0)
            parcel.setDataPosition(0)
            val restored = parcel.readParcelable<RcsIncomingMessage>(
                RcsIncomingMessage::class.java.classLoader,
            )
            assertEquals(original, restored)
        } finally {
            parcel.recycle()
        }
    }
}
