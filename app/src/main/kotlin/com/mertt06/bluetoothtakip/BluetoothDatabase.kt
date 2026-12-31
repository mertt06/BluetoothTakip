package com.mertt06.bluetoothtakip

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

@Entity(tableName = "bluetooth_events")
data class BluetoothEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceName: String,
    val deviceMac: String,
    val eventType: String, // "CONNECTED" veya "DISCONNECTED"
    val timestamp: Long,
    val latitude: Double?,
    val longitude: Double?,
    val accuracy: Float?
)

@Dao
interface BluetoothEventDao {
    @Insert
    suspend fun insert(event: BluetoothEvent)

    @Query("SELECT * FROM bluetooth_events ORDER BY timestamp DESC")
    fun getAllEvents(): Flow<List<BluetoothEvent>>

    @Query("DELETE FROM bluetooth_events")
    suspend fun clearAll()
}

@Database(entities = [BluetoothEvent::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun eventDao(): BluetoothEventDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            INSTANCE ?: synchronized(this) {
                Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "bt_tracker.db"
                ).build().also { INSTANCE = it }
            }
    }
}
