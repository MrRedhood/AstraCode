package com.astracode.app

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.nio.ByteBuffer

internal const val DB_MIGRATION_LIMIT=16*1024*1024
private val dbIdent="[A-Za-z_][A-Za-z0-9_]{0,63}"
private val dbLiteral="(?:'(?:[^']|'')*'|[-+]?[0-9]+(?:\\.[0-9]+)?|NULL|TRUE|FALSE)"
private val dbColumn="$dbIdent\\s+(?:INTEGER|TEXT|REAL|BLOB|NUMERIC)(?:\\s+(?:PRIMARY\\s+KEY|NOT\\s+NULL|UNIQUE|DEFAULT\\s+$dbLiteral|REFERENCES\\s+$dbIdent\\s*\\(\\s*$dbIdent\\s*\\)))*"
private val dbAssign="$dbIdent\\s*=\\s*$dbLiteral"
private val dbWhere="(?:\\s+WHERE\\s+$dbIdent\\s*(?:=|!=|<>|<=|>=|<|>)\\s*$dbLiteral)?"
private fun dbPattern(pattern:String)=Regex(pattern,RegexOption.IGNORE_CASE)
private val dbSupported=listOf(
    dbPattern("CREATE\\s+TABLE\\s+$dbIdent\\s*\\(\\s*$dbColumn(?:\\s*,\\s*$dbColumn)*\\s*\\)"),
    dbPattern("CREATE\\s+(?:UNIQUE\\s+)?INDEX\\s+$dbIdent\\s+ON\\s+$dbIdent\\s*\\(\\s*$dbIdent(?:\\s*,\\s*$dbIdent)*\\s*\\)"),
    dbPattern("ALTER\\s+TABLE\\s+$dbIdent\\s+ADD\\s+(?:COLUMN\\s+)?$dbColumn"),
    dbPattern("ALTER\\s+TABLE\\s+$dbIdent\\s+RENAME\\s+(?:TO\\s+$dbIdent|COLUMN\\s+$dbIdent\\s+TO\\s+$dbIdent)"),
    dbPattern("DROP\\s+(?:TABLE|INDEX)\\s+$dbIdent"),
    dbPattern("INSERT\\s+INTO\\s+$dbIdent\\s*\\(\\s*$dbIdent(?:\\s*,\\s*$dbIdent)*\\s*\\)\\s+VALUES\\s*\\(\\s*$dbLiteral(?:\\s*,\\s*$dbLiteral)*\\s*\\)"),
    dbPattern("UPDATE\\s+$dbIdent\\s+SET\\s+$dbAssign(?:\\s*,\\s*$dbAssign)*$dbWhere"),
    dbPattern("DELETE\\s+FROM\\s+$dbIdent$dbWhere")
)
internal fun checkedMigrationStatements(raw:String):List<String> {
    require(raw.length in 1..16000 && raw.none{it.isISOControl() && it !in "\n\r\t"}) { "Migration SQL exceeds local limit or contains unsafe characters." }
    val result=mutableListOf<String>();val statement=StringBuilder();var inside=false;var i=0
    fun commit() {
        val value=statement.toString().trim();statement.clear()
        if(value.isBlank())return
        require(value.length<=2000 && result.size<32) { "At most 32 statements of 2,000 characters each." }
        val outside=Regex("'(?:[^']|'')*'").replace(value,"''")
        require(!Regex("\\b(?:sqlite_[A-Za-z0-9_]*|android_metadata)\\b",RegexOption.IGNORE_CASE).containsMatchIn(outside))
        require(dbSupported.any{it.matches(value)}) { "Unsupported SQLite migration statement. Use simple table/index create/alter/drop, literal insert/update/delete." }
        result+=value
    }
    while(i<raw.length) {
        val ch=raw[i++]
        if(ch=='\'') {
            statement.append(ch)
            if(inside && raw.getOrNull(i)=='\''){statement.append(raw[i++])}
            else inside=!inside
        } else if(ch==';' && !inside)commit()
        else statement.append(ch)
    }
    require(!inside) { "Unclosed SQL string literal." }
    commit()
    require(result.isNotEmpty())
    return result
}
internal fun requireStandaloneSqlite(bytes:ByteArray) {
    require(bytes.size in 100..DB_MIGRATION_LIMIT)
    require(bytes.copyOfRange(0,16).contentEquals("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)))
    require(bytes[18].toInt()==1 && bytes[19].toInt()==1) { "Use a closed, checkpointed rollback-journal SQLite export, not a WAL database." }
    val pageSize=ByteBuffer.wrap(bytes).getShort(16).toInt() and 0xffff
    val page=if(pageSize==1)65536 else pageSize
    require(page in 512..65536 && (page and (page-1))==0 && bytes.size%page==0)
}
internal data class DatabaseMigrationResult(
    val originalSha:String,val migrationSha:String,val outputSha:String,val fromVersion:Int,val toVersion:Int,
    val tablesBefore:Int,val tablesAfter:Int,val output:ByteArray
)
internal fun migrateSqliteCopy(cache:File,original:ByteArray,raw:String,targetVersion:Int):DatabaseMigrationResult {
    requireStandaloneSqlite(original)
    val statements=checkedMigrationStatements(raw)
    require(targetVersion>0)
    val originalSha=contentId(original)
    val temp=File.createTempFile("astra-migration-",".db",cache)
    try {
        temp.writeBytes(original)
        val (from,before,after)=SQLiteDatabase.openDatabase(temp.path,null,SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
            db.disableWriteAheadLogging()
            db.setForeignKeyConstraintsEnabled(true)
            db.setMaximumSize(DB_MIGRATION_LIMIT.toLong())
            fun countTables()=db.rawQuery("SELECT count(*) FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name!='android_metadata'",null).use{c -> check(c.moveToFirst());c.getInt(0)}
            fun checkIntegrity() {
                db.rawQuery("PRAGMA integrity_check(1)",null).use { c -> check(c.moveToFirst() && c.getString(0)=="ok") {"SQLite integrity check failed."} }
                db.rawQuery("PRAGMA foreign_key_check",null).use { c -> check(!c.moveToFirst()) {"Foreign-key check failed."} }
            }
            val from=db.version;require(targetVersion>from) { "Target version must be greater than current user_version." }
            db.rawQuery("SELECT type, sql FROM sqlite_master WHERE type IN (\'trigger\',\'view\') OR upper(sql) LIKE \'CREATE VIRTUAL TABLE%\' LIMIT 1",null).use { c ->
                check(!c.moveToFirst()) { "Existing triggers, views or virtual tables are not supported for this bounded migration." }
            }
            checkIntegrity();val before=countTables()
            db.beginTransaction()
            try {
                statements.forEach { sql -> db.execSQL(sql);check(temp.length()<=DB_MIGRATION_LIMIT) }
                db.version=targetVersion
                checkIntegrity()
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            check(db.version==targetVersion);checkIntegrity();val after=countTables()
            Triple(from,before,after)
        }
        require(temp.length() in 100L..DB_MIGRATION_LIMIT.toLong())
        val output=temp.readBytes();requireStandaloneSqlite(output)
        check(contentId(original)==originalSha)
        return DatabaseMigrationResult(originalSha,contentId(raw.toByteArray()),contentId(output),from,targetVersion,before,after,output)
    } finally {
        listOf(temp,File(temp.path+"-journal"),File(temp.path+"-wal"),File(temp.path+"-shm")).forEach{it.delete()}
    }
}
