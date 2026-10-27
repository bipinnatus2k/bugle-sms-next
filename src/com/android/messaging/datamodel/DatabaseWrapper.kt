/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.messaging.datamodel

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteQueryBuilder
import android.database.sqlite.SQLiteStatement
import android.util.SparseArray

import com.android.messaging.R
import com.android.messaging.util.Assert
import com.android.messaging.util.LogUtil
import com.android.messaging.util.UiUtils

import java.util.Locale
import java.util.Stack

/**
 * S7b L3.3: Java -> Kotlin 忠实搬移。写路径的 SQLiteFullException 兜底、性能计时、
 * 事务深度栈与 endTransaction 的"未 setSuccessful"诊断逐行保留;notifyWrite 的
 * Room 失效桥挂点(setWriteListener)原样。
 */
class DatabaseWrapper internal constructor(private val mContext: Context, db: SQLiteDatabase) {
    private val mDatabase: SQLiteDatabase = db
    private val mLog: Boolean = LogUtil.isLoggable(LogUtil.BUGLE_DATABASE_PERF_TAG, LogUtil.VERBOSE)
    private val mCompiledStatements = SparseArray<SQLiteStatement>()

    fun getStatementInTransaction(index: Int, statement: String): SQLiteStatement {
        // Use transaction to serialize access to statements
        Assert.isTrue(mDatabase.inTransaction())
        var compiled = mCompiledStatements.get(index)
        if (compiled == null) {
            compiled = mDatabase.compileStatement(statement)
            Assert.isTrue(compiled.toString().contains(statement.trim { it <= ' ' }))
            mCompiledStatements.put(index, compiled)
        }
        return compiled
    }

    val context: Context
        get() = mContext

    fun beginTransaction() {
        val t1 = System.currentTimeMillis()

        // push the current time onto the transaction stack
        val f = TransactionData()
        f.time = t1
        sTransactionDepth.get().push(f)

        mDatabase.beginTransaction()
    }

    fun setTransactionSuccessful() {
        val f = sTransactionDepth.get().peek()
        f!!.transactionSuccessful = true
        mDatabase.setTransactionSuccessful()
    }

    fun endTransaction() {
        var t1: Long = 0
        var transactionStartTime: Long = 0
        val f = sTransactionDepth.get().pop()
        if (!f.transactionSuccessful) {
            LogUtil.w(TAG, "endTransaction without setting successful")
            for (st in Exception().stackTrace) {
                LogUtil.w(TAG, "    $st")
            }
        }
        if (mLog) {
            transactionStartTime = f.time
            t1 = System.currentTimeMillis()
        }
        try {
            mDatabase.endTransaction()
        } catch (ex: SQLiteFullException) {
            LogUtil.e(TAG, "Database full, unable to endTransaction", ex)
            UiUtils.showToastAtBottom(R.string.db_full)
        }
        if (f.transactionSuccessful) {
            notifyWrite()
        }
        if (mLog) {
            printTiming(t1, String.format(Locale.US,
                ">>> endTransaction (total for this transaction: %d)",
                System.currentTimeMillis() - transactionStartTime))
        }
    }

    fun yieldTransaction() {
        var yieldStartTime: Long = 0
        if (mLog) {
            yieldStartTime = System.currentTimeMillis()
        }
        val wasYielded = mDatabase.yieldIfContendedSafely()
        if (wasYielded && mLog) {
            printTiming(yieldStartTime, "yieldTransaction")
        }
    }

    fun insertWithOnConflict(searchTable: String, nullColumnHack: String?,
        initialValues: ContentValues?, conflictAlgorithm: Int) {
        var t1: Long = 0
        if (mLog) {
            t1 = System.currentTimeMillis()
        }
        try {
            mDatabase.insertWithOnConflict(searchTable, nullColumnHack, initialValues,
                conflictAlgorithm)
        } catch (ex: SQLiteFullException) {
            LogUtil.e(TAG, "Database full, unable to insertWithOnConflict", ex)
            UiUtils.showToastAtBottom(R.string.db_full)
        }
        if (mLog) {
            printTiming(t1, String.format(Locale.US,
                "insertWithOnConflict with %s", searchTable))
        }
    }

    fun query(searchTable: String, projection: Array<String>?, selection: String?,
        selectionArgs: Array<String>?, groupBy: String?, having: String?,
        orderBy: String?, limit: String?): Cursor {
        var t1: Long = 0
        if (mLog) {
            t1 = System.currentTimeMillis()
        }
        val cursor = mDatabase.query(searchTable, projection, selection, selectionArgs,
            groupBy, having, orderBy, limit)
        if (mLog) {
            printTiming(
                t1,
                String.format(Locale.US, "query %s with %s ==> %d",
                    searchTable, selection, cursor.count))
        }
        return cursor
    }

    fun query(searchTable: String, columns: Array<String>?, selection: String?,
        selectionArgs: Array<String>?, groupBy: String?, having: String?,
        orderBy: String?): Cursor {
        return query(
            searchTable, columns, selection, selectionArgs,
            groupBy, having, orderBy, null)
    }

    fun query(qb: SQLiteQueryBuilder, projection: Array<String>?, selection: String?,
        queryArgs: Array<String>?, groupBy: String?, having: String?,
        sortOrder: String?, limit: String?): Cursor {
        var t1: Long = 0
        if (mLog) {
            t1 = System.currentTimeMillis()
        }
        val cursor = qb.query(mDatabase, projection, selection, queryArgs, groupBy,
            having, sortOrder, limit)
        if (mLog) {
            printTiming(
                t1,
                String.format(Locale.US, "query %s with %s ==> %d",
                    qb.tables, selection, cursor.count))
        }
        return cursor
    }

    fun queryNumEntries(table: String, selection: String,
        selectionArgs: Array<String>?): Long {
        var t1: Long = 0
        if (mLog) {
            t1 = System.currentTimeMillis()
        }
        val retval = DatabaseUtils.queryNumEntries(mDatabase, table, selection, selectionArgs)
        if (mLog) {
            printTiming(
                t1,
                String.format(Locale.US, "queryNumEntries %s with %s ==> %d", table,
                    selection, retval))
        }
        return retval
    }

    fun rawQuery(sql: String, args: Array<String>?): Cursor {
        var t1: Long = 0
        if (mLog) {
            t1 = System.currentTimeMillis()
        }
        val cursor = mDatabase.rawQuery(sql, args)
        if (mLog) {
            printTiming(
                t1,
                String.format(Locale.US, "rawQuery %s ==> %d", sql, cursor.count))
        }
        return cursor
    }

    fun update(table: String, values: ContentValues, selection: String,
        selectionArgs: Array<String>?): Int {
        var t1: Long = 0
        if (mLog) {
            t1 = System.currentTimeMillis()
        }
        notifyWrite()
        var count = 0
        try {
            count = mDatabase.update(table, values, selection, selectionArgs)
        } catch (ex: SQLiteFullException) {
            LogUtil.e(TAG, "Database full, unable to update", ex)
            UiUtils.showToastAtBottom(R.string.db_full)
        }
        if (mLog) {
            printTiming(t1, String.format(Locale.US, "update %s with %s ==> %d",
                table, selection, count))
        }
        return count
    }

    fun delete(table: String, whereClause: String, whereArgs: Array<String>?): Int {
        var t1: Long = 0
        if (mLog) {
            t1 = System.currentTimeMillis()
        }
        notifyWrite()
        var count = 0
        try {
            count = mDatabase.delete(table, whereClause, whereArgs)
        } catch (ex: SQLiteFullException) {
            LogUtil.e(TAG, "Database full, unable to delete", ex)
            UiUtils.showToastAtBottom(R.string.db_full)
        }
        if (mLog) {
            printTiming(t1,
                String.format(Locale.US, "delete from %s with %s ==> %d", table,
                    whereClause, count))
        }
        return count
    }

    fun insert(table: String, nullColumnHack: String?, values: ContentValues?): Long {
        var t1: Long = 0
        if (mLog) {
            t1 = System.currentTimeMillis()
        }
        notifyWrite()
        var rowId: Long = -1
        try {
            rowId = mDatabase.insert(table, nullColumnHack, values)
        } catch (ex: SQLiteFullException) {
            LogUtil.e(TAG, "Database full, unable to insert", ex)
            UiUtils.showToastAtBottom(R.string.db_full)
        }
        if (mLog) {
            printTiming(t1, String.format(Locale.US, "insert to %s", table))
        }
        return rowId
    }

    fun replace(table: String, nullColumnHack: String?, values: ContentValues?): Long {
        var t1: Long = 0
        if (mLog) {
            t1 = System.currentTimeMillis()
        }
        var rowId: Long = -1
        try {
            rowId = mDatabase.replace(table, nullColumnHack, values)
        } catch (ex: SQLiteFullException) {
            LogUtil.e(TAG, "Database full, unable to replace", ex)
            UiUtils.showToastAtBottom(R.string.db_full)
        }
        if (mLog) {
            printTiming(t1, String.format(Locale.US, "replace to %s", table))
        }
        return rowId
    }

    fun setLocale(locale: Locale) {
        mDatabase.setLocale(locale)
    }

    fun execSQL(sql: String, bindArgs: Array<String>) {
        var t1: Long = 0
        if (mLog) {
            t1 = System.currentTimeMillis()
        }
        notifyWrite()
        try {
            mDatabase.execSQL(sql, bindArgs)
        } catch (ex: SQLiteFullException) {
            LogUtil.e(TAG, "Database full, unable to execSQL", ex)
            UiUtils.showToastAtBottom(R.string.db_full)
        }

        if (mLog) {
            printTiming(t1, String.format(Locale.US, "execSQL %s", sql))
        }
    }

    fun execSQL(sql: String) {
        var t1: Long = 0
        if (mLog) {
            t1 = System.currentTimeMillis()
        }
        notifyWrite()
        try {
            mDatabase.execSQL(sql)
        } catch (ex: SQLiteFullException) {
            LogUtil.e(TAG, "Database full, unable to execSQL", ex)
            UiUtils.showToastAtBottom(R.string.db_full)
        }

        if (mLog) {
            printTiming(t1, String.format(Locale.US, "execSQL %s", sql))
        }
    }

    fun execSQLUpdateDelete(sql: String): Int {
        var t1: Long = 0
        if (mLog) {
            t1 = System.currentTimeMillis()
        }
        val statement = mDatabase.compileStatement(sql)
        var rowsUpdated = 0
        try {
            rowsUpdated = statement.executeUpdateDelete()
        } catch (ex: SQLiteFullException) {
            LogUtil.e(TAG, "Database full, unable to execSQLUpdateDelete", ex)
            UiUtils.showToastAtBottom(R.string.db_full)
        }
        if (mLog) {
            printTiming(t1, String.format(Locale.US, "execSQLUpdateDelete %s", sql))
        }
        return rowsUpdated
    }

    /**
     * 包装的 Room 桥接裸连接(S13② 收口门:原名随白名单收口改名 unwrap;调用点随改名
     * 迁移,返回对象与语义不变)。
     */
    fun unwrap(): SQLiteDatabase {
        return mDatabase
    }

    private class TransactionData {
        var time: Long = 0
        var transactionSuccessful = false
    }

    companion object {
        /**
         * Phase 6 收敛:legacy 写连接不再触发 Room 失效(SQLite 临时触发器仅对本连接生效)。
         * :app 在 Room 接管后经此挂"写入 → InvalidationTracker.refreshVersionsAsync()"监听,
         * 使 legacy 连接上的每一次成功写入都会驱动新栈的 Flow 重放。null = 未接线(测试/过渡)。
         */
        @Volatile
        private var sWriteListener: Runnable? = null

        @JvmStatic
        fun setWriteListener(listener: Runnable?) {
            sWriteListener = listener
        }

        private fun notifyWrite() {
            val listener = sWriteListener
            listener?.run()
        }

        private val TAG = LogUtil.BUGLE_DATABASE_TAG

        private const val sTimingThreshold = 50 // in milliseconds

        const val INDEX_INSERT_MESSAGE_PART = 0
        const val INDEX_INSERT_MESSAGE = 1
        const val INDEX_QUERY_CONVERSATIONS_LATEST_MESSAGE = 2
        const val INDEX_QUERY_MESSAGES_LATEST_MESSAGE = 3

        // track transaction on a per thread basis
        private val sTransactionDepth =
            ThreadLocal.withInitial { Stack<TransactionData>() }

        private val sFormatStrings = arrayOf(
            "took %d ms to %s",
            "   took %d ms to %s",
            "      took %d ms to %s",
        )

        private fun printTiming(t1: Long, msg: String) {
            val transactionDepth = sTransactionDepth.get().size
            val t2 = System.currentTimeMillis()
            val delta = t2 - t1
            if (delta > sTimingThreshold) {
                LogUtil.v(LogUtil.BUGLE_DATABASE_PERF_TAG, String.format(Locale.US,
                    sFormatStrings[Math.min(sFormatStrings.size - 1, transactionDepth)],
                    delta,
                    msg))
            }
        }
    }
}
