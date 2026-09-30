package dev.bipinnatus.messaging.core.data.di

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.LegacyDatabaseBridge
import dev.bipinnatus.messaging.core.data.queue.QueuePokeWorker
import dev.bipinnatus.messaging.core.domain.QueueEngine

/**
 * src(legacy Java 侧)访问队列引擎的单一入口(phase-3 Y3 绞杀翻转的接缝)。
 *
 * 旧 Action 类经 `new`/Parcel 构造、无法走构造注入,故对引擎的引用只有两条合法来路:
 *  1. **生产**:Hilt 单例图 — 经 [MessagingCoreEntryPoint] 从 `SingletonComponent` 取
 *     [DataModule.queueEngine] 装配的同一个 `@Singleton`(保证 bootstrap 交棒的
 *     [dev.bipinnatus.messaging.core.data.BugleDatabase] 与引擎持有的是同一实例,
 *     见 DataModule"双实例注意"与 y1-report §6);
 *  2. **测试**:Robolectric 特征测试不用 Hilt(CharacterizationTestApplication 是 no-op
 *     Application),由测试支撑(QueueEngineTestHarness)把建在**测试自身 Room 库**上的
 *     引擎装进 [testOverride]。
 *
 * 图不可用且无 override 时**快速失败**(IllegalStateException):静默 no-op 会把"漏接"
 * 伪装成"队列正常"。
 */
object QueueEngineAccess {

    /** 测试注入位(Robolectric 特征测试);生产恒为 null。每测试须在 finally 清除。 */
    @Volatile
    var testOverride: QueueEngine? = null

    /** 旧码调用点用:`QueueEngineAccess.engine(Factory.get().getApplicationContext())`。 */
    @JvmStatic
    fun engine(context: Context): QueueEngine {
        testOverride?.let { return it }
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            MessagingCoreEntryPoint::class.java,
        ).queueEngine()
    }

    /**
     * WM 回程扳机接线(y2-report §6.2 接线清单第 2 条):`QueuePokeWorker.onPoke = engine::poke`。
     * 钩子是进程生命周期静态;进程重建后由 BugleApplication 的 bootstrap 路径重新挂。
     * (收进本对象让 Java 调用方免写 `Function1`/`Unit` 适配。)
     */
    @JvmStatic
    fun hookPokeWorker(engine: dev.bipinnatus.messaging.core.data.queue.SendQueueEngine) {
        QueuePokeWorker.onPoke = engine::poke
    }

    /**
     * Y3 生产装配入口(BugleApplication bootstrap 线程、进程启动时调用一次):
     *  1. **双实例收敛**(y1-report §6 登记、Y3 落地):从单例图取 [BugleDatabase] 并交棒给
     *     legacy 桥——图、引擎、桥自此共享同一 Room 实例/同一 open,而非 bootstrap 再 create;
     *  2. 构造(惰性单例,不开库)并挂上引擎的 WM 回程扳机([hookPokeWorker])。
     *
     * 签名只含 android 框架类型(与 `LegacyDatabaseBridge.openAndSetHandle(context)` 同款
     * 纪律):Room/BugleDatabase 类型不进 :app 的编译类路径(:core:data 将 room-runtime
     * 收在 implementation)。
     */
    @JvmStatic
    fun wireQueueInfrastructureAtStartup(context: Context) {
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            MessagingCoreEntryPoint::class.java,
        )
        LegacyDatabaseBridge.openAndSetHandle(entryPoint.bugleDatabase())
        hookPokeWorker(entryPoint.sendQueueEngine())
    }
}

/**
 * 应用级 EntryPoint:非注入消费方(BugleApplication bootstrap、[QueueEngineAccess])从
 * `SingletonComponent` 单例图取绑定的窗口。与 [DataModule] 同图同单例。
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface MessagingCoreEntryPoint {
    /** 图内唯一 [dev.bipinnatus.messaging.core.data.BugleDatabase] 单例(bootstrap 交棒用)。 */
    fun bugleDatabase(): dev.bipinnatus.messaging.core.data.BugleDatabase

    /** 图内唯一队列引擎单例。 */
    fun queueEngine(): QueueEngine

    /**
     * 同一单例的实现形态(SendQueueEngine 的 [SendQueueEngine.poke] 是 WM 回程扳机接线点,
     * 不在 domain 接口上;BugleApplication 以方法引用挂 QueuePokeWorker.onPoke 用)。
     */
    fun sendQueueEngine(): dev.bipinnatus.messaging.core.data.queue.SendQueueEngine
}
