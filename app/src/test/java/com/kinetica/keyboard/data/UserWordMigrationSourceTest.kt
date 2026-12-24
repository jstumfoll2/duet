package com.kinetica.keyboard.data

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The v8 upgrade dates every learned word. Room needs a device to run a migration, so the
 * schema's four promises are read off the source: the version, the registered step, a column whose
 * default matches the entity's (Room's check fails the open otherwise), and the seeding.
 */
class UserWordMigrationSourceTest {

    private fun source(name: String): String {
        val rel = "src/main/java/com/kinetica/keyboard/data/$name"
        val direct = Paths.get(rel)
        val p: Path = if (Files.exists(direct)) direct else Paths.get("app/$rel")
        if (!Files.exists(p)) throw AssertionError("$name not found")
        return Files.newBufferedReader(p).use { it.readText() }
    }

    private val db = source("KineticaDb.kt")

    @Test
    fun theSchemaIsVersionNineWithTheStepsRegistered() {
        assertTrue(db.contains("const val VERSION = 9"))
        assertTrue(db.contains("Migration(7, 8)"))
        assertTrue(db.contains("Migration(8, 9)"))
        val registered = db.substringAfter(".addMigrations(").substringBefore(")")
        assertTrue(registered, registered.contains("MIGRATION_7_8"))
        assertTrue(registered, registered.contains("MIGRATION_8_9"))
    }

    @Test
    fun theNextPassTableMatchesTheEntity() {
        assertTrue(db.contains("CREATE TABLE IF NOT EXISTS next_passes"))
        assertTrue(db.contains("PRIMARY KEY(prev, next, lang)"))
        val entity = source("NextPass.kt")
        assertTrue(entity.contains("tableName = \"next_passes\", primaryKeys = [\"prev\", \"next\", \"lang\"]"))
    }

    @Test
    fun theColumnMatchesTheEntity() {
        assertTrue(db.contains("ALTER TABLE user_words ADD COLUMN addedAt INTEGER NOT NULL DEFAULT 0"))
        assertTrue(source("UserWord.kt").contains("@ColumnInfo(defaultValue = \"0\") val addedAt: Long = 0"))
    }

    @Test
    fun anExistingRowIsDatedByItsLastLearn() {
        val step = db.substringAfter("Migration(7, 8)").substringBefore("fun get(")
        assertTrue(step.indexOf("ADD COLUMN addedAt") < step.indexOf("UPDATE user_words SET addedAt = updatedAt"))
    }

    @Test
    fun aNewRowIsDatedWhenFirstWrittenAndNeverAgain() {
        val dao = source("UserWordDao.kt")
        assertTrue(dao.contains("(word, lang, frequency, updatedAt, addedAt) VALUES (:word, :lang, 0, :now, :now)"))
        // A learn moves the last use only.
        val add = dao.substringBefore("fun addWeight").substringAfterLast("@Query")
        assertTrue(add, !add.contains("addedAt"))
    }
}
