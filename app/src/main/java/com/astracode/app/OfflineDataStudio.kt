package com.astracode.app

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.CancellationSignal
import java.io.File
import kotlin.random.Random

internal val offlineDbIdent = Regex("[A-Za-z_][A-Za-z0-9_]{0,63}")
internal enum class OfflineDbType { INTEGER, TEXT, REAL, BLOB, NUMERIC }
internal data class OfflineDbColumn(val name:String,val type:String,val primary:Boolean=false,val required:Boolean=false,val referenceTable:String?=null,val referenceColumn:String?=null)
internal data class OfflineDbTable(val name:String,val columns:List<OfflineDbColumn>)
internal data class OfflineDbIndex(val name:String,val table:String,val columns:List<String>,val unique:Boolean=false)
internal data class OfflineDbSchema(val version:Int,val tables:List<OfflineDbTable>,val unsupported:List<String> = emptyList(),val indexes:List<OfflineDbIndex> = emptyList())
internal data class OfflineDbComparison(val findings:List<String>,val migration:String,val complete:Boolean)
internal enum class OfflineCellKind { STRING, NUMBER, BOOLEAN, NULL }
internal data class OfflineDbGrid(val columns:List<String>,val rows:List<List<String>>,val truncated:Boolean=false,val jsonKinds:List<List<OfflineCellKind>>?=null)

private val offlineSqlKeywords=("ABORT ACTION ADD AFTER ALL ALTER ALWAYS ANALYZE AND AS ASC ATTACH AUTOINCREMENT BEFORE BEGIN BETWEEN BY CASCADE CASE CAST CHECK COLLATE COLUMN COMMIT CONFLICT CONSTRAINT CREATE CROSS CURRENT CURRENT_DATE CURRENT_TIME CURRENT_TIMESTAMP DATABASE DEFAULT DEFERRABLE DEFERRED DELETE DESC DETACH DISTINCT DO DROP EACH ELSE END ESCAPE EXCEPT EXCLUDE EXCLUSIVE EXISTS EXPLAIN FAIL FILTER FIRST FOLLOWING FOR FOREIGN FROM FULL GENERATED GLOB GROUP GROUPS HAVING IF IGNORE IMMEDIATE IN INDEX INDEXED INITIALLY INNER INSERT INSTEAD INTERSECT INTO IS ISNULL JOIN KEY LAST LEFT LIKE LIMIT MATCH MATERIALIZED NATURAL NO NOT NOTHING NOTNULL NULL NULLS OF OFFSET ON OR ORDER OTHERS OUTER OVER PARTITION PLAN PRAGMA PRECEDING PRIMARY QUERY RAISE RANGE RECURSIVE REFERENCES REGEXP REINDEX RELEASE RENAME REPLACE RESTRICT RETURNING RIGHT ROLLBACK ROW ROWS SAVEPOINT SELECT SET TABLE TEMP TEMPORARY THEN TIES TO TRANSACTION TRIGGER UNBOUNDED UNION UNIQUE UPDATE USING VACUUM VALUES VIEW VIRTUAL WHEN WHERE WINDOW WITH WITHOUT ROWID OID _ROWID_").split(' ').toSet()
private fun studioDbName(name:String):String {
    require(offlineDbIdent.matches(name)&& !name.startsWith("sqlite_",true)&& !name.equals("android_metadata",true)&&name.uppercase() !in offlineSqlKeywords){"Invalid or reserved identifier: "+name}
    return name
}
private fun validateDesignedTable(table:OfflineDbTable){
    studioDbName(table.name)
    require(table.columns.size in 1..32 && table.columns.map{it.name.lowercase()}.distinct().size==table.columns.size)
    require(table.columns.count{it.primary}<=1)
    table.columns.forEach{c->
        studioDbName(c.name);OfflineDbType.valueOf(c.type)
        require((c.referenceTable==null)==(c.referenceColumn==null))
        c.referenceTable?.let(::studioDbName);c.referenceColumn?.let(::studioDbName)
    }
}
private fun studioColumnDdl(c:OfflineDbColumn):String=buildString{
    append(studioDbName(c.name)).append(' ').append(OfflineDbType.valueOf(c.type).name)
    if(c.primary)append(" PRIMARY KEY")
    if(c.required)append(" NOT NULL")
    if(c.referenceTable!=null)append(" REFERENCES ").append(studioDbName(c.referenceTable)).append('(').append(studioDbName(requireNotNull(c.referenceColumn))).append(')')
}
internal fun offlineTableDdl(t:OfflineDbTable):String{
    validateDesignedTable(t)
    return "CREATE TABLE "+t.name+" ("+t.columns.joinToString(", "){studioColumnDdl(it)}+");"
}

/** Only additive, representable migrations. Changed/dropped columns/references are review-only. */
internal fun offlineCompareSchema(from:OfflineDbSchema,to:OfflineDbSchema):OfflineDbComparison{
    val old=from.tables.associateBy{it.name};val new=to.tables.associateBy{it.name}
    val findings=mutableListOf<String>();val additions=mutableListOf<String>();var complete=from.unsupported.isEmpty()&&to.unsupported.isEmpty()
    findings+=from.unsupported.map{"A: "+it};findings+=to.unsupported.map{"B: "+it}
    (old.keys-new.keys).sorted().forEach{findings+="Removed table: "+it;complete=false}
    new.toSortedMap().forEach{(name,t)->
        val previous=old[name]
        if(previous==null){
            findings+="Added table: "+name
            val ddl=runCatching{offlineTableDdl(t)}.getOrNull()
            if(ddl!=null)additions+=ddl else complete=false
        }else{
            val a=previous.columns.associateBy{it.name};val b=t.columns.associateBy{it.name}
            (a.keys-b.keys).sorted().forEach{findings+="Removed column: "+name+"."+it;complete=false}
            b.toSortedMap().forEach{(key,c)->
                val prior=a[key]
                if(prior==null){
                    findings+="Added column: "+name+"."+key
                    if(c.required || c.primary || c.referenceTable!=null)complete=false
                    else{
                        val declaration=runCatching{studioDbName(name);studioColumnDdl(c)}.getOrNull()
                        if(declaration!=null)additions+="ALTER TABLE "+name+" ADD COLUMN "+declaration+";" else complete=false
                    }
                }else if(prior!=c){findings+="Changed column: "+name+"."+key;complete=false}
            }
        }
    }
    val oldIndexes=from.indexes.associateBy{it.name};val newIndexes=to.indexes.associateBy{it.name}
    (oldIndexes.keys-newIndexes.keys).sorted().forEach{findings+="Removed index: "+it;complete=false}
    newIndexes.toSortedMap().forEach{(name,index)->
        val previous=oldIndexes[name]
        if(previous==null){
            findings+="Added index: "+name
            val ddl=runCatching{offlineIndexDdl(index)}.getOrNull()
            if(ddl!=null)additions+=ddl else complete=false
        }else if(previous!=index){findings+="Changed index: "+name;complete=false}
    }
    return OfflineDbComparison(findings,additions.joinToString("\n"),complete)
}

private fun offlineIndexDdl(index:OfflineDbIndex):String{
    studioDbName(index.name);studioDbName(index.table)
    require(index.columns.size in 1..16&&index.columns.distinct().size==index.columns.size)
    index.columns.forEach(::studioDbName)
    return "CREATE "+(if(index.unique) "UNIQUE " else "")+"INDEX "+index.name+" ON "+index.table+" ("+index.columns.joinToString(", ")+");"
}
private fun <T> withStudioDbCopy(cache:File,source:ByteArray,strictSchema:Boolean=true,block:(SQLiteDatabase)->T):T{
    requireStandaloneSqlite(source)
    val temp=File.createTempFile("astra-data-read-",".db",cache)
    try{
        temp.writeBytes(source)
        return SQLiteDatabase.openDatabase(temp.path,null,SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use{db->
            db.rawQuery("PRAGMA integrity_check(1)",null).use{c->check(c.moveToFirst()&&c.getString(0)=="ok"){"SQLite integrity check failed."}}
            if(strictSchema)db.rawQuery("SELECT 1 FROM sqlite_master WHERE type IN ('view','trigger') OR upper(sql) LIKE 'CREATE VIRTUAL TABLE%' LIMIT 1",null).use{c->require(!c.moveToFirst()){"Views, triggers and virtual tables are outside the supported offline subset."}}
            block(db)
        }
    }finally{listOf(temp,File(temp.path+"-journal"),File(temp.path+"-wal"),File(temp.path+"-shm")).forEach{it.delete()}}
}

private fun readStudioSchema(db:SQLiteDatabase):OfflineDbSchema{
    val names=mutableListOf<String>()
    db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name!='android_metadata' ORDER BY name LIMIT 65",null).use{c->while(c.moveToNext())names+=studioDbName(c.getString(0))}
    require(names.size<=64){"Schema exceeds 64 supported tables."}
    val tables=names.map{name->
        val refs=mutableMapOf<String,Pair<String,String>>()
        db.rawQuery("PRAGMA foreign_key_list("+name+")",null).use{c->
            while(c.moveToNext()){
                val from=studioDbName(c.getString(3));val parent=studioDbName(c.getString(2))
                val to=studioDbName(requireNotNull(c.getString(4)){"Implicit reference column unsupported."})
                check(c.getInt(1)==0 && refs.put(from,parent to to)==null){"Composite or repeated foreign key unsupported."}
            }
        }
        val cols=mutableListOf<OfflineDbColumn>()
        db.rawQuery("PRAGMA table_info("+name+")",null).use{c->
            while(c.moveToNext()){
                val column=studioDbName(c.getString(1));val type=c.getString(2).uppercase()
                require(c.isNull(4)){"Default expressions/literals unsupported in the bounded schema comparison."}
                require(c.getInt(5)<=1){"Composite primary key unsupported."}
                cols+=OfflineDbColumn(column,type,c.getInt(5)>0,c.getInt(3)>0,refs[column]?.first,refs[column]?.second)
            }
        }
        require(cols.size in 1..32)
        OfflineDbTable(name,cols)
    }
    val warnings=mutableListOf<String>()
    db.rawQuery("SELECT name,sql FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name!='android_metadata'",null).use{c->
        while(c.moveToNext()){
            val table=tables.single{it.name==c.getString(0)}
            val expected=runCatching{offlineTableDdl(table)}.getOrNull()
            fun normalize(s:String)=s.trim().removeSuffix(";").replace(Regex("\\s+"),"")
            if(expected==null || !normalize(expected).equals(normalize(c.getString(1)),true))warnings+="Additional or custom table constraints: "+table.name
        }
    }
    val indexes=mutableListOf<OfflineDbIndex>()
    db.rawQuery("SELECT name,tbl_name,sql FROM sqlite_master WHERE type='index' ORDER BY name",null).use{c->
        while(c.moveToNext()){
            val name=c.getString(0);val table=c.getString(1);val sql=c.getString(2)
            if(sql==null){warnings+="Implicit index constraint not represented: "+name;continue}
            if(indexes.size>=128){warnings+="Index scan limit reached.";break}
            val simple=runCatching{
                studioDbName(name);studioDbName(table)
                val columns=mutableListOf<String>()
                db.rawQuery("PRAGMA index_info("+name+")",null).use{row->while(row.moveToNext())columns+=studioDbName(requireNotNull(row.getString(2)))}
                val index=OfflineDbIndex(name,table,columns,sql.trimStart().startsWith("CREATE UNIQUE INDEX",true))
                fun normalized(value:String)=value.trim().removeSuffix(";").replace(Regex("\\s+"),"")
                require(normalized(offlineIndexDdl(index)).equals(normalized(sql),true))
                index
            }.getOrNull()
            if(simple==null)warnings+="Unsupported partial/expression/collation index: "+name.take(100) else indexes+=simple
        }
    }
    return OfflineDbSchema(db.version,tables,warnings,indexes)
}
internal fun inspectOfflineDatabase(cache:File,source:ByteArray):OfflineDbSchema=withStudioDbCopy(cache,source,block=::readStudioSchema)
internal fun verifyOfflineDatabaseBackup(cache:File,source:ByteArray)=withStudioDbCopy(cache,source,strictSchema=false){Unit}

internal fun createOfflineDatabase(cache:File,tables:List<OfflineDbTable>):ByteArray{
    require(tables.size in 1..12 && tables.map{it.name.lowercase()}.distinct().size==tables.size)
    tables.forEach(::validateDesignedTable)
    val tableMap=tables.associateBy{it.name}
    tables.flatMap{it.columns}.filter{it.referenceTable!=null}.forEach{c->
        val target=tableMap[c.referenceTable]?.columns?.singleOrNull{it.name==c.referenceColumn}
        require(target?.primary==true){"Reference must name a designed primary key."}
    }
    val temp=File.createTempFile("astra-data-new-",".db",cache)
    try{
        SQLiteDatabase.openOrCreateDatabase(temp,null).use{db->
            db.disableWriteAheadLogging();db.setForeignKeyConstraintsEnabled(true);db.setMaximumSize(DB_MIGRATION_LIMIT.toLong())
            db.beginTransaction()
            try{tables.forEach{db.execSQL(offlineTableDdl(it))};db.version=1;db.setTransactionSuccessful()}
            finally{db.endTransaction()}
            db.rawQuery("PRAGMA integrity_check(1)",null).use{c->check(c.moveToFirst()&&c.getString(0)=="ok")}
            db.rawQuery("PRAGMA foreign_key_check",null).use{c->check(!c.moveToFirst())}
        }
        require(temp.length() in 100L..DB_MIGRATION_LIMIT.toLong())
        return temp.readBytes().also(::requireStandaloneSqlite)
    }finally{listOf(temp,File(temp.path+"-journal"),File(temp.path+"-wal"),File(temp.path+"-shm")).forEach{it.delete()}}
}

/** Single-table read-only query grammar. Values are arguments, never interpolated. */
internal data class OfflineDbQuery(val sql:String,val hasArgument:Boolean)
internal fun offlineSelectQuery(raw:String):OfflineDbQuery{
    require(raw.length in 1..2000 && raw.none{it.isISOControl()})
    val ident=offlineDbIdent.pattern
    val grammar=Regex("""SELECT\s+(\*|$ident(?:\s*,\s*$ident){0,31})\s+FROM\s+($ident)(?:\s+WHERE\s+($ident)\s*(=|!=|<=|>=|<|>)\s*\?)?(?:\s+ORDER\s+BY\s+($ident)(?:\s+(ASC|DESC))?)?(?:\s+LIMIT\s+([0-9]{1,3}))?""",RegexOption.IGNORE_CASE)
    val match=requireNotNull(grammar.matchEntire(raw.trim())){"Supported: SELECT id,name FROM items WHERE id = ? ORDER BY id DESC LIMIT 50"}
    val (projection,table,where,operator,order,direction,limit)=match.destructured
    studioDbName(table);if(projection!="*")projection.split(',').forEach{studioDbName(it.trim())}
    if(where.isNotEmpty())studioDbName(where)
    if(order.isNotEmpty())studioDbName(order)
    val exactLimit=limit.toIntOrNull()?:100;require(exactLimit in 1..100)
    return OfflineDbQuery(buildString{
        append("SELECT ").append(projection).append(" FROM ").append(table)
        if(where.isNotEmpty())append(" WHERE ").append(where).append(' ').append(operator).append(" ?")
        if(order.isNotEmpty()){append(" ORDER BY ").append(order);if(direction.isNotEmpty())append(' ').append(direction.uppercase())}
        append(" LIMIT ").append(exactLimit)
    },where.isNotEmpty())
}
internal fun readOfflineQuery(cache:File,source:ByteArray,query:String,argument:String,plan:Boolean=false,signal:CancellationSignal=CancellationSignal()):OfflineDbGrid=withStudioDbCopy(cache,source){db->
    val checked=offlineSelectQuery(query);require(argument.length<=512&&(checked.hasArgument||argument.isEmpty()))
    db.rawQuery((if(plan)"EXPLAIN QUERY PLAN " else  "")+checked.sql,if(checked.hasArgument)arrayOf(argument)else null,signal).use{c->
        val rows=mutableListOf<List<String>>();var truncated=false
        while(c.moveToNext()){
            if(rows.size==100){truncated=true;break}
            rows+=List(c.columnCount){i->when(c.getType(i)){
                Cursor.FIELD_TYPE_NULL->"NULL"
                Cursor.FIELD_TYPE_BLOB->"[BLOB omitted]"
                else->c.getString(i).orEmpty().take(512)
            }}
        }
        OfflineDbGrid(c.columnNames.toList(),rows,truncated)
    }
}
internal fun offlineCrudPython(t:OfflineDbTable):String{
    validateDesignedTable(t)
    val key=t.columns.singleOrNull{it.primary} ?:error("One primary key required for CRUD generation.")
    val fields=t.columns.filterNot{it.primary};require(fields.isNotEmpty())
    val keywords=setOf("class","def","return","pass","if","else","for","while","import","from","as","and","or","not","None","True","False","lambda","with","try","except","finally","raise","break","continue","global","nonlocal","yield","async","await","in","is","del","assert")
    require(t.columns.none{it.name in keywords||it.name.startsWith("__")||it.name=="mro"}&&t.name !in keywords&&!t.name.startsWith("__"))
    val names=t.columns.joinToString(","){it.name};val placeholders=t.columns.joinToString(","){"?"}
    val params=t.columns.joinToString(", "){"row['"+it.name+"']"}
    val updates=fields.joinToString(","){it.name+"=?"}
    val updateParams=fields.joinToString(", "){"row['"+it.name+"']"}
    val model=t.name.replaceFirstChar{it.uppercaseChar()}
    require(model !in keywords && model !in setOf("Type","Object","Sqlite3","Dataclass","Mro")){"Choose a distinct Python model class name."}
    return buildString{
        appendLine("import sqlite3");appendLine("from dataclasses import dataclass");appendLine()
        appendLine("@dataclass");appendLine("class "+model+":")
        t.columns.forEach{appendLine("    "+it.name+": object")}
        appendLine()
        appendLine("# Supply your own local sqlite3.Connection; commit or rollback in your application.")
        appendLine("def create(conn: sqlite3.Connection, row: dict):")
        appendLine("    return conn.execute(\"INSERT INTO "+t.name+" ("+names+") VALUES ("+placeholders+")\", ("+params+",)).lastrowid")
        appendLine("def read(conn: sqlite3.Connection, pk):")
        appendLine("    return conn.execute(\"SELECT "+names+" FROM "+t.name+" WHERE "+key.name+"=?\", (pk,)).fetchone()")
        appendLine("def update(conn: sqlite3.Connection, pk, row: dict):")
        appendLine("    return conn.execute(\"UPDATE "+t.name+" SET "+updates+" WHERE "+key.name+"=?\", ("+updateParams+", pk)).rowcount")
        appendLine("def delete(conn: sqlite3.Connection, pk):")
        appendLine("    return conn.execute(\"DELETE FROM "+t.name+" WHERE "+key.name+"=?\", (pk,)).rowcount")
    }
}
internal fun offlineCsv(raw:String):OfflineDbGrid{
    require(raw.length<=64000)
    val records=mutableListOf<List<String>>();var row=mutableListOf<String>();val field=StringBuilder()
    var quoted=false;var afterQuote=false;var i=0
    fun endField(){require(field.length<=1000&&row.size<32);row.add(field.toString());field.clear();afterQuote=false}
    fun endRow(){endField();require(records.size<201);records.add(row);row=mutableListOf()}
    while(i<raw.length){
        val ch=raw[i++]
        when{
            quoted&&ch=='"'->if(raw.getOrNull(i)=='"'){field.append('"');i++}else{quoted=false;afterQuote=true}
            quoted->field.append(ch)
            ch==','->endField()
            ch=='\r'||ch=='\n'->{if(ch=='\r'&&raw.getOrNull(i)=='\n')i++;endRow()}
            ch=='"'&&field.isEmpty()&&!afterQuote->quoted=true
            afterQuote||ch=='"'->error("Malformed CSV quote.")
            else->field.append(ch)
        }
    }
    require(!quoted)
    if(row.isNotEmpty()||field.isNotEmpty()||afterQuote)endRow()
    require(records.isNotEmpty())
    val heads=records.first()
    require(heads.isNotEmpty()&&heads.none{it.isBlank()}&&heads.distinct().size==heads.size&&records.all{it.size==heads.size})
    return OfflineDbGrid(heads,records.drop(1))
}
internal fun offlineCsvText(grid:OfflineDbGrid):String=(listOf(grid.columns)+grid.rows).joinToString("\r\n"){row->row.joinToString(","){v->"\""+v.replace("\"","\"\"")+"\""}}
internal fun offlineJsonGrid(raw:String):OfflineDbGrid{
    require(raw.length<=64000)
    val data=ContractJson(raw).parse() as? List<*> ?:error("Expected JSON array.")
    require(data.size in 1..200)
    val first=data.first() as? Map<*,*> ?:error("Expected uniform objects.")
    val keys=first.keys.map{it as? String ?:error("Expected string key.")}.sorted()
    require(keys.size in 1..32 && keys.all{it.length in 1..100})
    val kinds=mutableListOf<List<OfflineCellKind>>()
    val rows=data.map{item->
        val entry=item as? Map<*,*> ?:error("Expected uniform objects.")
        require(entry.keys.toSet()==keys.toSet())
        val rowTypes=mutableListOf<OfflineCellKind>()
        val row=keys.map{key->
            val value=entry[key]
            when(value){
                null->{rowTypes+=OfflineCellKind.NULL;"null"}
                is String->{require(value.length<=1000);rowTypes+=OfflineCellKind.STRING;value}
                is Boolean->{rowTypes+=OfflineCellKind.BOOLEAN;value.toString()}
                is Number->{val text=value.toString();require(text.length<=100);rowTypes+=OfflineCellKind.NUMBER;text}
                else->error("Nested objects/arrays unsupported in visual table.")
            }
        }
        kinds+=rowTypes;row
    }
    return OfflineDbGrid(keys,rows,jsonKinds=kinds)
}
private fun studioJsonQuote(value:String):String=buildString{
    append('"')
    value.forEach{ch->when(ch){
        '"'->append("\\\"");'\\'->append("\\\\");'\n'->append("\\n");'\r'->append("\\r");'\t'->append("\\t")
        else->if(ch.code<32)append("\\u").append(ch.code.toString(16).padStart(4,'0')) else append(ch)
    }}
    append('"')
}
internal fun offlineJsonText(grid:OfflineDbGrid):String{
    val number=Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")
    val kinds=grid.jsonKinds
    require(kinds==null || kinds.size==grid.rows.size && kinds.indices.all{kinds[it].size==grid.columns.size})
    val output=grid.rows.mapIndexed{i,row->
        require(row.size==grid.columns.size)
        grid.columns.mapIndexed{j,key->
            val value=row[j];val kind=kinds?.get(i)?.get(j)?:OfflineCellKind.STRING
            val encoded=when(kind){
                OfflineCellKind.STRING->studioJsonQuote(value)
                OfflineCellKind.NUMBER->{require(value.length<=100&&number.matches(value));value}
                OfflineCellKind.BOOLEAN->{require(value=="true"||value=="false");value}
                OfflineCellKind.NULL->"null"
            }
            studioJsonQuote(key)+": "+encoded
        }.joinToString(", ","{","}")
    }.joinToString(",\n","[\n","\n]")
    ContractJson(output).parse();return output
}
internal fun syntheticOfflineRows(seed:Int,count:Int):OfflineDbGrid{
    require(count in 1..200)
    val rand=Random(seed)
    return OfflineDbGrid(listOf("id","name","email","score","status"),List(count){n->
        val id=(n+1).toString()
        listOf(id,"Synthetic User "+id,"test"+id+"@example.invalid",rand.nextInt(0,101).toString(),if(rand.nextBoolean())"active" else "inactive")
    })
}
