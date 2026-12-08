package dev.bipinnatus.messaging.core.data

import android.content.Context
import android.util.Log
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
        dev.bipinnatus.messaging.core.data.entity.SendReceiptEntity::class,
        dev.bipinnatus.messaging.core.data.entity.SendReceiptExpectationEntity::class,
        dev.bipinnatus.messaging.core.data.entity.MessageAnalysisEntity::class,
        dev.bipinnatus.messaging.core.data.entity.InterceptCodeRuleEntity::class,
        dev.bipinnatus.messaging.core.data.entity.InterceptSpamRuleEntity::class,
        dev.bipinnatus.messaging.core.data.entity.InterceptSenderRuleEntity::class,
        dev.bipinnatus.messaging.core.data.entity.AnalysisFeedbackEntity::class,
        dev.bipinnatus.messaging.core.data.entity.RcsMessageMapEntity::class,
    ],
    views = [
        ConversationListView::class,
        ConversationImagePartsView::class,
        DraftPartsView::class,
    ],
    version = 8,
    exportSchema = true,
)
abstract class BugleDatabase : RoomDatabase() {

    /**
     * 会话域 DAO(phase-2 X3 新增;X1 时库内尚无 DAO)。列表/消息流/草稿的 Flow 查询,
     * 语义与旧码对照集中在 [ConversationDao] KDoc。
     */
    abstract fun conversationDao(): ConversationDao

    /**
     * 发送回执台账 DAO(S11/T11.1):sent 回执的持久化聚合(运行期 + manifest 双路
     * 写入),语义见 [SendReceiptDao] KDoc。
     */
    abstract fun sendReceiptDao(): dev.bipinnatus.messaging.core.data.dao.SendReceiptDao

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

    /** S4:通知查询(消息/失败通知的数据面)。 */
    abstract fun notificationDao(): dev.bipinnatus.messaging.core.data.dao.NotificationDao

    /** D1:调试检查器。 */
    abstract fun debugDao(): dev.bipinnatus.messaging.core.data.dao.DebugDao

    /** U7:复合搜索 DAO(关键词 × 卡号;纯查面,只引用既有表,不触实体/schema 无版本升级)。 */
    abstract fun searchDao(): dev.bipinnatus.messaging.core.data.dao.SearchDao

    /** u9:消息分析侧表(接收门禁写入 + 垃圾隔离读面)。 */
    abstract fun analysisDao(): dev.bipinnatus.messaging.core.data.dao.AnalysisDao

    /** u12/03:RCS 消息映射(Provider 消息 id ↔ 本地消息行;入向幂等 + 出向状态路由)。 */
    abstract fun rcsMessageMapDao(): dev.bipinnatus.messaging.core.data.dao.RcsMessageMapDao

    /** u10:自定义拦截规则三表(验证码规则/垃圾规则/发件人白黑)。 */
    abstract fun interceptRuleDao(): dev.bipinnatus.messaging.core.data.dao.InterceptRuleDao

    companion object {
        /** 与 legacy `DatabaseHelper.DATABASE_NAME` 同名(X2 接管同一文件)。 */
        const val DATABASE_NAME: String = "bugle_db"

        /**
         * S11/T11.1 schema:发送回执台账两表(见 SendReceiptEntity KDoc)。生产装配
         * (DataModule)传入 [create] 的 migrations;测试自空库建表自然获得 v3。
         */
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `send_receipts` (" +
                        "`message_uri` TEXT NOT NULL, `part_id` INTEGER NOT NULL, " +
                        "`result_code` INTEGER NOT NULL, `received_at` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`message_uri`, `part_id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `send_receipt_expectations` (" +
                        "`message_uri` TEXT NOT NULL, `parts_total` INTEGER NOT NULL, " +
                        "`armed_at` INTEGER NOT NULL, PRIMARY KEY(`message_uri`))",
                )
            }
        }

        /**
         * v3→v4 纯数据迁移(2026-10-08 头像修复的存量收口):createAvatarUri 补上
         * profile_photo_uri 优先语义(旧 AvatarUriUtil.java:189-190)之前,1:1 会话的
         * `icon` 列写的是 legacy messaging:// letter-tile 协议 URI——legacy AvatarView
         * 能解析,现代渲染面(Coil 头像加载 / NotificationImages)不能,列表头像
         * 恒回退首字。本迁移把存量 tile URI(及 NULL)回填为参与者行的真照片
         * `profile_photo_uri`(PhoneLookup.PHOTO_URI,content://);仅限单参与者会话
         * (群发的 icon = 拼合 tile 语义,保留);已是照片 URI 的行不动。
         * 之后的新写入面由 SyncConversationOrchestrator.createAvatarUri 承担。
         */
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                // EXISTS 守卫必须有:标量子查询无命中行时返回 NULL,无守卫会把"参与者
                // 无照片"的存量 tile icon 抹成 NULL(裁判测试
                // IconBackfillMigrationTest.oneToOne_noParticipantPhoto_keepsTile 锁定)。
                db.execSQL(
                    "UPDATE conversations SET icon = (" +
                        "SELECT p.profile_photo_uri " +
                        "FROM conversation_participants cp " +
                        "JOIN participants p ON p._id = cp.participant_id " +
                        "WHERE cp.conversation_id = conversations._id " +
                        "AND p.profile_photo_uri IS NOT NULL AND p.profile_photo_uri != '' " +
                        "ORDER BY p._id LIMIT 1) " +
                        "WHERE (SELECT COUNT(*) FROM conversation_participants cp2 " +
                        "WHERE cp2.conversation_id = conversations._id) = 1 " +
                        "AND (icon IS NULL OR icon LIKE 'messaging://%') " +
                        "AND EXISTS (" +
                        "SELECT 1 FROM conversation_participants cp3 " +
                        "JOIN participants p3 ON p3._id = cp3.participant_id " +
                        "WHERE cp3.conversation_id = conversations._id " +
                        "AND p3.profile_photo_uri IS NOT NULL AND p3.profile_photo_uri != '')",
                )
            }
        }

        /**
         * u9 T2 schema:消息分析侧表(见 [MessageAnalysisEntity] KDoc)。纯 CREATE
         * TABLE,无数据回填;生产装配(DataModule)传入 [create] 的 migrations,测试
         * 自空库建表自然获得 v5。FK 子句须与 Room 生成的 DDL 逐字一致(含
         * ON UPDATE NO ACTION),否则 Room schema 校验在运行期 mismatch。
         */
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `message_analysis` (" +
                        "`message_id` INTEGER NOT NULL, `spam_verdict` TEXT NOT NULL, " +
                        "`spam_score` REAL NOT NULL, `spam_source` TEXT NOT NULL, " +
                        "`verification_code` TEXT, `tags` TEXT, `latency_us` INTEGER NOT NULL, " +
                        "`analyzed_at` INTEGER NOT NULL, `intercepted` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`message_id`), " +
                        "FOREIGN KEY(`message_id`) REFERENCES `messages`(`_id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
            }
        }

        /**
         * u10 schema:自定义拦截规则三表(验证码规则/垃圾规则/发件人白黑;纯 CREATE
         * TABLE,无回填)。Room 生成的 FK/UNIQUE 子句此处无(三表均无外键;sender
         * 表 destination 列 UNIQUE 由 @ColumnInfo 的 UNIQUE 索引承载——见实体注释)。
         */
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `intercept_code_rules` (" +
                        "`_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`keyword` TEXT NOT NULL, `candidate_regex` TEXT NOT NULL, " +
                        "`sender_pattern` TEXT)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `intercept_spam_rules` (" +
                        "`_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`pattern` TEXT NOT NULL, `is_regex` INTEGER NOT NULL, " +
                        "`weight` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `intercept_sender_rules` (" +
                        "`_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`destination` TEXT NOT NULL, `allow` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_intercept_sender_rules_destination` " +
                        "ON `intercept_sender_rules` (`destination`)",
                )
            }
        }

        /**
         * u11 schema:反馈事件表(误报/漏报修正流水,审计 + T6 语料;纯 CREATE
         * TABLE,无回填)。
         */
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `analysis_feedback` (" +
                        "`_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`message_id` INTEGER NOT NULL, `event` TEXT NOT NULL, " +
                        "`previous_verdict` TEXT, `created_at` INTEGER NOT NULL)",
                )
            }
        }

        /**
         * u12/03 schema:RCS 消息映射表(Provider 消息 id ↔ 本地消息行)。纯 CREATE
         * TABLE + 两个索引,无回填。唯一索引 `rcs_message_id` 是入向重投幂等的锚。
         */
        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `rcs_message_map` (" +
                        "`_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`rcs_message_id` TEXT NOT NULL, `message_id` INTEGER NOT NULL, " +
                        "`direction` INTEGER NOT NULL DEFAULT 0, " +
                        "`sub_id` INTEGER NOT NULL DEFAULT -1, `group_id` TEXT, " +
                        "FOREIGN KEY(`message_id`) REFERENCES `messages`(`_id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "`index_rcs_message_map_rcs_message_id` " +
                        "ON `rcs_message_map` (`rcs_message_id`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_rcs_message_map_message_id` " +
                        "ON `rcs_message_map` (`message_id`)",
                )
            }
        }

        /** legacy 库的当前版本(res/values/versions.xml database_version)。 */
        const val DATABASE_VERSION: Int = 2

        /**
         * 构建映射 bugle_db 的 Room 实例(不打开;打开发生在首个访问,建议置于工作线程,
         * 与 legacy `Assert.isNotMainThread()` 的纪律一致)。
         *
         * DAO 自 phase-2 X3 起挂在 [conversationDao](X1 时库内无 DAO)。[databaseName] 缺省为
         * legacy 同名文件(X2 接管);SchemaParityTest 用独立文件名与 legacy 库并行双开。
         *
         * **[migrations] 死参数处置(phase-2 回写③,Y1 落定)**:该参数是迁移票(Y3/Y4 后)
         * 的预订位——存量库接管升级届时以 @Migration 对象传入。Y1 的裁决是**保留参数、维持
         * 默认空列表**(票面给定的两种形态之一):今天没有任何调用方传它,但它带缺省值、
         * 语义自明、由本注释明确登记为预订位,而非"无人能填的死参数";现在删除、迁移票再加回
         * 只会造成公共签名反复横跳。默认空列表下行为 = 不注册任何迁移(Room 遇版本不符按
         * 其默认策略处理),与 X1 以来的实际行为一致。
         */
        @JvmStatic
        @JvmOverloads
        fun create(
            context: Context,
            databaseName: String = DATABASE_NAME,
            migrations: List<Migration> = emptyList(),
        ): BugleDatabase =
            Room.databaseBuilder(context.applicationContext, BugleDatabase::class.java, databaseName)
                // 真机测量(2026-10-28,ConvEntryPerf):AUTOMATIC 在低内存设备降级
                // TRUNCATE——写事务独占并阻塞读,进场 markRead 的 roomTx 腿把分页首载
                // 跨住 5 秒(10 条消息的会话,纯锁等待非行数)。显式 WAL 让读写并发,
                // 串行链消失;SMS 库用 WAL 是常规安全面。
                .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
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
                        // 真机测量桩(临时,量完移除):journal 模式读数,验证 WAL 生效。
                        // (第三层探针原计划的全量 SQL 回调不可用:FrameworkSQLiteDatabase
                        // 与 setQueryCallback 在 androidx.sqlite 中是 internal;持有者改由
                        // sync.immediateSync 窗口日志与 txAcquired 时点相关定位。)
                        db.query("PRAGMA journal_mode").use { cursor ->
                            if (cursor.moveToFirst()) {
                                Log.i("ConvEntryPerf", "db.journal=" + cursor.getString(0))
                            }
                        }
                        // 真机反馈确认(2026-11-02,用户清数据后停摆消失):大存量库上
                        // WAL 默认 checkpoint(passive,阈值 ~4MB)发生在写事务收尾路径
                        // ——checkpoint 要把 WAL 合并回主库,大库上重写脏页可达秒级,
                        // 正是 markRead/首载"同窗解封、时长随库而非行数"的持有者。
                        // 处置:①checkpoint 阈值压小(PASSIVE 且小块递增,合并成本
                        // 摊薄);②写事务收尾不再触发大合并。设置型 PRAGMA 带返回行,
                        // 必须走 query 非 execSQL(Robolectric 的 SQLiteOpenHelper 校验
                        // "Queries can be performed using query or rawQuery only")。
                        db.query("PRAGMA wal_autocheckpoint=256").use { cursor ->
                            cursor.moveToFirst()
                            Log.i("ConvEntryPerf", "db.walAutocheckpoint=" + cursor.getString(0))
                        }
                    }
                })
                .build()
    }
}
