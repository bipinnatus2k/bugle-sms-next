package dev.bipinnatus.messaging.core.data.di

import android.content.Context
import dagger.hilt.android.EntryPointAccessors
import dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCase

/**
 * src(legacy Java 侧)访问 SMS 接收入库用例的单一入口(phase-3 Y4 翻转的接缝;与
 * [QueueEngineAccess] 同款纪律,见其 KDoc):
 *
 *  1. **生产**:[MessagingCoreEntryPoint] 从 `SingletonComponent` 单例图取
 *     [DataModule.receiveSmsUseCase] 装配的同一个 `@Singleton`(用例依赖的
 *     [LegacySmsReceiveOperations] 由 :app 的 Hilt 模块绑定——legacy `BugleDatabaseOperations.
 *     *InTransaction` 系列只能从 :app 侧触达,依赖方向恒为 `:app → :core:data`);
 *  2. **测试**:Robolectric 特征测试不用 Hilt,由测试支撑(ReceiveSmsTestHarness)把真实
 *     :app 适配器 + 真实网关构成的用例装进 [testOverride]。
 *
 * 图不可用且无 override 时**快速失败**(IllegalStateException):静默 no-op 会把"漏接"
 * 伪装成"接收正常"(丢短信)。
 */
object ReceiveSmsAccess {

    /** 测试注入位(Robolectric 特征测试);生产恒为 null。每测试须在 finally 清除。 */
    @Volatile
    var testOverride: ReceiveSmsUseCase? = null

    /** 旧码调用点用:`ReceiveSmsAccess.useCase(Factory.get().getApplicationContext()).receive(values)`。 */
    @JvmStatic
    fun useCase(context: Context): ReceiveSmsUseCase {
        testOverride?.let { return it }
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            MessagingCoreEntryPoint::class.java,
        ).receiveSmsUseCase()
    }

    /** 旧 ReceiveSmsMessageAction 的翻转调用点(两步合一,Java 侧免取中间对象)。 */
    @JvmStatic
    fun receiveSms(context: Context, messageValues: android.content.ContentValues):
        dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCaseResult =
        useCase(context).receive(messageValues)
}
