package dev.bipinnatus.messaging.arch.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ConversationEntity::class,
        MessageEntity::class,
        PartEntity::class,
        MessageBigramEntity::class,
        SendReceiptExpectationEntity::class,
        SendReceiptEntity::class,
        NotificationLedgerEntity::class,
        SyncStateEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class ValidationDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
    abstract fun messageDao(): MessageDao
    abstract fun searchDao(): SearchDao
    abstract fun outboxDao(): OutboxDao
    abstract fun notificationDao(): NotificationDao
    abstract fun syncDao(): SyncDao
    abstract fun datasetDao(): DatasetDao

    companion object {
        fun build(context: Context, name: String = "validation.db"): ValidationDatabase =
            Room.databaseBuilder(context.applicationContext, ValidationDatabase::class.java, name)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()

        fun inMemory(context: Context): ValidationDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, ValidationDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}
