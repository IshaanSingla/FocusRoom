package io.github.ishaansingla.focusroom.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

enum class Outcome { DONE, PARTLY, NOT_YET }

@Entity(tableName = "sessions")
data class FocusSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val roomCode: String,
    val goal: String,
    val estimateMin: Int,
    val actualMin: Int,
    val outcome: Outcome,
    val startedAt: Long,
    val endedAt: Long,
)

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions ORDER BY endedAt DESC, id DESC")
    fun observeAll(): Flow<List<FocusSessionEntity>>

    @Insert
    suspend fun insert(session: FocusSessionEntity): Long

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(entities = [FocusSessionEntity::class], version = 1, exportSchema = true)
abstract class FocusDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao

    companion object {
        fun create(context: Context): FocusDatabase =
            Room.databaseBuilder(context, FocusDatabase::class.java, "focusroom.db").build()
    }
}
