package com.huddle.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [RoomEntity::class, MemberEntity::class, MessageEntity::class, DeliveryEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class HuddleDatabase : RoomDatabase() {
    abstract fun rooms(): RoomDao
    abstract fun members(): MemberDao
    abstract fun messages(): MessageDao

    companion object {
        fun open(context: Context): HuddleDatabase =
            Room.databaseBuilder(context, HuddleDatabase::class.java, "huddle.db").build()
    }
}
