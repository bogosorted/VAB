package com.aragao.vab.data.queue

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

object QueueStatus {
    const val PENDING = "PENDING"
    const val TRANSCRIBING = "TRANSCRIBING"
    const val DECIDING = "DECIDING"
    const val WAITING_EDITOR = "WAITING_EDITOR"
    const val WAITING_TASK_CHOICE = "WAITING_TASK_CHOICE"
    const val APPLIED = "APPLIED"
    const val INVALID = "INVALID"
    const val UNDONE = "UNDONE"
    const val FAILED = "FAILED"
    const val CANCELLED = "CANCELLED"
}

object QueueInputType {
    const val AUDIO = "AUDIO"
    const val TEXT = "TEXT"
    const val MANUAL = "MANUAL"
}

@Entity(tableName = "queue_items")
data class QueueItemEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val inputType: String,
    val audioFilePath: String? = null,
    val contentText: String = "",
    val status: String = QueueStatus.PENDING,
    val appliedSummary: String = "",
    val rawDecisionJson: String = "",
    val previousMarkdownSnapshot: String? = null,
    val errorMessage: String? = null,
    val validationStatus: String = "",
    val reasoningText: String = "",
    val invalidReason: String = "",
    val manualOperationJson: String? = null,
    val draftTicketId: String? = null
)

@Dao
interface QueueDao {
    @Query("SELECT * FROM queue_items ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<QueueItemEntity>>

    @Query(
        "SELECT COUNT(*) FROM queue_items WHERE status IN ('PENDING', 'TRANSCRIBING', 'DECIDING', 'WAITING_EDITOR')"
    )
    fun observeActiveCount(): Flow<Int>

    @Query(
        "SELECT * FROM queue_items WHERE status IN ('PENDING', 'WAITING_EDITOR') ORDER BY createdAtEpochMs ASC"
    )
    suspend fun getProcessableItems(): List<QueueItemEntity>

    @Query(
        "SELECT substr(appliedSummary, 1, 600) || char(10) || substr(contentText, 1, 6000) FROM queue_items " +
            "WHERE status = 'APPLIED' AND appliedSummary != '' ORDER BY id DESC LIMIT :limit"
    )
    suspend fun recentTaskMemory(limit: Int): List<String>

    @Query("SELECT * FROM queue_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): QueueItemEntity?

    @Insert
    suspend fun insert(item: QueueItemEntity): Long

    @Update
    suspend fun update(item: QueueItemEntity)

    @Query("DELETE FROM queue_items WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM queue_items WHERE status IN ('APPLIED', 'INVALID', 'UNDONE', 'FAILED', 'CANCELLED')")
    suspend fun clearFinishedHistory()

    @Query("UPDATE queue_items SET status = 'PENDING', errorMessage = NULL WHERE status IN ('DECIDING', 'TRANSCRIBING')")
    suspend fun recoverInterruptedItems()

    @Query(
        "UPDATE queue_items SET status = 'PENDING', errorMessage = NULL " +
            "WHERE status = 'FAILED' AND (errorMessage LIKE '%ainda não baixado%' OR errorMessage LIKE '%não encontrado%')"
    )
    suspend fun requeueMissingModelItems(): Int
}

@Database(entities = [QueueItemEntity::class], version = 4, exportSchema = false)
abstract class QueueDatabase : RoomDatabase() {
    abstract fun queueDao(): QueueDao

    companion object {
        @Volatile
        private var INSTANCE: QueueDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE queue_items ADD COLUMN validationStatus TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE queue_items ADD COLUMN reasoningText TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE queue_items ADD COLUMN invalidReason TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE queue_items ADD COLUMN manualOperationJson TEXT")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE queue_items ADD COLUMN draftTicketId TEXT")
            }
        }

        fun getInstance(context: Context): QueueDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    QueueDatabase::class.java,
                    "vab_queue.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
