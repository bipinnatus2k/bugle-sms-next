package dev.bipinnatus.messaging.core.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.bipinnatus.messaging.core.data.dao.ConversationDao
import dev.bipinnatus.messaging.core.data.dao.QueueDao
import dev.bipinnatus.messaging.core.data.dao.SyncDao
import dev.bipinnatus.messaging.core.data.db.LegacySchemaSql
import dev.bipinnatus.messaging.core.data.entity.ConversationEntity
import dev.bipinnatus.messaging.core.data.entity.ConversationParticipantEntity
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.data.entity.PartEntity
import dev.bipinnatus.messaging.core.data.entity.ParticipantEntity
import dev.bipinnatus.messaging.core.data.view.ConversationImagePartsView
import dev.bipinnatus.messaging.core.data.view.ConversationListView
import dev.bipinnatus.messaging.core.data.view.DraftPartsView

/**
 * bugle_db 的 Room 数据库(phase-2 X1;ADR-0001:schema 所有权转移的第一步——先映射,
 * 语义等价,后由 X2 接管打开权)。
 *
 * **版本 = 2**:与旧 `R.string.database_version`(res/values/versions.xml:19)一致,
 * X2 桥接后 Room 必须以同一版本号接管既有文件。
 *
 * schema 来源与分工(Room 自动生成 vs Callback 手工):
 *
 * | 对象 | 归属 | 说明 |
 * |---|---|---|
 * | 5 张表(CREATE TABLE) | Room | 由 @Entity 生成;列/NOT NULL/DEFAULT/主键/外键与旧 DDL 逐项对齐 |
 * | 7 个命名索引 + 2 个唯一索引 | Room | 由 @Index 生成,沿用旧名(唯一索引为旧表级 UNIQUE 的等列替代,见 ParticipantEntity 注释) |
 * | 3 个视图 | Room | 由 @DatabaseView 原样 execSQL 旧文 |
 * | 2 个触发器(parts_TRIGGER / messages_TRIGGER) | Callback.onCreate | Room 无法表达,原样 execSQL 旧文(LegacySchemaSql) |
 * | 默认 self 参与者行 | Callback.onCreate | 原样照抄旧 INSERT(sub_id = -1) |
 * | `PRAGMA foreign_keys=ON` | Callback.onOpen | 逐连接保证;与 legacy 的差异见类内注释与 x1-report |
 *
 * **PRAGMA foreign_keys 与 legacy 的行为差异(如实登记)**:旧 DatabaseHelper 在
 * `createDatabase` 里执行 `PRAGMA foreign_keys=ON;`(DatabaseHelper.java:776),但该语句
 * 运行在 SQLiteOpenHelper.onCreate 的事务包裹内,SQLite 规定事务内的 foreign_keys PRAGMA
 * 是 no-op,且 DatabaseWrapper 此后从不重设——即 **legacy 实际上从不启用外键约束**
 * (DDL 声明了 FK 但从未强制执行;SchemaParityTest 对 legacy 连接断言该表征)。Room 侧在
 * onOpen(事务外)逐连接开启,使 DDL 里的 CASCADE/SET NULL 真正生效——这是**行为增强**
 * (删除会话级联清消息/部件从"仅靠触发器外循环"变为约束保证),风险与理由记入 x1-report。
 */
@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        PartEntity::class,
        ParticipantEntity::class,
        ConversationParticipantEntity::class,
    ],
    views = [
        ConversationListView::class,
        ConversationImagePartsView::class,
        DraftPartsView::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class BugleDatabase : RoomDatabase() {

    /**
     * 会话域 DAO(phase-2 X3 新增;X1 时库内尚无 DAO)。列表/消息流/草稿的 Flow 查询,
     * 语义与旧码对照集中在 [ConversationDao] KDoc。
     */
    abstract fun conversationDao(): ConversationDao

    /**
     * 同步扫描 DAO(phase-2 X4 新增;X3 同款标准 Room 装配追加,不触实体/schema)。
     * 同步窗口内本地行的读/计数/落库/删除,语义锚点见 [SyncDao] KDoc。
     */
    abstract fun syncDao(): SyncDao

    /**
     * 待处理队列 DAO(phase-3 Y2 新增;X3/X4 同款标准 Room 装配追加,不触实体/schema)。
     * 状态列即队列(ADR-0002)的读/裁决/状态迁移面,语义锚点见 [QueueDao] KDoc。
     */
    abstract fun queueDao(): QueueDao

    companion object {
        /** 与 legacy `DatabaseHelper.DATABASE_NAME` 同名(X2 接管同一文件)。 */
        const val DATABASE_NAME: String = "bugle_db"

        /** legacy 库的当前版本(res/values/versions.xml database_version)。 */
        const val DATABASE_VERSION: Int = 2

        /**
         * 构建映射 bugle_db 的 Room 实例(不打开;打开发生在首个访问,建议置于工作线程,
         * 与 legacy `Assert.isNotMainThread()` 的纪律一致)。
         *
         * DAO 自 phase-2 X3 起挂在 [conversationDao](X1 时库内无 DAO);[migrations] 为空:
         * X1 只对等新库,存量库的接管升级路径由 X2 依据导出的 schemas/ JSON 另行裁决。
         * [databaseName] 缺省为 legacy 同名文件(X2 接管);SchemaParityTest 用独立文件名
         * 与 legacy 库并行双开。
         */
        @JvmStatic
        @JvmOverloads
        fun create(
            context: Context,
            databaseName: String = DATABASE_NAME,
            migrations: List<Migration> = emptyList(),
        ): BugleDatabase =
            Room.databaseBuilder(context.applicationContext, BugleDatabase::class.java, databaseName)
                .addMigrations(*migrations.toTypedArray())
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        // 顺序对照 legacy createDatabase(DatabaseHelper.java:758-783):
                        // 表与索引/视图已由 Room 生成;此处补齐 Room 表达不了的触发器、
                        // (事务内无效、改放 onOpen 的)PRAGMA 与默认 self 行。
                        db.execSQL(LegacySchemaSql.CREATE_PARTS_TRIGGER_SQL)
                        db.execSQL(LegacySchemaSql.CREATE_MESSAGES_TRIGGER_SQL)
                        // 与旧文同语句;此处亦在框架 onCreate 事务内、对本连接无效,
                        // 真正生效的是 onOpen(保留此行以逐字对齐旧 onCreate 流程)。
                        db.execSQL("PRAGMA foreign_keys=ON;")
                        db.execSQL(LegacySchemaSql.INSERT_DEFAULT_SELF_PARTICIPANT_SQL)
                    }

                    override fun onOpen(db: SupportSQLiteDatabase) {
                        // 事务外逐连接开启外键约束(行为增强,见类注释;legacy 从未生效)。
                        db.execSQL("PRAGMA foreign_keys=ON")
                    }
                })
                .build()
    }
}
