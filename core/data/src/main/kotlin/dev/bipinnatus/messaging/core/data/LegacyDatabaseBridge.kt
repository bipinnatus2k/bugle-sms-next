package dev.bipinnatus.messaging.core.data

import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * phase-2 X2 — schema 所有权转移桥(ADR-0001)。
 *
 * [BugleDatabase](Room)自本票起是 bugle_db 的**唯一 opener / 建库者**;旧栈
 * (`DatabaseHelper`/`DatabaseWrapper`,AOSP legacy)不再自己打开文件,而是经由本桥拿到
 * Room 打开的底层框架连接:
 *
 * ```
 * BugleApplication(bootstrap 线程)
 *   └─ BugleDatabase.create(context)          // Room 建库/开库(含 callback:触发器/self 行)
 *        └─ openAndSetHandle(db)              // 打开 + 解包 FrameworkSQLiteDatabase.getWrappedDb()
 *             └─ LegacyDatabaseBridge.setHandle(raw)
 *                  └─ DatabaseHelper.getDatabase()   // legacy:有句柄 → 包成 DatabaseWrapper 返回
 * ```
 *
 * **为什么 Room 能绕过 identity 校验接管(关键论证,x1-report "意外获得的 X2 输入")**:
 * Room 2.8 打开一个**非 Room 建的**同版本文件时,checkIdentity 会因 legacy 味差异
 * (x1-report D2 主键 NOT NULL 显式性、D5 类型名、缺 room_master_table 身份行)抛
 * "Pre-packaged database has an invalid schema"。本桥成立的条件是:**接管之后,这个产品
 * 流程里不再存在 legacy 建的库文件**——
 *  1. 本应用是新包(applicationId `dev.bipinnatus.messaging`,与 AOSP 旧包名不同),数据
 *     目录全新,不存在升级继承下来的旧 bugle_db;用户历史按 ADR-0003 走 Sync 重建,而非
 *     复制旧文件;
 *  2. 接管后文件的第一个 opener 恒为 Room(onCreate 由 Room 的 @Entity/@Index/@DatabaseView
 *     + Callback 生成,天然带着 D1–D4 的 Room 味差异与 room_master_table);
 *  3. 旧 `DatabaseHelper` 的 onCreate/onUpgrade/onDowngrade 在桥接后不可达(见其源内注释),
 *     无法再造出 legacy 味文件。
 *
 * 因此 Room 的 checkIdentity 只会见到(或重建)Room 自己的 schema——identity 校验恒过。
 * 若未来引入"导入旧包数据文件"之类的路径,必须先走显式迁移/重建,不得直接喂给本桥。
 *
 * 线程约定:句柄只写一次(bootstrap),读写均加锁;[getHandle] 在句柄未就绪时返回 null,
 * 调用方(legacy `DatabaseHelper.getDatabase()`)据此走它自己的过渡兜底。
 */
object LegacyDatabaseBridge {

    @Volatile
    private var handle: SQLiteDatabase? = null

    /** 交出 Room 打开的底层框架连接(bootstrap 成功后调用;重复调用以最后一次为准)。 */
    @JvmStatic
    @Synchronized
    fun setHandle(db: SQLiteDatabase) {
        handle = db
    }

    /** Room 侧底层连接;尚未 bootstrap 时为 null。 */
    @JvmStatic
    @Synchronized
    fun getHandle(): SQLiteDatabase? = handle

    /** 清除句柄(test teardown / 重建 bootstrap 用;不负责关闭底层连接)。 */
    @JvmStatic
    @Synchronized
    fun clearHandle() {
        handle = null
    }

    /**
     * 一站式 bootstrap:[create] 建实例,并在**调用线程**(须为工作线程,与 legacy
     * `Assert.isNotMainThread()` 纪律一致)上打开、把底层框架连接交给 [setHandle]。
     *
     * 签名只含 android 框架类型是有意的:调用方(:app 的 BugleApplication)无须把 Room
     * 类型拉进自己的编译类路径(:core:data 将 room-runtime 收在 implementation)。
     */
    @JvmStatic
    fun openAndSetHandle(context: android.content.Context) {
        openAndSetHandle(BugleDatabase.create(context))
    }

    /**
     * 打开 [database](在调用线程上,须为工作线程,与 legacy `Assert.isNotMainThread()` 纪律
     * 一致)并把解包出的框架连接交给 [setHandle]。
     */
    @JvmStatic
    fun openAndSetHandle(database: BugleDatabase) {
        setHandle(unwrap(database.openHelper.writableDatabase))
    }

    /**
     * 解包说明:Room 的 [SupportSQLiteDatabase] 实现类是 sqlite-framework 的
     * `FrameworkSQLiteDatabase`,底层框架连接在其私有 `delegate` 字段。androidx.sqlite
     * 2.6.2 起**该类整个 internal**(旧公开 API `getWrappedDb()` 已移除),编译期引用与
     * cast 均不可行,故按运行时类型反射取字段;产物与 legacy `DatabaseWrapper` 构造参数
     * 同型,旧 SQL 原样执行(ADR-0001:先映射后重设计的"桥接句柄"路径)。
     * androidx.sqlite 若改名该字段,此处以显式错误快速失败(而不是静默错型)。
     */
    private fun unwrap(support: SupportSQLiteDatabase): SQLiteDatabase =
        try {
            val field = support.javaClass.getDeclaredField("delegate")
            field.isAccessible = true
            field.get(support) as SQLiteDatabase
        } catch (e: NoSuchFieldException) {
            throw IllegalStateException(
                "Cannot unwrap the raw SQLiteDatabase from " + support.javaClass.name +
                    ": expected private field 'delegate' (androidx.sqlite 2.6.2). Update " +
                    "LegacyDatabaseBridge.unwrap when androidx.sqlite changes its layout.", e)
        }
}
