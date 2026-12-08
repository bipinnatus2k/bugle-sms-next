package dev.bipinnatus.messaging.core.data.di

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.data.rcs.RcsInboundPump

/**
 * Startup wiring for the inbound RCS pump (u12/03). `:app` calls [wireAtStartup] from
 * BugleApplication next to the queue-infrastructure wiring; tests bypass the Hilt graph
 * through [testOverride].
 */
object RcsInboundAccess {

    /** 测试注入位(Robolectric);生产恒为 null。 */
    @Volatile
    var testOverride: RcsInboundPump? = null

    @JvmStatic
    fun pump(context: Context): RcsInboundPump {
        testOverride?.let { return it }
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            RcsInboundEntryPoint::class.java,
        ).rcsInboundPump()
    }

    @JvmStatic
    fun wireAtStartup(context: Context) {
        pump(context).start()
    }
}

/** Narrow entry point so the Access object does not depend on the broad core entry point. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface RcsInboundEntryPoint {
    fun rcsInboundPump(): RcsInboundPump
}
