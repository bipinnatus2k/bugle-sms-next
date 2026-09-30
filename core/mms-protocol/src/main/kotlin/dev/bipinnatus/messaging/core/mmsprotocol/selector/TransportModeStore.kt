package dev.bipinnatus.messaging.core.mmsprotocol.selector

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.bipinnatus.messaging.core.mmsprotocol.transport.HttpMmsTransport
import dev.bipinnatus.messaging.core.mmsprotocol.transport.PlatformMmsTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * MMS 传输通道手动开关(phase-4 Z1 票面 ③;ADR-0003"失败驱动自动降级 + 设置手动切换")。
 *
 * **键登记**(Z1 票面"DataStore 手动开关,键登记"):
 *  - DataStore 文件:`mms_transport`(独立于 :core:data 的 "bugle" 库——本模块按票面
 *    依赖面只挂 :core:domain + okhttp + coroutines,不依赖 :core:data;键/文件迁移若
 *    后续并入统一库,改本类一处即可);
 *  - 键:`mms_transport_mode`(string,取值 [MmsTransportMode.name],默认 AUTO)。
 */
enum class MmsTransportMode {
    /** 平台优先,失败自动降级 HTTP 一次(默认)。 */
    AUTO,

    /** 固定平台轨(SmsManager)。 */
    PLATFORM,

    /** 固定 HTTP 轨(OkHttp)。 */
    HTTP,
}

/** [MmsTransportMode] 的 DataStore 持久化(读取时序与键语义见类 KDoc)。 */
class TransportModeStore private constructor(
    private val dataStore: DataStore<Preferences>,
) {

    private val modeFlow = dataStore.data.map { prefs ->
        prefs[KEY_MMS_TRANSPORT_MODE]
            ?.let { stored -> MmsTransportMode.entries.firstOrNull { it.name == stored } }
            ?: MmsTransportMode.AUTO
    }

    /** 当前模式(缺省 AUTO;非法存储值归一化为 AUTO)。 */
    suspend fun mode(): MmsTransportMode = modeFlow.first()

    /** 设置模式(设置面入口;Z2 接设置 UI)。 */
    suspend fun setMode(mode: MmsTransportMode) {
        dataStore.edit { prefs -> prefs[KEY_MMS_TRANSPORT_MODE] = mode.name }
    }

    companion object {
        /** 键登记:mms_transport_mode(stringPreferencesKey)。 */
        val KEY_MMS_TRANSPORT_MODE: Preferences.Key<String> =
            stringPreferencesKey("mms_transport_mode")

        /** DataStore 文件名(见类 KDoc 的独立库说明)。 */
        const val STORE_NAME: String = "mms_transport"

        /** 按文件路径缓存的实例注册表(DataStore 单文件单实例纪律,X3 同款)。 */
        private val instances = java.util.concurrent.ConcurrentHashMap<String, TransportModeStore>()

        @JvmStatic
        fun create(context: Context): TransportModeStore {
            val file = context.applicationContext.preferencesDataStoreFile(STORE_NAME)
            return instances.computeIfAbsent(file.absolutePath) {
                TransportModeStore(
                    androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
                        scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
                        produceFile = { file },
                    ),
                )
            }
        }
    }
}
