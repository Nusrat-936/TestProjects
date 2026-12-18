package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [TaskEntity::class, ToolAuditEntity::class],
    version = 1,
    exportSchema = false
)
abstract class DayPilotDatabase : RoomDatabase() {
    abstract fun dayPilotDao(): DayPilotDao

    companion object {
        @Volatile
        private var INSTANCE: DayPilotDatabase? = null

        fun getInstance(context: Context): DayPilotDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DayPilotDatabase::class.java,
                    "daypilot.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
