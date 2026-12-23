package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class OfflineDataStudioTest{
    @Test fun schemaComparisonsAndGeneratedCrudRejectUnsafeIdentifiers(){
        val items=OfflineDbTable("items",listOf(OfflineDbColumn("id","INTEGER",true),OfflineDbColumn("name","TEXT")))
        val updated=items.copy(columns=items.columns+OfflineDbColumn("archived","INTEGER"))
        val diff=offlineCompareSchema(OfflineDbSchema(1,listOf(items)),OfflineDbSchema(2,listOf(updated)))
        assertTrue(diff.complete)
        assertEquals("ALTER TABLE items ADD COLUMN archived INTEGER;",diff.migration)
        val incompatible=offlineCompareSchema(OfflineDbSchema(2,listOf(updated)),OfflineDbSchema(1,listOf(items)))
        assertFalse(incompatible.complete)
        val code=offlineCrudPython(items)
        assertTrue(code.contains("WHERE id=?"))
        assertTrue(code.contains("VALUES (?,?)"))
        assertTrue(runCatching{offlineTableDdl(items.copy(name="x;DROP TABLE y"))}.isFailure)
        assertTrue(runCatching{offlineTableDdl(items.copy(name="select"))}.isFailure)
        assertTrue(runCatching{offlineTableDdl(items.copy(columns=listOf(OfflineDbColumn("rowid","INTEGER"))))}.isFailure)
        assertTrue(runCatching{offlineCrudPython(items.copy(name="none"))}.isFailure)
        val indexed=OfflineDbSchema(2,listOf(items),indexes=listOf(OfflineDbIndex("idx_items_name","items",listOf("name"))))
        val indexDiff=offlineCompareSchema(OfflineDbSchema(1,listOf(items)),indexed)
        assertTrue(indexDiff.complete);assertEquals("CREATE INDEX idx_items_name ON items (name);",indexDiff.migration)
        assertFalse(offlineCompareSchema(OfflineDbSchema(1,listOf(items),listOf("custom index")),OfflineDbSchema(2,listOf(updated))).complete)
    }
    @Test fun selectGrammarCannotAttachWriteOrRunArbitraryExpressions(){
        assertEquals("SELECT id,name FROM items WHERE id = ? ORDER BY id DESC LIMIT 25",offlineSelectQuery("select id,name from items where id=? order by id desc limit 25").sql)
        listOf("DELETE FROM items","SELECT * FROM sqlite_master","SELECT load_extension(x) FROM items","SELECT * FROM items; DROP TABLE items","SELECT * FROM items LIMIT 101","SELECT * FROM items WHERE x = 5","SELECT * FROM items UNION SELECT * FROM other").forEach{
            assertTrue(it,runCatching{offlineSelectQuery(it)}.isFailure)
        }
    }
    @Test fun csvRoundTripsQuotedCommasLineBreaksAndSyntheticRows(){
        val grid=offlineCsv("id,name\r\n1,\"a,b\"\r\n2,\"line\nbreak \"\"quote\"\"\"")
        assertEquals("line\nbreak \"quote\"",grid.rows[1][1])
        assertEquals(grid,offlineCsv(offlineCsvText(grid)))
        assertEquals(syntheticOfflineRows(42,15),syntheticOfflineRows(42,15))
        assertTrue(syntheticOfflineRows(42,15).rows.all{it[2].endsWith("@example.invalid")})
        assertTrue(runCatching{offlineCsv("a,b\n1")}.isFailure)
        assertTrue(runCatching{offlineCsv("a\n\"unclosed")}.isFailure)
    }
    @Test fun realGeneratedPythonCrudUsesParameterizedValues(){
        val available=runCatching{ProcessBuilder("python3","--version").redirectErrorStream(true).start().let{it.waitFor(5,java.util.concurrent.TimeUnit.SECONDS)&&it.exitValue()==0}}.getOrDefault(false)
        assertTrue("Host Python required for generated CRUD fixture.",available)
        val table=OfflineDbTable("items",listOf(OfflineDbColumn("id","INTEGER",true),OfflineDbColumn("label","TEXT")))
        val script=offlineCrudPython(table)+"""
            conn = sqlite3.connect(':memory:')
            conn.execute('CREATE TABLE items (id INTEGER PRIMARY KEY, label TEXT)')
            payload = "x'); DROP TABLE items; --"
            create(conn, {'id':1,'label':payload})
            assert read(conn, 1) == (1,payload)
            assert update(conn,1,{'label':'updated'}) == 1
            assert read(conn,1) == (1,'updated')
            assert delete(conn,1) == 1
            assert read(conn,1) is None
            assert conn.execute("SELECT COUNT(*) FROM items").fetchone() == (0,)
            print("CRUD OK")
        """.trimIndent()+"\n"
        val process=ProcessBuilder("python3","-c",script).redirectErrorStream(true).start()
        try{
            assertTrue("Generated script timed out",process.waitFor(10,java.util.concurrent.TimeUnit.SECONDS))
            val output=process.inputStream.bufferedReader().readText()
            assertEquals(output,0,process.exitValue())
            assertTrue(output.contains("CRUD OK"))
        }finally{process.destroyForcibly()}
    }
    @Test fun scalarJsonRoundTripKeepsTypes(){
        val grid=offlineJsonGrid("[{\"id\":1,\"enabled\":true,\"text\":\"1\",\"optional\":null}]")
        assertEquals(grid,offlineJsonGrid(offlineJsonText(grid)))
        assertTrue(offlineJsonText(grid).contains("\"id\": 1"))
        assertTrue(offlineJsonText(grid).contains("\"enabled\": true"))
        assertTrue(offlineJsonText(grid).contains("\"text\": \"1\""))
        assertTrue(offlineJsonText(grid).contains("\"optional\": null"))
        assertTrue(runCatching{offlineJsonGrid("[{\"nested\":{\"unsupported\":1}}]")}.isFailure)
    }
}
