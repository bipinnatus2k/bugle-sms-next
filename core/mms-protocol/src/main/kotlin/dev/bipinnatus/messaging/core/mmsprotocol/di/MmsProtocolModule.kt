package dev.bipinnatus.messaging.core.mmsprotocol.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.MmsTransport
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduFacade
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduPersisterBridge
import dev.bipinnatus.messaging.core.mmsprotocol.selector.MmsTransportMode
import dev.bipinnatus.messaging.core.mmsprotocol.selector.MmsTransportSelector
import dev.bipinnatus.messaging.core.mmsprotocol.selector.TransportModeStore
import dev.bipinnatus.messaging.core.mmsprotocol.transport.HttpMmsTransport
import dev.bipinnatus.messaging.core.mmsprotocol.transport.MmsApnSource
import dev.bipinnatus.messaging.core.mmsprotocol.transport.PlatformMmsTransport
import dev.bipinnatus.messaging.core.mmsprotocol.transport.RawMmsPduStore
import dev.bipinnatus.messaging.core.mmsprotocol.transport.TelephonyCarriersApnSource
import javax.inject.Singleton

/**
 * Z1(phase-4 `:core:mms-protocol`):模块级 Hilt 装配(模式与 :core:data 的 DataModule
 * 同型,@Provides 单例装配进应用级图)。
 *
 * 绑定面:
 *  - [MmsConfigStore]:按订阅 carrier 配置(@Singleton;构造即注册 CARRIER_CONFIG_CHANGED
 *    失效接收器);
 *  - [PduFacade]:PDU 编解码门面(contentDisposition 取 MmsConfigStore;UA 回退取旧
 *    "Bugle/" 前缀——版本号对齐需 :app 的 VersionUtil,登记 z1-report 集成清单);
 *  - [PduPersisterBridge] **显式空绑定**:mmslib PduPersister 在 :app 源集(依赖面说明见
 *    PduFacade.persistToTelephony KDoc),Z2 以 @Replace(或 :app 侧 @Module)提供真实现;
 *    未接线时 persistToTelephony 记日志返回 null(不崩,行为面 = 未落库);
 *  - [RawMmsPduStore]:PDU 临时文件通道(RawMmsProvider 已在模块清单声明);
 *  - [PlatformMmsTransport] / [HttpMmsTransport]:双轨实现(AUTO 降级语义见
 *    MmsTransportSelector);configOverrides 暂传空 Bundle(旧 MmsManager
 *    computeOverridesLocked 的 override 计算归 Z2 装配,登记 z1-report);
 *  - [MmsTransportSelector] → [MmsTransport] 的接口绑定(消费方一律面向接口)。
 */
@Module
@InstallIn(SingletonComponent::class)
object MmsProtocolModule {

    @Provides
    @Singleton
    fun mmsConfigStore(@ApplicationContext context: Context): MmsConfigStore =
        MmsConfigStore(context)

    @Provides
    @Singleton
    fun pduFacade(
        @ApplicationContext context: Context,
        config: MmsConfigStore,
    ): PduFacade = PduFacade(
        context = context,
        supportMmsContentDisposition = config::supportMmsContentDisposition,
        persisterBridge = null, // Z2 接线点:mmslib PduPersister(见类 KDoc)
        mediaDurationMs = { PduFacade.DEFAULT_DURATION_MS },
    )

    @Provides
    @Singleton
    fun pduPersisterBridge(): PduPersisterBridge? = null

    @Provides
    @Singleton
    fun rawMmsPduStore(@ApplicationContext context: Context): RawMmsPduStore =
        RawMmsPduStore(context)

    @Provides
    @Singleton
    fun platformMmsTransport(
        @ApplicationContext context: Context,
        store: RawMmsPduStore,
        config: MmsConfigStore,
    ): PlatformMmsTransport = PlatformMmsTransport(
        context = context,
        pduStore = store,
        configOverrides = { android.os.Bundle.EMPTY }, // Z2 接线点:override 计算(见类 KDoc)
        maxMessageSize = config::maxMessageSize,
    )

    @Provides
    @Singleton
    fun mmsApnSource(@ApplicationContext context: Context): MmsApnSource =
        TelephonyCarriersApnSource(context)

    @Provides
    @Singleton
    fun httpMmsTransport(
        @ApplicationContext context: Context,
        apnSource: MmsApnSource,
        config: MmsConfigStore,
        pduFacade: PduFacade,
    ): HttpMmsTransport = HttpMmsTransport(
        context = context,
        apnSource = apnSource,
        config = config,
        pduFacade = pduFacade,
    )

    @Provides
    @Singleton
    fun transportModeStore(@ApplicationContext context: Context): TransportModeStore =
        TransportModeStore.create(context)

    @Provides
    @Singleton
    fun mmsTransport(
        platform: PlatformMmsTransport,
        http: HttpMmsTransport,
        modeStore: TransportModeStore,
    ): MmsTransport = MmsTransportSelector(
        platform = platform,
        http = http,
        modeSource = { modeStore.mode() },
    )

    /** 模式枚举面绑定(设置 UI 直接取用;键登记见 TransportModeStore)。 */
    @Provides
    @Singleton
    fun transportModeProvider(modeStore: TransportModeStore): suspend () -> MmsTransportMode =
        { modeStore.mode() }
}
