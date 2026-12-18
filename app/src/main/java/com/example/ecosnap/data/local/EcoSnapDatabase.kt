package com.example.ecosnap.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        CollectionTicketEntity::class,
        TruckEntity::class,
        AdminConfigEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class EcoSnapDatabase : RoomDatabase() {
    abstract fun chatSessionDao(): ChatSessionDao
    abstract fun chatMessageDao(): ChatMessageDao
    abstract fun collectionTicketDao(): CollectionTicketDao
    abstract fun truckDao(): TruckDao
    abstract fun adminConfigDao(): AdminConfigDao

    companion object {
        @Volatile
        private var INSTANCE: EcoSnapDatabase? = null

        fun getInstance(context: Context): EcoSnapDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    EcoSnapDatabase::class.java,
                    "ecosnap_database"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
