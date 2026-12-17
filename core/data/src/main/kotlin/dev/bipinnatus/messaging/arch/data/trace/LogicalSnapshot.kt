package dev.bipinnatus.messaging.arch.data.trace

import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * Canonical logical snapshot of every table relevant to outbox/notification/system
 * reconciliation. Used for state hashing, checkpoint diffs and time-travel replay.
 */
data class LogicalSnapshot(
    val tables: Map<String, TableData>,
    val sequences: Map<String, Long>,
    val schemaVersion: Int = 1,
) {
    data class TableData(val columns: List<String>, val rows: List<List<Any?>>)

    fun canonicalString(): String = buildString {
        append("schema=").append(schemaVersion).append('\n')
        for (name in tables.keys.sorted()) {
            val table = tables.getValue(name)
            append("table=").append(name).append('|')
            append(table.columns.joinToString(",")).append('|')
            append(table.rows.map { canonicalRow(it) }.sorted().joinToString(";"))
            append('\n')
        }
        append("seq=")
        append(sequences.keys.sorted().joinToString(";") { "$it=${sequences.getValue(it)}" })
    }

    fun sha256(): String = MessageDigest.getInstance("SHA-256")
        .digest(canonicalString().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun toJsonString(): String {
        val root = JSONObject()
        root.put("schemaVersion", schemaVersion)
        val tablesObj = JSONObject()
        for (name in tables.keys.sorted()) {
            val table = tables.getValue(name)
            val t = JSONObject()
            t.put("columns", JSONArray(table.columns))
            val rowsArr = JSONArray()
            for (row in table.rows) {
                val r = JSONArray()
                for (value in row) r.put(jsonValue(value))
                rowsArr.put(r)
            }
            t.put("rows", rowsArr)
            tablesObj.put(name, t)
        }
        root.put("tables", tablesObj)
        val seq = JSONObject()
        for (name in sequences.keys.sorted()) seq.put(name, sequences.getValue(name))
        root.put("sequences", seq)
        return root.toString()
    }

    /** Human-readable row-level diff (this minus other for '-', other minus this for '+'). */
    fun diff(other: LogicalSnapshot): List<String> {
        val lines = ArrayList<String>()
        val names = (tables.keys + other.tables.keys).toSortedSet()
        for (name in names) {
            val a = tables[name]
            val b = other.tables[name]
            if (a == null) {
                lines.add("+table $name")
                continue
            }
            if (b == null) {
                lines.add("-table $name")
                continue
            }
            if (a.columns != b.columns) {
                lines.add("~columns $name: ${a.columns} -> ${b.columns}")
            }
            val aRows = a.rows.map { canonicalRow(it) }.toSet()
            val bRows = b.rows.map { canonicalRow(it) }.toSet()
            for (row in (bRows - aRows).sorted()) lines.add("+$name $row")
            for (row in (aRows - bRows).sorted()) lines.add("-$name $row")
        }
        val seqNames = (sequences.keys + other.sequences.keys).toSortedSet()
        for (name in seqNames) {
            if (sequences[name] != other.sequences[name]) {
                lines.add("~seq $name: ${sequences[name]} -> ${other.sequences[name]}")
            }
        }
        return lines
    }

    companion object {
        fun fromJsonString(text: String): LogicalSnapshot {
            val root = JSONObject(text)
            val tablesObj = root.getJSONObject("tables")
            val tables = LinkedHashMap<String, TableData>()
            for (name in tablesObj.keys()) {
                val t = tablesObj.getJSONObject(name)
                val columnsArr = t.getJSONArray("columns")
                val columns = ArrayList<String>()
                for (i in 0 until columnsArr.length()) columns.add(columnsArr.getString(i))
                val rowsArr = t.getJSONArray("rows")
                val rows = ArrayList<List<Any?>>()
                for (i in 0 until rowsArr.length()) {
                    val r = rowsArr.getJSONArray(i)
                    val row = ArrayList<Any?>(r.length())
                    for (j in 0 until r.length()) row.add(fromJsonValue(r.get(j)))
                    rows.add(row)
                }
                tables[name] = TableData(columns, rows)
            }
            val seqObj = root.optJSONObject("sequences") ?: JSONObject()
            val sequences = LinkedHashMap<String, Long>()
            for (name in seqObj.keys()) sequences[name] = seqObj.getLong(name)
            return LogicalSnapshot(tables, sequences, root.optInt("schemaVersion", 1))
        }

        fun canonicalRow(row: List<Any?>): String = row.joinToString("\u0001") { encodeValue(it) }

        private fun encodeValue(value: Any?): String = when (value) {
            null -> "N"
            is Long -> "I:$value"
            is Int -> "I:$value"
            is Double -> "D:$value"
            is Float -> "D:$value"
            is Boolean -> "B:$value"
            is String -> "S:" + value
                .replace("\\", "\\\\")
                .replace("\u0001", "\\u0001")
                .replace("\u0002", "\\u0002")
            else -> "O:$value"
        }

        private fun jsonValue(value: Any?): Any = when (value) {
            null -> JSONObject.NULL
            is Long, is Int, is Double, is Float, is Boolean, is String -> value
            else -> value.toString()
        }

        private fun fromJsonValue(value: Any?): Any? {
            if (value == null || value == JSONObject.NULL) return null
            return when (value) {
                is Int -> value.toLong()
                is Long -> value
                is Double -> if (value % 1.0 == 0.0 && !value.isInfinite()) value.toLong() else value
                is Float -> value.toDouble()
                is Boolean -> value
                is String -> value
                else -> value.toString()
            }
        }
    }
}
