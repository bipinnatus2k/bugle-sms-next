package dev.bipinnatus.messaging.core.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * 应用级键值库(phase-2 X3 管线骨架):legacy `BugleApplicationPrefs`
 * (文件名 "bugle",BuglePrefs.java:28 + BugleApplicationPrefs.java:26-28)的
 * DataStore 替代,**新键新库**——legacy 迁移按票面推迟到特征票,本库只承载新栈写入。
 *
 * 骨架键(给 X4 Sync 用,键名与旧 BuglePrefsKeys 完全一致以保留语义锚点):
 *  - [KEY_LAST_SYNC_TIME]:上次同步时刻(毫秒;BuglePrefsKeys.java:36-41,默认 -1);
 *  - [KEY_LAST_FULL_SYNC_TIME]:上次全量同步时刻(毫秒;BuglePrefsKeys.java:44-49,默认 -1)。
 *
 * 其余 BuglePrefs 键(通知时间戳/媒体选择器等)按需在后续票以同模式补键,不预占。
 *
 * 实例管理:[create] 按 DataStore 文件缓存单例(DataStore 同文件多实例会抛
 * IllegalStateException);Phase 3 接 Hilt 时改为 @Provides + 单例作用域,工厂函数退役。
 */
class MessagingDataStore private constructor(
    private val dataStore: DataStore<Preferences>,
) : dev.bipinnatus.messaging.core.domain.ConversationWidgetBindings {

    /** [dev.bipinnatus.messaging.core.domain.ConversationWidgetBindings] 域缝(hygiene T2.3)。 */
    override suspend fun widgetConversationId(appWidgetId: Int): String? =
        getWidgetConversationId(appWidgetId)

    /** 上次同步时刻(毫秒)。旧默认 -1 = 从未同步(SyncManager.getHasFirstSyncCompleted 镜像)。 */
    val lastSyncTimestamp: Flow<Long> =
        dataStore.data.map { prefs -> prefs[KEY_LAST_SYNC_TIME] ?: LAST_SYNC_TIME_DEFAULT }

    suspend fun getLastSyncTimestamp(): Long = lastSyncTimestamp.first()

    suspend fun setLastSyncTimestamp(value: Long) {
        dataStore.edit { prefs -> prefs[KEY_LAST_SYNC_TIME] = value }
    }

    /** 上次全量同步时刻(毫秒)。默认 -1(旧 LAST_FULL_SYNC_TIME_DEFAULT,SyncManager 节流基线)。 */
    val lastFullSyncTimestamp: Flow<Long> =
        dataStore.data.map { prefs -> prefs[KEY_LAST_FULL_SYNC_TIME] ?: LAST_SYNC_TIME_DEFAULT }

    suspend fun getLastFullSyncTimestamp(): Long = lastFullSyncTimestamp.first()

    suspend fun setLastFullSyncTimestamp(value: Long) {
        dataStore.edit { prefs -> prefs[KEY_LAST_FULL_SYNC_TIME] = value }
    }

    /**
     * 联系人变更标记(S6/C5):旧 `ParticipantRefresh.ContactContentObserver.mContactChanged`
     * 的持久化形态 —— 联系人 ContentObserver 触发即置位,全量刷新开场复位(旧
     * ParticipantRefresh.java:109-136/:216-220)。进程内存镜像之外落盘一份:进程在"置位 →
     * 刷新"之间死亡时,下次启动仍能补一次全量刷新(旧内存标记做不到,行为增强)。
     */
    suspend fun isParticipantRefreshNeeded(): Boolean =
        dataStore.data.first()[KEY_PARTICIPANT_REFRESH_NEEDED] ?: false

    suspend fun setParticipantRefreshNeeded(value: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_PARTICIPANT_REFRESH_NEEDED] = value }
    }

    // ---------------------------------------------------------------------------
    // 应用级设置键(S7a/P6:真相源自 legacy SharedPreferences 迁入;键名 = 旧键值原样,
    // res/values/constants.xml:26 与 lineage_constants.xml:20)
    // ---------------------------------------------------------------------------

    /** 发送音效(S7a/P6;旧 send_sound,BugleNotifications legacy 读点经镜像保持)。 */
    suspend fun getSendSound(default: Boolean): Boolean =
        dataStore.data.first()[KEY_SEND_SOUND] ?: default

    suspend fun setSendSound(value: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_SEND_SOUND] = value }
    }

    /** 列表滑动删除(S7a/P6;旧 swipe_right_deletes_conversation;默认 false,S1 旧 XML)。 */
    suspend fun getSwipeToDelete(default: Boolean): Boolean =
        dataStore.data.first()[KEY_SWIPE_DELETE] ?: default

    suspend fun setSwipeToDelete(value: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_SWIPE_DELETE] = value }
    }

    /** 滑动删除偏好的活流(S10/T10.6:会话列表按此切换右滑语义)。 */
    fun observeSwipeToDelete(): Flow<Boolean> =
        dataStore.data.map { prefs -> prefs[KEY_SWIPE_DELETE] ?: false }

    /** 自定义拦截规则总开关(全局;关 = 仅内置管线)。默认开(行在即生效的旧语义)。 */
    fun observeInterceptRulesEnabled(): Flow<Boolean> =
        dataStore.data.map { prefs -> prefs[KEY_INTERCEPT_RULES_ENABLED] ?: true }

    suspend fun setInterceptRulesEnabled(value: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_INTERCEPT_RULES_ENABLED] = value }
    }

    /** 自定义验证码规则总开关(全局;关 = 仅内置词表)。默认开。 */
    fun observeCodeRulesEnabled(): Flow<Boolean> =
        dataStore.data.map { prefs -> prefs[KEY_CODE_RULES_ENABLED] ?: true }

    suspend fun setCodeRulesEnabled(value: Boolean) {
        dataStore.edit { prefs -> prefs[KEY_CODE_RULES_ENABLED] = value }
    }

    /** 偏好迁移版本(S7a/P6;0/缺 = 未迁移,1 = 已迁)。 */
    suspend fun getPrefsMigrationVersion(): Int =
        dataStore.data.first()[KEY_PREFS_MIGRATION_VERSION] ?: 0

    suspend fun setPrefsMigrationVersion(value: Int) {
        dataStore.edit { prefs -> prefs[KEY_PREFS_MIGRATION_VERSION] = value }
    }

    // ---------------------------------------------------------------------------
    // 桌面小部件绑定(S7a/P6;旧文件 "bugle_widgets"、键 "conversation_id<appWidgetId>",
    // WidgetPickConversationActivity.java:73-85;真相源迁入本库,legacy 文件由写点镜像保持
    // 至 S7b 删除 WidgetConversationProvider——其在岗 5 处读点,WidgetPickConversationActivity
    // 同文件 getConversationIdPref)
    // ---------------------------------------------------------------------------

    suspend fun getWidgetConversationId(appWidgetId: Int): String? =
        dataStore.data.first()[widgetConversationKey(appWidgetId)]

    /** [dev.bipinnatus.messaging.core.domain.ConversationWidgetBindings] 写点(S14/T14.4)。 */
    override suspend fun setWidgetConversationId(appWidgetId: Int, conversationId: String?) {
        dataStore.edit { prefs ->
            val key = widgetConversationKey(appWidgetId)
            if (conversationId == null) prefs.remove(key) else prefs[key] = conversationId
        }
    }

    companion object {
        /** 文件名 "bugle":与 legacy SHARED_PREFERENCES_NAME 同名(BuglePrefs.java:28)。 */
        const val STORE_NAME: String = "bugle"

        /** 键名照旧 BuglePrefsKeys.LAST_SYNC_TIME = "last_sync_time_millis"(:39)。 */
        val KEY_LAST_SYNC_TIME: Preferences.Key<Long> = longPreferencesKey("last_sync_time_millis")

        /** 键名照旧 BuglePrefsKeys.LAST_FULL_SYNC_TIME = "last_full_sync_time_millis"(:47)。 */
        val KEY_LAST_FULL_SYNC_TIME: Preferences.Key<Long> =
            longPreferencesKey("last_full_sync_time_millis")

        /** 联系人变更标记键(S6/C5 新键,legacy 无对应持久化键,见 [isParticipantRefreshNeeded])。 */
        val KEY_PARTICIPANT_REFRESH_NEEDED: Preferences.Key<Boolean> =
            booleanPreferencesKey("participant_refresh_needed")

        /** 发送音效键(S7a/P6;值 = 旧键原样 "send_sound",constants.xml:26)。 */
        val KEY_SEND_SOUND: Preferences.Key<Boolean> = booleanPreferencesKey("send_sound")

        /** 滑动删除键(S7a/P6;值 = 旧键原样,lineage_constants.xml:20)。 */
        val KEY_SWIPE_DELETE: Preferences.Key<Boolean> =
            booleanPreferencesKey("swipe_right_deletes_conversation")

        /** 偏好迁移版本键(S7a/P6 新键)。 */
        val KEY_PREFS_MIGRATION_VERSION: Preferences.Key<Int> =
            intPreferencesKey("prefs_migration_version")

        /** 自定义拦截规则总开关键(新键;缺 = 开)。 */
        val KEY_INTERCEPT_RULES_ENABLED: Preferences.Key<Boolean> =
            booleanPreferencesKey("custom_intercept_rules_enabled")

        /** 自定义验证码规则总开关键(新键;缺 = 开)。 */
        val KEY_CODE_RULES_ENABLED: Preferences.Key<Boolean> =
            booleanPreferencesKey("custom_code_rules_enabled")

        /** 小部件绑定键前缀(S7a/P6;完整键 = 前缀 + appWidgetId,对应旧 "conversation_id<id>")。 */
        fun widgetConversationKey(appWidgetId: Int): Preferences.Key<String> =
            stringPreferencesKey("widget_conversation_id_$appWidgetId")

        /** 旧 LAST_SYNC_TIME_DEFAULT / LAST_FULL_SYNC_TIME_DEFAULT = -1(BuglePrefsKeys.java:41/49)。 */
        const val LAST_SYNC_TIME_DEFAULT: Long = -1L

        /** 按文件路径缓存的实例注册表(DataStore 单文件单实例纪律)。 */
        private val instances = java.util.concurrent.ConcurrentHashMap<String, MessagingDataStore>()

        /**
         * 工厂函数(Phase 3 接 Hilt 前的临时形态):同一文件的重复调用返回同一实例。
         *
         * @param context 任意 Context(内部取 applicationContext 的 filesDir)。
         */
        @JvmStatic
        fun create(context: Context): MessagingDataStore {
            val file = context.applicationContext.preferencesDataStoreFile(STORE_NAME)
            return instances.computeIfAbsent(file.absolutePath) {
                MessagingDataStore(newStore(context, STORE_NAME))
            }
        }

        /**
         * 具名文件工厂(S7a/P6 测试设施;生产代码一律用 [create]):独立文件名绕开
         * 生产单例与 androidx 的 per-file 单实例锁,调用方保证名字唯一。
         */
        @JvmStatic
        fun createNamed(context: Context, name: String): MessagingDataStore {
            val file = context.applicationContext.preferencesDataStoreFile(name)
            return instances.computeIfAbsent(file.absolutePath) {
                MessagingDataStore(newStore(context, name))
            }
        }

        internal fun newStore(context: Context, name: String): DataStore<Preferences> =
            androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
                scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
                produceFile = { context.applicationContext.preferencesDataStoreFile(name) },
            )
    }
}
