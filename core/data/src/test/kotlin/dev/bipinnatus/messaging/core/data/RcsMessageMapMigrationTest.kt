package dev.bipinnatus.messaging.core.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * u12/03 migration lock: builds a genuine v7 database from the exported `7.json` schema
 * (including `room_master_table`'s identity hash) and opens it through
 * [BugleDatabase] with [BugleDatabase.MIGRATION_7_8]. Room's own post-migration schema
 * validation is the second half of the lock: if the migration DDL deviated from the
 * generated v8 schema, opening the database would throw.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsMessageMapMigrationTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun v7Database_migratesToV8_andCreatesRcsMessageMap() {
        val name = "u12-mig-${System.nanoTime()}"
        seedVersion7Database(name)

        val database = BugleDatabase.create(
            context,
            name,
            listOf(BugleDatabase.MIGRATION_7_8),
        )
        val sqlite = database.openHelper.writableDatabase
        try {
            assertEquals(8, sqlite.version)
            assertEquals(
                listOf("_id", "rcs_message_id", "message_id", "direction", "sub_id", "group_id"),
                tableColumns(sqlite, "rcs_message_map"),
            )

            val indices = sqlite.query("PRAGMA index_list(`rcs_message_map`)").use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(cursor.getString(1) to (cursor.getInt(2) == 1))
                    }
                }
            }
            assertTrue(
                "rcs_message_id must be uniquely indexed (redelivery idempotency)",
                indices.contains("index_rcs_message_map_rcs_message_id" to true),
            )
            assertTrue(indices.contains("index_rcs_message_map_message_id" to false))
        } finally {
            sqlite.close()
            database.close()
            context.deleteDatabase(name)
        }
    }

    private fun tableColumns(sqlite: androidx.sqlite.db.SupportSQLiteDatabase, table: String): List<String> =
        sqlite.query("PRAGMA table_info(`$table`)").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(1))
            }
        }

    /** Creates a DB whose schema is exactly the exported v7 Room schema. */
    private fun seedVersion7Database(name: String) {
        val schema = JSONObject(
            File(SCHEMA_DIR, "7.json").readText(),
        ).getJSONObject("database")
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        val raw = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            val entities = schema.getJSONArray("entities")
            for (index in 0 until entities.length()) {
                val entity = entities.getJSONObject(index)
                val table = entity.getString("tableName")
                raw.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (i in 0 until indices.length()) {
                    raw.execSQL(
                        indices.getJSONObject(i)
                            .getString("createSql")
                            .replace("\${TABLE_NAME}", table),
                    )
                }
            }
            val views = schema.getJSONArray("views")
            for (index in 0 until views.length()) {
                val view = views.getJSONObject(index)
                raw.execSQL(
                    view.getString("createSql").replace("\${VIEW_NAME}", view.getString("viewName")),
                )
            }
            val setup = schema.getJSONArray("setupQueries")
            for (index in 0 until setup.length()) {
                raw.execSQL(setup.getString(index))
            }
            raw.version = 7
        } finally {
            raw.close()
        }
    }

    private companion object {
        const val SCHEMA_DIR = "schemas/dev.bipinnatus.messaging.core.data.BugleDatabase"
    }
}
