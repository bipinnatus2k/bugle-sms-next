package dev.bipinnatus.messaging.core.data.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.data.BugleDatabase
import dev.bipinnatus.messaging.core.data.LegacyDatabaseBridge
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.datastore.SubscriptionDataStore
import javax.inject.Singleton

/**
 * Y1(phase-3 Hilt 接线票):`:core:data` 的 Hilt 绑定,装入应用级单例图。
 *
 * **绑定面(Y1 票面)**:
 *  - [BugleDatabase]:@ApplicationContext 构造、@Singleton(Room 是 bugle_db 唯一 opener,
 *    ADR-0001;见下"双实例注意");
 *  - [MessagingDataStore]:应用级单例键值库,@Provides 走其文件缓存工厂 `create(context)`,
 *    DataStore 单文件单实例纪律由工厂自身维持(X3 语义不变);
 *  - [SubscriptionDataStore]:**不设 @Provides**——它是 per-subId 多例(每活跃订阅一个文件
 *    `buglesub_<subId>`),单例图表达不了"按 subId 取例";票面明确"per-subId 用工厂方法保留":
 *    消费方(Y2 引擎)继续用 `SubscriptionDataStore.create(context, subId)`(文件缓存保证同一
 *    订阅恒同例),待引擎票如需注入再以多绑定/工厂接口形态进图。
 *
 * **LegacyDatabaseBridge 不进图(有意)**:它是 static 桥——phase-2 X2 交付的 legacy 接缝,
 * 生产 bootstrap(`BugleApplication.bootstrapRoomDatabase` 后台线程)与测试
 * (`CharacterizationTestRule`)都直接静态调它,桥的生命周期 = 进程而非 Hilt 图;把它包成
 * @Provides 只会造出第二份可变状态入口,不改变任何调用点。待 Y3/Y4 翻转掉 legacy 调用面后,
 * 桥随之退役,更无需进图。
 *
 * **双实例注意(Y2 接线时必须收敛,登记于 y1-report)**:本图提供的 [BugleDatabase] 是
 * **惰性单例**(首个注入点才 build),build() 不开库;今天的生产 opener 仍是 bootstrap 线程
 * 创建的那个实例(其 [BugleDatabase] 对象不保留,只有裸句柄进 [LegacyDatabaseBridge])。
 * 在首个注入消费方落地(Y2 引擎)之前两者不会并存;届时 bootstrap 必须切换为从 Hilt 图取
 * 同一个实例再交棒(`Provider<BugleDatabase>` / bootstrap 移入图),避免同文件第二实例。
 * 在收敛前即使并存,两个实例同为 Room 味 schema + 同版本 + WAL,identity 校验恒过、无
 * legacy 味文件风险,是"欠优雅"而非"欠安全"。
 */
@Module
@InstallIn(SingletonComponent::class)
object DataModule {

    @Provides
    @Singleton
    fun bugleDatabase(@ApplicationContext context: Context): BugleDatabase =
        BugleDatabase.create(context)

    @Provides
    @Singleton
    fun messagingDataStore(@ApplicationContext context: Context): MessagingDataStore =
        MessagingDataStore.create(context)
}
