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

    // ---------------------------------------------------------------------------
    // 搜索设置(方向 B 重设计票;新键新库位,无 legacy 对应——搜索历史是新能力)
    // ---------------------------------------------------------------------------

    /** 搜索设置的单键 JSON 载体(见 [SearchSettingsPayload] 序列化纪律)。 */
    val searchSettings: Flow<SearchSettingsPayload> =
        dataStore.data.map { prefs ->
            prefs[KEY_SEARCH_SETTINGS_JSON]?.let { decodeSearchSettings(it) }
                ?: SearchSettingsPayload()
        }

    suspend fun setSaveRecentSearches(enabled: Boolean) {
        dataStore.edit { prefs ->
            val current = prefs[KEY_SEARCH_SETTINGS_JSON]?.let { decodeSearchSettings(it) }
                ?: SearchSettingsPayload()
            val next = if (enabled) {
                current.copy(saveRecentSearches = true)
            } else {
                // 关闭即清空:开关与历史同源,防「关了还留着」。
                current.copy(saveRecentSearches = false, recentSearches = emptyList())
            }
            prefs[KEY_SEARCH_SETTINGS_JSON] = encodeSearchSettings(next)
        }
    }

    suspend fun setSearchDefaultSortDesc(descending: Boolean) {
        dataStore.edit { prefs ->
            val current = prefs[KEY_SEARCH_SETTINGS_JSON]?.let { decodeSearchSettings(it) }
                ?: SearchSettingsPayload()
            prefs[KEY_SEARCH_SETTINGS_JSON] =
                encodeSearchSettings(current.copy(defaultSortDesc = descending))
        }
    }

    /** 记录一条历史词条:trim 空白后去重前置,上限 [SearchSettingsPayload.MAX_RECENT]。 */
    suspend fun recordRecentSearch(keyword: String) {
        val term = keyword.trim()
        if (term.isEmpty()) return
        dataStore.edit { prefs ->
            val current = prefs[KEY_SEARCH_SETTINGS_JSON]?.let { decodeSearchSettings(it) }
                ?: SearchSettingsPayload()
            if (!current.saveRecentSearches) return@edit
            val deduped = current.recentSearches.filter { it != term }
            val next = (listOf(term) + deduped).take(SearchSettingsPayload.MAX_RECENT)
            prefs[KEY_SEARCH_SETTINGS_JSON] =
                encodeSearchSettings(current.copy(recentSearches = next))
        }
    }

    suspend fun removeRecentSearch(keyword: String) {
        dataStore.edit { prefs ->
            val current = prefs[KEY_SEARCH_SETTINGS_JSON]?.let { decodeSearchSettings(it) }
                ?: return@edit
            prefs[KEY_SEARCH_SETTINGS_JSON] = encodeSearchSettings(
                current.copy(recentSearches = current.recentSearches.filter { it != keyword }),
            )
        }
    }

    suspend fun clearRecentSearches() {
        dataStore.edit { prefs ->
            val current = prefs[KEY_SEARCH_SETTINGS_JSON]?.let { decodeSearchSettings(it) }
                ?: return@edit
            prefs[KEY_SEARCH_SETTINGS_JSON] =
                encodeSearchSettings(current.copy(recentSearches = emptyList()))
        }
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

        /** 小部件绑定键前缀(S7a/P6;完整键 = 前缀 + appWidgetId,对应旧 "conversation_id<id>")。 */
        fun widgetConversationKey(appWidgetId: Int): Preferences.Key<String> =
            stringPreferencesKey("widget_conversation_id_$appWidgetId")

        /** 旧 LAST_SYNC_TIME_DEFAULT / LAST_FULL_SYNC_TIME_DEFAULT = -1(BuglePrefsKeys.java:41/49)。 */
        const val LAST_SYNC_TIME_DEFAULT: Long = -1L

        /** 搜索设置单键(方向 B 新键;值为 [encodeSearchSettings] 的长度前缀编码)。 */
        val KEY_SEARCH_SETTINGS_JSON: Preferences.Key<String> =
            stringPreferencesKey("search_settings")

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

/**
 * 搜索设置载体(方向 B):存储层形状,与 domain `SearchSettings` 一一对应。
 *
 * 单键长度前缀编码:`save|desc|n:len1Term1len2Term2...`——关键词可含任意字符
 * (分隔符/换行/引号),长度前缀保证无损往返且零新依赖(仓库只有
 * kotlinx-serialization-core,无 JSON 模块)。解码全程容错——头损坏/长度越界
 * 一律回落默认载体(本机偏好损坏不该崩应用,同 DataStore 键缺省纪律);
 * 词条按上限 [MAX_RECENT] 收口。
 */
data class SearchSettingsPayload(
    val saveRecentSearches: Boolean = true,
    val defaultSortDesc: Boolean = true,
    val recentSearches: List<String> = emptyList(),
) {
    companion object {
        /** 历史词条上限(与 UI 流式标签的展开上限同档,防无限增长)。 */
        const val MAX_RECENT: Int = 20
    }
}

internal fun encodeSearchSettings(payload: SearchSettingsPayload): String {
    val head = "${if (payload.saveRecentSearches) 1 else 0}|" +
        "${if (payload.defaultSortDesc) 1 else 0}|"
    val body = payload.recentSearches
        .take(SearchSettingsPayload.MAX_RECENT)
        .joinToString("") { term -> "${term.length}:$term" }
    return head + body
}

internal fun decodeSearchSettings(raw: String): SearchSettingsPayload {
    val parts = raw.split('|', limit = 3)
    if (parts.size < 2) return SearchSettingsPayload()
    val save = parts[0] == "1"
    val desc = parts[1] == "1"
    val rest = parts.getOrElse(2) { "" }
    val recent = mutableListOf<String>()
    var cursor = 0
    while (cursor < rest.length) {
        val colon = rest.indexOf(':', startIndex = cursor)
        if (colon < 0) break
        val length = rest.substring(cursor, colon).toIntOrNull() ?: break
        if (length < 0) break
        val start = colon + 1
        val end = start + length
        if (end > rest.length) break
        val term = rest.substring(start, end)
        if (term.isNotBlank()) recent += term
        if (recent.size >= SearchSettingsPayload.MAX_RECENT) break
        cursor = end
    }
    return SearchSettingsPayload(
        saveRecentSearches = save,
        defaultSortDesc = desc,
        recentSearches = recent,
    )
}
