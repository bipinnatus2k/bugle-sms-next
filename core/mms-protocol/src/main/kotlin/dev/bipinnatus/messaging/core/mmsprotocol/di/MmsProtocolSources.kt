package dev.bipinnatus.messaging.core.mmsprotocol.di

import android.os.Bundle

/**
 * 平台轨 configOverrides 的计算源接缝(z1-report §6.2 集成清单第 2 条)。
 *
 * 语义锚定 MmsManager.computeOverridesLocked(MmsManager.java:152-179,活代码仍在):
 * 生产装配(:app 侧)以"caller(Bugle res+xml+系统叠加)vs system(裸系统值)delta +
 * UA/UAProf"计算覆盖 Bundle 注入 [dev.bipinnatus.messaging.core.mmsprotocol.transport.PlatformMmsTransport]。
 * Z1 期间默认缺省(空 Bundle = 平台默认配置),Z2 经 Hilt @BindsOptionalOf 可选绑定接线。
 */
fun interface MmsConfigOverridesSource {

    /** 按订阅计算平台 API 的 configOverrides(MmsManager.getConfigOverrides 的接缝化)。 */
    fun overrides(subId: Int): Bundle
}

/**
 * 用户代理源接缝(z1-report §6.3 集成清单第 3 条:UA 版本化回退)。
 *
 * 语义锚定 BugleUserAgentInfoLoader(BugleUserAgentInfoLoader.java:75-90):
 * TelephonyManager 值优先,空回退 "Bugle/<simpleVersionName>"(版本号取 VersionUtil,
 * 属 :app 面 → 生产装配由 :app 注入;UAProfUrl 空回退旧 Gservices 默认值)。
 * Z1 期间默认缺省(MmsConfigStore 自带的 TelephonyManager + "Bugle/" 前缀回退),
 * Z2 经 Hilt @BindsOptionalOf 可选绑定接线。
 */
interface MmsUserAgentSource {

    /** 订阅的用户代理(空串/null = 让 MmsConfigStore 走自己的回退)。 */
    fun userAgent(subId: Int): String?

    /** 订阅的 UAProf URL(空串/null = 让 MmsConfigStore 走旧 Gservices 默认)。 */
    fun uaProfUrl(subId: Int): String?
}

/**
 * 视频/音频部件的 SMIL 时长源接缝(Z2 发送组装段;Z1 清单第 5 条)。
 *
 * 语义锚定 MmsUtils.getMediaDurationMs(MmsUtils.java:389-407):MediaMetadataRetriever
 * 的 METADATA_KEY_DURATION,失败回退 defaultDurationMs。实现在 :app(依赖
 * MediaMetadataRetrieverWrapper),经 @BindsOptionalOf 注入 PduFacade 的
 * mediaDurationMs 构造参数;缺省 = PduFacade.DEFAULT_DURATION_MS(5000ms,旧常量)。
 */
fun interface MmsMediaDurationSource {

    /** 部件时长 ms(part.dataUri 指向媒体流;大件按流读取,实现方自管资源)。 */
    fun durationMs(subId: Int, dataUri: android.net.Uri, contentType: String, defaultDurationMs: Int): Int
}
