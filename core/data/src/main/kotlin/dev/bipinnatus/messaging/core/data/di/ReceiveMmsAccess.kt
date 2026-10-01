package dev.bipinnatus.messaging.core.data.di

import android.content.Context
import dagger.hilt.android.EntryPointAccessors
import dev.bipinnatus.messaging.core.data.mms.ReceiveMmsOutcome
import dev.bipinnatus.messaging.core.data.mms.ReceiveMmsUseCase

/**
 * src(legacy Java 侧)访问 MMS 接收入库用例的单一入口(phase-4 Z2 接收翻转的接缝;与
 * [ReceiveSmsAccess]/[QueueEngineAccess] 同款纪律,见其 KDoc):
 *
 *  1. **生产**:[MessagingCoreEntryPoint] 从 `SingletonComponent` 单例图取
 *     [DataModule.receiveMmsUseCase] 装配的同一个 `@Singleton`(用例依赖的
 *     [dev.bipinnatus.messaging.core.data.mms.LegacyMmsOperations] 由 :app 的 Hilt 模块
 *     绑定——占位行事务/最终落行只能从 :app 侧触达,依赖方向恒为 `:app → :core:data`);
 *  2. **测试**:Robolectric 测试不用 Hilt,把用例链装进 [testOverride]。
 *
 * 图不可用且无 override 时**快速失败**(IllegalStateException):静默 no-op 会把"漏接"
 * 伪装成"接收正常"(丢彩信)。
 */
object ReceiveMmsAccess {

    /** 测试注入位(Robolectric 测试);生产恒为 null。每测试须在 finally 清除。 */
    @Volatile
    var testOverride: ReceiveMmsUseCase? = null

    /** 旧码调用点用:`ReceiveMmsAccess.useCase(Factory.get().getApplicationContext())`。 */
    @JvmStatic
    fun useCase(context: Context): ReceiveMmsUseCase {
        testOverride?.let { return it }
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            MessagingCoreEntryPoint::class.java,
        ).receiveMmsUseCase()
    }

    /** 旧 ReceiveMmsMessageAction 的翻转调用点(两步合一,Java 侧免取中间对象)。 */
    @JvmStatic
    fun receiveMms(context: Context, subId: Int, pushData: ByteArray): ReceiveMmsOutcome =
        useCase(context).receive(subId, pushData)
}
