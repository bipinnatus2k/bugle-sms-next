package dev.bipinnatus.messaging.core.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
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
) {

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

    companion object {
        /** 文件名 "bugle":与 legacy SHARED_PREFERENCES_NAME 同名(BuglePrefs.java:28)。 */
        const val STORE_NAME: String = "bugle"

        /** 键名照旧 BuglePrefsKeys.LAST_SYNC_TIME = "last_sync_time_millis"(:39)。 */
        val KEY_LAST_SYNC_TIME: Preferences.Key<Long> = longPreferencesKey("last_sync_time_millis")

        /** 键名照旧 BuglePrefsKeys.LAST_FULL_SYNC_TIME = "last_full_sync_time_millis"(:47)。 */
        val KEY_LAST_FULL_SYNC_TIME: Preferences.Key<Long> =
            longPreferencesKey("last_full_sync_time_millis")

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

        internal fun newStore(context: Context, name: String): DataStore<Preferences> =
            androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
                scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
                produceFile = { context.applicationContext.preferencesDataStoreFile(name) },
            )
    }
}
