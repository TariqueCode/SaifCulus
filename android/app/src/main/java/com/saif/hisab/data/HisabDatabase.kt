package com.saif.hisab.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [TransactionEntity::class, CategoryEntity::class, RecurringEntity::class],
    version = 3,
    exportSchema = false
)
abstract class HisabDatabase : RoomDatabase() {

    abstract fun transactionDao(): TransactionDao

    abstract fun categoryDao(): CategoryDao

    abstract fun recurringDao(): RecurringDao

    companion object {
        @Volatile
        private var instance: HisabDatabase? = null

        /**
         * v1 -> v2: adds the user-categories table. The transactions table is
         * untouched, so every existing record is preserved.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `categories` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, " +
                        "`type` TEXT NOT NULL)"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_categories_type_name` " +
                        "ON `categories` (`type`, `name`)"
                )
            }
        }

        /**
         * v2 -> v3: adds the recurring-rules table (monthly auto-entries).
         * Existing data is untouched.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `recurring` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`type` TEXT NOT NULL, " +
                        "`amount` REAL NOT NULL, " +
                        "`category` TEXT NOT NULL, " +
                        "`note` TEXT, " +
                        "`dayOfMonth` INTEGER NOT NULL, " +
                        "`active` INTEGER NOT NULL, " +
                        "`lastRunMonth` TEXT)"
                )
            }
        }

        fun getInstance(context: Context): HisabDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    HisabDatabase::class.java,
                    "saifculus.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build().also { instance = it }
            }
        }
    }
}
