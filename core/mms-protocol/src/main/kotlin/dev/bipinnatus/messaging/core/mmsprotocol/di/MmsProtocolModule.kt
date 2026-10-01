package dev.bipinnatus.messaging.core.mmsprotocol.di

import android.content.Context
import dagger.BindsOptionalOf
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
import java.util.Optional
import javax.inject.Singleton

/**
 * Z1(phase-4 `:core:mms-protocol`):模块级 Hilt 装配(模式与 :core:data 的 DataModule
 * 同型,@Provides 单例装配进应用级图)。
 *
 * 绑定面:
 *  - [MmsConfigStore]:按订阅 carrier 配置(@Singleton;构造即注册 CARRIER_CONFIG_CHANGED
 *    失效接收器);UA 回退经 [MmsUserAgentSource] 可选绑定(Z2 :app 侧供给版本化
 *    "Bugle/<simpleVersionName>",缺省 = 类内 TelephonyManager + "Bugle/" 前缀回退);
 *  - [PduFacade]:PDU 编解码门面(contentDisposition 取 MmsConfigStore);
 *  - [PduPersisterBridge]:**可选绑定**(@BindsOptionalOf)—— mmslib PduPersister 在 :app
 *    源集(依赖面说明见 PduFacade.persistToTelephony KDoc);Z2 起 :app 提供真实现,
 *    未绑定时 persistToTelephony 记日志返回 null(不崩,行为面 = 未落库);
 *  - [MmsConfigOverridesSource]:**可选绑定** —— 平台轨 configOverrides 计算(Z2 :app 侧
 *    按 MmsManager.computeOverridesLocked 移植接线,缺省 = 空 Bundle = 平台默认配置);
 *  - [RawMmsPduStore]:PDU 临时文件通道(RawMmsProvider 已在模块清单声明);
 *  - [PlatformMmsTransport] / [HttpMmsTransport]:双轨实现(AUTO 降级语义见
 *    MmsTransportSelector);
 *  - [MmsTransportSelector] → [MmsTransport] 的接口绑定(消费方一律面向接口)。
 *
 * 可选绑定的替换机制(Z1 报告所称 "@Replace" 的落地形态):Dagger/Hilt 无跨模块替换原语,
 * 本模块以 `@BindsOptionalOf` 声明三个可选源;:app 侧 @Module 提供真绑定后 Optional 即
 * 呈现,模块内 @Provides 以 `Optional.map/orElse` 消费——绑定在,替换生效;绑定缺,行为
 * = Z1 的安全空转。
 */
@Module
@InstallIn(SingletonComponent::class)
object MmsProtocolModule {

    @Provides
    @Singleton
    fun mmsConfigStore(
        @ApplicationContext context: Context,
        userAgentSource: Optional<MmsUserAgentSource>,
    ): MmsConfigStore = MmsConfigStore(
        context = context,
        // UA 版本化回退(z1-report §6.3):源在 → 完整 "Bugle/<simpleVersionName>"
        // (:app 源取 VersionUtil);源空/缺 → "Bugle/" 裸前缀(MmsConfigStore 自身的
        // TelephonyManager 值优先逻辑不变)。
        fallbackUserAgent = {
            userAgentSource.map { it.userAgent(MmsConfigStore.DEFAULT_SELF_SUB_ID) }
                .filter { !it.isNullOrEmpty() }
                .orElse(null) ?: MmsConfigStore.DEFAULT_USER_AGENT_PREFIX
        },
    )

    @Provides
    @Singleton
    fun pduFacade(
        @ApplicationContext context: Context,
        config: MmsConfigStore,
        persisterBridge: Optional<PduPersisterBridge>,
        durationSource: Optional<MmsMediaDurationSource>,
    ): PduFacade = PduFacade(
        context = context,
        supportMmsContentDisposition = config::supportMmsContentDisposition,
        persisterBridge = persisterBridge.orElse(null), // Z2 接线点(见类 KDoc)
        // SMIL dur 的真实时长源(Z2 发送组装段,旧 getMediaDurationMs);缺省 5000ms。
        mediaDurationMs = { part ->
            val uri = part.dataUri
            if (uri == null) {
                PduFacade.DEFAULT_DURATION_MS
            } else {
                durationSource.map {
                    it.durationMs(-1, uri, part.contentType, PduFacade.DEFAULT_DURATION_MS)
                }.orElse(PduFacade.DEFAULT_DURATION_MS)
            }
        },
    )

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
        overridesSource: Optional<MmsConfigOverridesSource>,
    ): PlatformMmsTransport = PlatformMmsTransport(
        context = context,
        pduStore = store,
        // configOverrides 接线(z1-report §6.2):源在 → computeOverrides 语义的 delta+UA;
        // 缺省 = 空 Bundle(= Z1 的安全空转,平台默认配置)。
        configOverrides = { subId ->
            overridesSource.map { it.overrides(subId) }.orElse(android.os.Bundle.EMPTY)
        },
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

/**
 * 可选绑定的声明面(@BindsOptionalOf 需抽象模块;见 [MmsProtocolModule] 类 KDoc 的
 * 替换机制说明)。:app 侧提供 `PduPersisterBridge` / `MmsConfigOverridesSource` /
 * `MmsUserAgentSource` 的真绑定后,上述 Optional 注入点即取到实现。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class MmsProtocolOptionalBindings {

    @BindsOptionalOf
    abstract fun optionalPersisterBridge(): PduPersisterBridge

    @BindsOptionalOf
    abstract fun optionalConfigOverridesSource(): MmsConfigOverridesSource

    @BindsOptionalOf
    abstract fun optionalUserAgentSource(): MmsUserAgentSource

    @BindsOptionalOf
    abstract fun optionalMediaDurationSource(): MmsMediaDurationSource
}
