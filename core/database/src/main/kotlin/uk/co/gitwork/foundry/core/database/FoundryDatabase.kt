package uk.co.gitwork.foundry.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [RecordingEntity::class, AudioSegmentEntity::class, BookmarkEntity::class, OutboxEntity::class, InboxEntity::class,
        TranscriptEntity::class, TranscriptLineEntity::class],
    version = 4,
    exportSchema = true,
)
abstract class FoundryDatabase : RoomDatabase() {
    abstract fun recordings(): RecordingDao
    abstract fun outbox(): OutboxDao
    abstract fun inbox(): InboxDao
    abstract fun transcripts(): TranscriptDao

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
            Room.databaseBuilder(context, FoundryDatabase::class.java, "foundry.db").addMigrations(*MIGRATIONS).build()

        val MIGRATIONS: Array<Migration> = arrayOf(Migration1To2, Migration2To3, Migration3To4)
    }
}

/** On-phone transcripts, and recordings that never leave the phone. Adds only; nothing is rewritten. */
internal object Migration1To2 : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `recordings` ADD COLUMN `localOnly` INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `transcripts` (`recordingId` TEXT NOT NULL, `state` TEXT NOT NULL, `progressMs` INTEGER NOT NULL, " +
                "`workMs` INTEGER NOT NULL, `attempts` INTEGER NOT NULL, `error` TEXT, `sent` INTEGER NOT NULL, `updatedAtEpochMs` INTEGER NOT NULL, " +
                "PRIMARY KEY(`recordingId`), FOREIGN KEY(`recordingId`) REFERENCES `recordings`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transcripts_state` ON `transcripts` (`state`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `transcript_lines` (`recordingId` TEXT NOT NULL, `lineIndex` INTEGER NOT NULL, `startMs` INTEGER NOT NULL, " +
                "`endMs` INTEGER NOT NULL, `speaker` INTEGER, `text` TEXT NOT NULL, PRIMARY KEY(`recordingId`, `lineIndex`), " +
                "FOREIGN KEY(`recordingId`) REFERENCES `recordings`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
    }
}

/** Which client a recording is filed under, and the notes Foundry made of it. Adds only. */
internal object Migration2To3 : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `recordings` ADD COLUMN `clientId` TEXT")
        db.execSQL("ALTER TABLE `recordings` ADD COLUMN `clientName` TEXT")
        db.execSQL("ALTER TABLE `recordings` ADD COLUMN `clientSent` INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE `recordings` ADD COLUMN `clientError` TEXT")
        db.execSQL("ALTER TABLE `recordings` ADD COLUMN `meetingId` TEXT")
    }
}

/** Names for speakers. */
internal object Migration3To4 : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `transcripts` ADD COLUMN `speakerNames` TEXT")
        db.execSQL("ALTER TABLE `transcripts` ADD COLUMN `taken` INTEGER NOT NULL DEFAULT 0")
    }
}
