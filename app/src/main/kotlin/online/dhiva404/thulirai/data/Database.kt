package online.dhiva404.thulirai.data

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
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity data class ChatMessage(@PrimaryKey(autoGenerate = true) val id: Long = 0, val fromUser: Boolean, val text: String, val time: Long = System.currentTimeMillis())
/** kind is "memory" or "note". */
@Entity data class MemoryItem(@PrimaryKey(autoGenerate = true) val id: Long = 0, val kind: String, val text: String, val time: Long = System.currentTimeMillis())
@Entity data class NotificationRecord(@PrimaryKey(autoGenerate = true) val id: Long = 0, val app: String, val sender: String, val text: String, val outgoing: Boolean = false, val time: Long = System.currentTimeMillis())
@Entity data class Reminder(@PrimaryKey(autoGenerate = true) val id: Long = 0, val text: String, val at: Long)
@Entity data class CallRecord(@PrimaryKey(autoGenerate = true) val id: Long = 0, val number: String, val name: String, val summary: String, val time: Long = System.currentTimeMillis())
/** Summary and transcript are encrypted with the Android Keystore before they are stored. */
@Entity data class AiCall(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val number: String,
    val name: String,
    val outgoing: Boolean,
    val startTime: Long,
    val durationSec: Long,
    val engine: String,
    val urgency: String,
    val summaryEnc: String,
    val transcriptEnc: String,
)
@Entity data class CommandStat(@PrimaryKey val command: String, val uses: Int)

@Dao
interface ThulirDao {
    @Insert suspend fun addMessage(m: ChatMessage)
    @Query("SELECT * FROM ChatMessage ORDER BY id DESC LIMIT 300") fun messages(): Flow<List<ChatMessage>>
    @Query("SELECT * FROM ChatMessage ORDER BY id DESC LIMIT :n") suspend fun recentMessages(n: Int): List<ChatMessage>
    @Query("DELETE FROM ChatMessage") suspend fun clearMessages()

    @Insert suspend fun addMemory(m: MemoryItem)
    @Update suspend fun updateMemory(m: MemoryItem)
    @Query("DELETE FROM MemoryItem WHERE id = :id") suspend fun deleteMemory(id: Long)
    @Query("SELECT * FROM MemoryItem ORDER BY id DESC") fun memories(): Flow<List<MemoryItem>>
    @Query("SELECT * FROM MemoryItem WHERE kind = 'memory' ORDER BY id DESC LIMIT 10") suspend fun memoriesForPrompt(): List<MemoryItem>

    @Insert suspend fun addNotification(n: NotificationRecord)
    @Query("SELECT * FROM NotificationRecord ORDER BY id DESC LIMIT 200") fun notifications(): Flow<List<NotificationRecord>>
    @Query("DELETE FROM NotificationRecord") suspend fun clearNotifications()

    @Insert suspend fun addReminder(r: Reminder): Long
    @Query("SELECT * FROM Reminder ORDER BY at") suspend fun reminders(): List<Reminder>
    @Query("DELETE FROM Reminder WHERE id = :id") suspend fun deleteReminder(id: Long)

    @Insert suspend fun addCall(c: CallRecord)
    @Query("SELECT * FROM CallRecord ORDER BY id DESC LIMIT 100") fun calls(): Flow<List<CallRecord>>
    @Query("DELETE FROM CallRecord") suspend fun clearCalls()

    @Insert suspend fun addAiCall(c: AiCall)
    @Query("SELECT * FROM AiCall ORDER BY id DESC LIMIT 100") fun aiCalls(): Flow<List<AiCall>>
    @Query("SELECT * FROM AiCall ORDER BY id DESC LIMIT 1") suspend fun lastAiCall(): AiCall?
    @Query("DELETE FROM AiCall") suspend fun clearAiCalls()

    @Query("SELECT uses FROM CommandStat WHERE command = :command") suspend fun uses(command: String): Int?
    @Upsert suspend fun putStat(s: CommandStat)
    @Query("SELECT * FROM CommandStat ORDER BY uses DESC LIMIT 5") fun topCommands(): Flow<List<CommandStat>>
}

@Database(
    entities = [ChatMessage::class, MemoryItem::class, NotificationRecord::class, Reminder::class, CallRecord::class, CommandStat::class, AiCall::class],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): ThulirDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "thulir.db")
                .addMigrations(MIGRATION_1_2)
                .build()

        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `AiCall` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `number` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, `outgoing` INTEGER NOT NULL, `startTime` INTEGER NOT NULL, `durationSec` INTEGER NOT NULL, " +
                        "`engine` TEXT NOT NULL, `urgency` TEXT NOT NULL, `summaryEnc` TEXT NOT NULL, `transcriptEnc` TEXT NOT NULL)",
                )
            }
        }
    }
}
