package dev.bipinnatus.messaging.arch.data.trace

import android.database.Cursor
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import java.util.Base64

/** Captures and restores canonical logical snapshots of the validation database. */
class Snapshotter(private val db: ValidationDatabase) {

    private val tables = listOf(
        "conversations",
        "messages",
        "parts",
        "message_bigrams",
        "send_receipt_expectations",
        "send_receipts",
        "notification_ledger",
        "sync_state",
    )

    fun capture(): LogicalSnapshot {
        val sqlite = db.openHelper.writableDatabase
        val tablesMap = LinkedHashMap<String, LogicalSnapshot.TableData>()
        for (table in tables) {
            val columns = ArrayList<String>()
            sqlite.query("PRAGMA table_info($table)").use { c ->
                while (c.moveToNext()) columns.add(c.getString(1))
            }
            val rows = ArrayList<List<Any?>>()
            sqlite.query("SELECT * FROM $table").use { c ->
                while (c.moveToNext()) {
                    val row = ArrayList<Any?>(c.columnCount)
                    for (i in 0 until c.columnCount) {
                        row.add(
                            when (c.getType(i)) {
                                Cursor.FIELD_TYPE_NULL -> null
                                Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                                Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                                Cursor.FIELD_TYPE_BLOB ->
                                    Base64.getEncoder().encodeToString(c.getBlob(i))
                                else -> c.getString(i)
                            },
                        )
                    }
                    rows.add(row)
                }
            }
            tablesMap[table] = LogicalSnapshot.TableData(columns, rows)
        }
        val sequences = LinkedHashMap<String, Long>()
        if (hasSequenceTable()) {
            sqlite.query("SELECT name, seq FROM sqlite_sequence").use { c ->
                while (c.moveToNext()) sequences[c.getString(0)] = c.getLong(1)
            }
        }
        return LogicalSnapshot(tablesMap, sequences)
    }

    fun restore(snapshot: LogicalSnapshot) {
        val sqlite = db.openHelper.writableDatabase
        sqlite.beginTransaction()
        try {
            for (table in tables.reversed()) sqlite.execSQL("DELETE FROM $table")
            for (table in tables) {
                val data = snapshot.tables[table] ?: continue
                if (data.rows.isEmpty()) continue
                val columns = data.columns.joinToString(",") { "`$it`" }
                val placeholders = data.columns.joinToString(",") { "?" }
                val sql = "INSERT INTO $table ($columns) VALUES ($placeholders)"
                for (row in data.rows) {
                    sqlite.execSQL(sql, row.toTypedArray())
                }
            }
            if (hasSequenceTable()) {
                sqlite.execSQL("DELETE FROM sqlite_sequence")
                for ((name, seq) in snapshot.sequences) {
                    sqlite.execSQL(
                        "INSERT INTO sqlite_sequence(name, seq) VALUES (?, ?)",
                        arrayOf<Any?>(name, seq),
                    )
                }
            }
            sqlite.setTransactionSuccessful()
        } finally {
            sqlite.endTransaction()
        }
    }

    private fun hasSequenceTable(): Boolean =
        db.openHelper.writableDatabase.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'sqlite_sequence'",
        ).use { it.moveToFirst() }
}
