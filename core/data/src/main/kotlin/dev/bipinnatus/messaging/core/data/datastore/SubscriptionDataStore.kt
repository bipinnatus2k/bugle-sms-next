package dev.bipinnatus.messaging.core.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * 按订阅(subId)键值库(phase-2 X3 管线骨架):legacy `BugleSubscriptionPrefs`
 * (文件名 `buglesub_<subId>`,BuglePrefs.java:37 + BugleSubscriptionPrefs.java:35-39)
 * 的 DataStore 替代,**新键新库**,legacy 迁移按票面推迟。每个活跃订阅一个实例,
 * 与旧"one instance of this per active subscription"的形态一致。
 *
 * 骨架键(待处理队列退避重试计数,Phase 3 引擎直接对应旧 ProcessPendingMessagesAction
 * 的 getNextRetry/setRetry,W1d 报告 §2.1):
 *  - [KEY_PROCESS_PENDING_RETRY_COUNT]:per-subId 重试尝试次数(Int,默认 0;
 *    键名照旧 BuglePrefsKeys.PROCESS_PENDING_MESSAGES_RETRY_COUNT = "buglesub_process_pending_retry",
 *    BuglePrefsKeys.java:67-69——legacy 键值本身带 "buglesub_" 前缀,原样保留)。
 *  - [KEY_MMS_RETRY_COUNT]:MMS 车道(发送+下载)per-subId 重试尝试次数(Int,默认 0;
 *    = "buglesub_mms_retry")。**V 评审修复新增键**:legacy 无对应键(旧码发送/下载
 *    共享单账本 getNextRetry/setRetry),分账是引擎行为修正——MMS 车道与 SMS 车道
 *    共享账本时任一车道成功 reset 会清掉对方的退避档位(跨车道互踩)。键名已登记
 *    X3 键清单(migration-notes/phase2/x3-report.md §4)。
 *
 * 其余 per-subscription 键(delivery_reports/auto_retrieve 等,见
 * BugleSubscriptionPrefs.onUpgrade)属用户可见设置,迁移归特征票,不在此预占。
 *
 * 实例管理同 MessagingDataStore:按文件缓存单例;Phase 3 接 Hilt 时改 @Provides + map
 * (subId → store),工厂函数退役。
 */
class SubscriptionDataStore private constructor(
    val subId: Int,
    private val dataStore: DataStore<Preferences>,
) {

    /** 待处理队列重试尝试次数(默认 0 = 无退避,下次可立即尝试)。 */
    val processPendingRetryCount: Flow<Int> =
        dataStore.data.map { prefs -> prefs[KEY_PROCESS_PENDING_RETRY_COUNT] ?: RETRY_COUNT_DEFAULT }

    suspend fun getProcessPendingRetryCount(): Int = processPendingRetryCount.first()

    suspend fun setProcessPendingRetryCount(value: Int) {
        dataStore.edit { prefs -> prefs[KEY_PROCESS_PENDING_RETRY_COUNT] = value }
    }

    /** MMS 车道(发送+下载)重试尝试次数(默认 0;与 SMS 车道分账,见类 KDoc)。 */
    val mmsRetryCount: Flow<Int> =
        dataStore.data.map { prefs -> prefs[KEY_MMS_RETRY_COUNT] ?: RETRY_COUNT_DEFAULT }

    suspend fun getMmsRetryCount(): Int = mmsRetryCount.first()

    suspend fun setMmsRetryCount(value: Int) {
        dataStore.edit { prefs -> prefs[KEY_MMS_RETRY_COUNT] = value }
    }

    companion object {
        /**
         * 文件名前缀:与 legacy SHARED_PREFERENCES_PER_SUBSCRIPTION_PREFIX =
         * "buglesub_" 一致(BuglePrefs.java:37),拼接 `<prefix><subId>`。
         */
        const val STORE_NAME_PREFIX: String = "buglesub_"

        /**
         * 键名照旧 BuglePrefsKeys.PROCESS_PENDING_MESSAGES_RETRY_COUNT
         * = "buglesub_process_pending_retry"(BuglePrefsKeys.java:67-69;
         * legacy 键名自带前缀,与文件名前缀无关)。
         */
        val KEY_PROCESS_PENDING_RETRY_COUNT: Preferences.Key<Int> =
            intPreferencesKey("buglesub_process_pending_retry")

        /**
         * MMS 车道(发送+下载)重试计数键 = "buglesub_mms_retry"。新键(legacy 无
         * 对应;旧码单账本),V 评审修复:MMS 车道与 SMS 车道分账,防任一车道成功
         * reset 清掉对方退避档位(跨车道互踩)。
         */
        val KEY_MMS_RETRY_COUNT: Preferences.Key<Int> =
            intPreferencesKey("buglesub_mms_retry")

        /** 重试计数默认 0(旧 getNextRetry 的首尝试基线)。 */
        const val RETRY_COUNT_DEFAULT: Int = 0

        /** 按文件路径缓存的实例注册表(DataStore 单文件单实例纪律)。 */
        private val instances = java.util.concurrent.ConcurrentHashMap<String, SubscriptionDataStore>()

        /**
         * 工厂函数(Phase 3 接 Hilt 前的临时形态):同一 (context, subId) 重复调用
         * 返回同一实例。
         */
        @JvmStatic
        fun create(context: Context, subId: Int): SubscriptionDataStore {
            val name = STORE_NAME_PREFIX + subId
            val file = context.applicationContext.preferencesDataStoreFile(name)
            return instances.computeIfAbsent(file.absolutePath) {
                SubscriptionDataStore(
                    subId = subId,
                    dataStore = MessagingDataStore.newStore(context, name),
                )
            }
        }
    }
}
