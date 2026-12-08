package org.michimusic.data.cache

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Migration14To15Test {
    private val name = "ui9-history-14-15-test"
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(),
        MichiDatabase::class.java.canonicalName, FrameworkSQLiteOpenHelperFactory())

    @Test fun preservesUnattributedHistoryAndSeparatesOwnerCounts() {
        helper.createDatabase(name, 14).use { db ->
            db.execSQL("INSERT INTO play_history(id,trackId,playedAt) VALUES(7,'same',100)")
            db.execSQL("INSERT INTO play_counts(trackId,playCount,lastPlayed) VALUES('same',3,100)")
        }
        helper.runMigrationsAndValidate(name, 15, true, MichiDatabase.MIGRATION_14_15).use { db ->
            db.query("SELECT id,playedAt,ownerKey FROM play_history WHERE trackId='same'").use { c ->
                assertTrue(c.moveToFirst()); assertEquals(7L, c.getLong(0)); assertEquals(100L, c.getLong(1)); assertEquals("", c.getString(2))
            }
            db.execSQL("INSERT INTO play_counts(trackId,playCount,lastPlayed,ownerKey) VALUES('same',1,200,'a'),('same',2,300,'b')")
            db.query("SELECT SUM(playCount),COUNT(*) FROM play_counts WHERE trackId='same'").use { c ->
                assertTrue(c.moveToFirst()); assertEquals(6, c.getInt(0)); assertEquals(3, c.getInt(1))
            }
        }
    }
}
