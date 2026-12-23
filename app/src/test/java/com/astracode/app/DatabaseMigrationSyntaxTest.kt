package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class DatabaseMigrationSyntaxTest {
    @Test fun boundedSqlGrammarAllowsLiteralSemicolonsAndRejectsUnscopedOperations() {
        val sql="ALTER TABLE items ADD COLUMN archived INTEGER DEFAULT 0; UPDATE items SET label='a; b''c' WHERE id=1;"
        assertEquals(2,checkedMigrationStatements(sql).size)
        assertEquals(1,checkedMigrationStatements("CREATE TABLE notes (id INTEGER PRIMARY KEY, label TEXT NOT NULL)").size)
        listOf("ATTACH DATABASE '/tmp/other' AS other","PRAGMA user_version=4","SELECT * FROM notes",
            "UPDATE notes SET label=printf('%999999999s','x')","INSERT INTO notes (id) SELECT id FROM notes",
            "CREATE TRIGGER t AFTER INSERT ON notes BEGIN DELETE FROM notes; END","DROP TABLE sqlite_master",
            "UPDATE notes SET label='unclosed","DELETE FROM notes; -- hidden").forEach {
            assertTrue(it,runCatching{checkedMigrationStatements(it)}.isFailure)
        }
    }
}
