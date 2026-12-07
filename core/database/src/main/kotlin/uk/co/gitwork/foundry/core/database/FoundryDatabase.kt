package uk.co.gitwork.foundry.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [RecordingEntity::class, AudioSegmentEntity::class, BookmarkEntity::class, OutboxEntity::class, InboxEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class FoundryDatabase : RoomDatabase() {
    abstract fun recordings(): RecordingDao
    abstract fun outbox(): OutboxDao
    abstract fun inbox(): InboxDao

    companion object {
        /**
         * No destructive migration fallback: losing a user's recordings on upgrade is never
         * acceptable. Every schema change ships an explicit Migration and a migration test.
         *
         * Encryption at rest currently relies on Android file-based encryption (credential
         * encrypted storage). Per-database encryption (SQLCipher) is tracked in
         * docs/status/tech-debt.md TD-003.
         */
        fun create(context: Context): FoundryDatabase =
            Room.databaseBuilder(context, FoundryDatabase::class.java, "foundry.db").build()
    }
}
