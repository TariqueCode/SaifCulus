package com.saif.hisab.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RecurringDao {

    @Query("SELECT * FROM recurring ORDER BY dayOfMonth ASC, id ASC")
    fun observeAll(): Flow<List<RecurringEntity>>

    @Query("SELECT * FROM recurring WHERE active = 1")
    suspend fun getActiveOnce(): List<RecurringEntity>

    @Insert
    suspend fun insert(entity: RecurringEntity): Long

    @Query("UPDATE recurring SET active = :active WHERE id = :id")
    suspend fun setActive(id: Long, active: Boolean)

    @Query("UPDATE recurring SET lastRunMonth = :month WHERE id = :id")
    suspend fun setLastRunMonth(id: Long, month: String)

    @Query("DELETE FROM recurring WHERE id = :id")
    suspend fun deleteById(id: Long)
}
