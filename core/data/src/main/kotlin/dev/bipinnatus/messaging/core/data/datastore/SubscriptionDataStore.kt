package dev.bipinnatus.messaging.core.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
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

    // ---------------------------------------------------------------------------
    // 用户可见每卡设置(S7a/P6:真相源自 legacy "buglesub_<subId>" SharedPreferences 迁入;
    // 键名 = 旧键值原样,res/values/constants.xml:32-40,均自带 buglesub_ 前缀)
    // ---------------------------------------------------------------------------

    /** 群发彩信(旧 buglesub_group_messaging;默认值由调用方经资源提供)。 */
    suspend fun getGroupMms(default: Boolean): Boolean =
        dataStore.data.first()[KEY_GROUP_MMS] ?: default

    suspend fun setGroupMms(value: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_GROUP_MMS] = value }
    }

    /** 自动下载彩信(旧 buglesub_auto_retrieve_mms)。 */
    suspend fun getAutoRetrieveMms(default: Boolean): Boolean =
        dataStore.data.first()[KEY_AUTO_RETRIEVE_MMS] ?: default

    suspend fun setAutoRetrieveMms(value: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_AUTO_RETRIEVE_MMS] = value }
    }

    /** 漫游时自动下载彩信(旧 buglesub_auto_retrieve_mms_when_roaming)。 */
    suspend fun getAutoRetrieveMmsWhenRoaming(default: Boolean): Boolean =
        dataStore.data.first()[KEY_AUTO_RETRIEVE_MMS_WHEN_ROAMING] ?: default

    suspend fun setAutoRetrieveMmsWhenRoaming(value: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_AUTO_RETRIEVE_MMS_WHEN_ROAMING] = value }
    }

    /** 短信送达报告(旧 buglesub_delivery_reports;C6 引擎 per-sub 偏好源的同库真相)。 */
    suspend fun getDeliveryReports(default: Boolean): Boolean =
        dataStore.data.first()[KEY_DELIVERY_REPORTS] ?: default

    suspend fun setDeliveryReports(value: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_DELIVERY_REPORTS] = value }
    }

    /**
     * 垃圾拦截开关(u9;新键 buglesub_spam_filter,legacy 无对应——垃圾过滤是新
     * 能力,无 legacy 读点,故无镜像写)。默认 true(票面 §7 裁定 5「默认开」)。
     */
    suspend fun getSpamFilter(default: Boolean): Boolean =
        dataStore.data.first()[KEY_SPAM_FILTER] ?: default

    suspend fun setSpamFilter(value: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_SPAM_FILTER] = value }
    }

    /** u12/06:RCS 每订阅开关流(默认开;新键,legacy 无对应)。 */
    val rcsEnabled: kotlinx.coroutines.flow.Flow<Boolean> =
        dataStore.data.map { prefs -> prefs[KEY_RCS_ENABLED] ?: true }

    suspend fun getRcsEnabled(): Boolean = rcsEnabled.first()

    suspend fun setRcsEnabled(value: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_RCS_ENABLED] = value }
    }

    /**
     * 本卡号码偏好(旧 buglesub_mms_phone_number;null = 未设置——旧语义:与默认号码
     * canonical 等值时清除偏好)。
     */
    suspend fun getPhoneNumber(): String? = dataStore.data.first()[KEY_PHONE_NUMBER]

    suspend fun setPhoneNumber(value: String?) {
        dataStore.edit { prefs ->
            if (value == null) prefs.remove(KEY_PHONE_NUMBER) else prefs[KEY_PHONE_NUMBER] = value
        }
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

        /** 群发彩信键(S7a/P6;值 = 旧键原样 "buglesub_group_messaging",constants.xml:38)。 */
        val KEY_GROUP_MMS: Preferences.Key<Boolean> =
            booleanPreferencesKey("buglesub_group_messaging")

        /** 自动下载彩信键(S7a/P6;"buglesub_auto_retrieve_mms",constants.xml:34)。 */
        val KEY_AUTO_RETRIEVE_MMS: Preferences.Key<Boolean> =
            booleanPreferencesKey("buglesub_auto_retrieve_mms")

        /** 漫游自动下载键(S7a/P6;"buglesub_auto_retrieve_mms_when_roaming",constants.xml:36)。 */
        val KEY_AUTO_RETRIEVE_MMS_WHEN_ROAMING: Preferences.Key<Boolean> =
            booleanPreferencesKey("buglesub_auto_retrieve_mms_when_roaming")

        /** 送达报告键(S7a/P6;"buglesub_delivery_reports",constants.xml:32)。 */
        val KEY_DELIVERY_REPORTS: Preferences.Key<Boolean> =
            booleanPreferencesKey("buglesub_delivery_reports")

        /**
         * 垃圾拦截开关键(u9)= "buglesub_spam_filter"。新键(legacy 无对应,无镜像);
         * 键名沿 buglesub_ 前缀族(与本库既有键同族、无 constants.xml 来源,不触
         * legacy 键值)。
         */
        val KEY_SPAM_FILTER: Preferences.Key<Boolean> =
            booleanPreferencesKey("buglesub_spam_filter")

        /** u12/06:RCS 每订阅开关("buglesub_rcs_enabled",新键,默认 true)。 */
        val KEY_RCS_ENABLED: Preferences.Key<Boolean> =
            booleanPreferencesKey("buglesub_rcs_enabled")

        /** 本卡号码键(S7a/P6;"buglesub_mms_phone_number",constants.xml:40)。 */
        val KEY_PHONE_NUMBER: Preferences.Key<String> =
            stringPreferencesKey("buglesub_mms_phone_number")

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
