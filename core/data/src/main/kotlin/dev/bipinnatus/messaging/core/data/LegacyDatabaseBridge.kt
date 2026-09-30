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
 * [awaitHandle](Y1 起 legacy `DatabaseHelper.getDatabase()` 的唯一取句柄路径)则**阻塞等待**
 * 句柄就绪——这个等待本身就是 Y1 的确定性启动屏障:任何 legacy DB 访问都先于 Room bootstrap
 * 完成而不可通过(phase-2 回写阻塞项①②:过渡兜底分支已随 Y1 删除,Room 是 bugle_db 唯一
 * opener,旧 helper 不得自开文件)。
 */
object LegacyDatabaseBridge {

    /**
     * [awaitHandle] 的默认预算:bootstrap 只做一次本地文件 open(毫秒级),5s 已高出若干数量级;
     * 超预算即判定 bootstrap 根本没跑(生产接线断 / 测试环境没走 CharacterizationTestRule),
     * 快速失败附诊断,胜过静默兜底自开。
     */
    const val DEFAULT_AWAIT_TIMEOUT_MILLIS: Long = 5_000L

    /** [awaitHandle] 的轮询间隔(取舍见其 KDoc:简单优先,粒度相对预算可忽略)。 */
    private const val POLL_INTERVAL_MILLIS: Long = 100L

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

    /**
     * 阻塞等待句柄就绪(Y1,phase-2 回写阻塞项①②的落地形态):bootstrap 尚未交棒时,
     * 以 [POLL_INTERVAL_MILLIS] 轮询直到 [setHandle] 落棒,或在 [timeoutMillis] 预算耗尽时
     * 抛 [IllegalStateException] 快速失败并附诊断。调用方须为工作线程(legacy
     * `DatabaseHelper.getDatabase()` 顶部的 `Assert.isNotMainThread()` 保证)。
     *
     * **取舍:轮询而非监听回调 + CountDownLatch(票面给的两个选项中"简单优先")**:
     *  - 回调方案要求桥新增注册/反注册 API,而回调注册本身又是一份跨测试存活的静态状态
     *    (clearHandle 还得负责唤醒/复位等待者)——正是本迁移屡次踩坑的静态残留类别
     *    (sHelperInstance、participant 缓存、桥句柄),CharacterizationTestRule 还得逐处适配清理;
     *  - bootstrap 是毫秒级本地 open,轮询 100ms 的粒度损耗相对 5s 预算可忽略;
     *  - getHandle() 的锁只覆盖瞬时读,轮询不长期持锁,无死锁面。
     *
     * **屏障语义(阻塞项②的论证核心)**:这是"第一次 DB 访问"处的确定性屏障——任何 legacy
     * SQL 都必经 `DatabaseHelper.getDatabase()` → 本方法,故 Room bootstrap 的 open 严格先于
     * 一切 legacy 访问完成;主线程永不触达此处(`Assert.isNotMainThread()`),不存在 ANR 面。
     */
    @JvmStatic
    @JvmOverloads
    fun awaitHandle(timeoutMillis: Long = DEFAULT_AWAIT_TIMEOUT_MILLIS): SQLiteDatabase {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (true) {
            getHandle()?.let { return it }
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0) {
                throw IllegalStateException(
                    "LegacyDatabaseBridge: no Room-owned bugle_db handle within " + timeoutMillis +
                        "ms. Diagnosis: the Room bootstrap must run before any legacy DB access - " +
                        "in production BugleApplication.bootstrapRoomDatabase() opens the Room " +
                        "database on a background thread and hands the raw connection to this " +
                        "bridge; in Robolectric tests CharacterizationTestRule performs the same " +
                        "handover in setUp. Seeing this means the bootstrap never ran (broken " +
                        "wiring, or a test environment that bypasses the rule) or Room open " +
                        "exceeded the budget. Self-opening bugle_db from the legacy helper is " +
                        "forbidden since Y1 removed that fallback: Room is the sole opener " +
                        "(ADR-0001) and a second opener would pin a legacy connection / fail " +
                        "Room's identity check.")
            }
            try {
                Thread.sleep(minOf(POLL_INTERVAL_MILLIS, remaining))
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IllegalStateException(
                    "Interrupted while awaiting the Room-owned bugle_db handle (bootstrap handover)",
                    e)
            }
        }
    }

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
