package com.astracode.app

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

@Composable
internal fun Bench.offlineDataPage(){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var page by remember(run.workspace){mutableStateOf("Design")}
    var tables by remember(run.workspace){mutableStateOf(emptyList<OfflineDbTable>())}
    var columns by remember(run.workspace){mutableStateOf(emptyList<OfflineDbColumn>())}
    var tableName by remember(run.workspace){mutableStateOf("items")}
    var columnName by remember(run.workspace){mutableStateOf("id")}
    var columnType by remember(run.workspace){mutableStateOf(OfflineDbType.INTEGER)}
    var primary by remember(run.workspace){mutableStateOf(true)}
    var required by remember(run.workspace){mutableStateOf(false)}
    var referenceTable by remember(run.workspace){mutableStateOf("")}
    var referenceColumn by remember(run.workspace){mutableStateOf("")}
    var source by remember(run.workspace){mutableStateOf<ByteArray?>(null)}
    var sourceUri by remember(run.workspace){mutableStateOf<Uri?>(null)}
    var alternate by remember(run.workspace){mutableStateOf<ByteArray?>(null)}
    var alternateUri by remember(run.workspace){mutableStateOf<Uri?>(null)}
    var schema by remember(run.workspace){mutableStateOf<OfflineDbSchema?>(null)}
    var comparison by remember(run.workspace){mutableStateOf<OfflineDbComparison?>(null)}
    var outputDb by remember(run.workspace){mutableStateOf<ByteArray?>(null)}
    var export by remember(run.workspace){mutableStateOf<ByteArray?>(null)}
    var query by remember(run.workspace){mutableStateOf("SELECT * FROM items LIMIT 50")}
    var argument by remember(run.workspace){mutableStateOf("")}
    var queryGrid by remember(run.workspace){mutableStateOf<OfflineDbGrid?>(null)}
    var picking by remember(run.workspace){mutableStateOf("")}
    var fileBusy by remember(run.workspace){mutableStateOf(false)}
    val available=idle && !fileBusy && picking.isEmpty() && export==null
    choices(listOf("Design","Inspect and query","Compare","Dataset"),page){page=it;outputDb=null}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->
        val slot=picking;picking=""
        if(uri!=null && slot.isNotEmpty())scope.launch{
            fileBusy=true
            try{
                val data=withContext(Dispatchers.IO){
                    requireNotNull(context.contentResolver.openInputStream(uri)).use{input->
                        val out=ByteArrayOutputStream();val buffer=ByteArray(32768)
                        while(true){val n=input.read(buffer);if(n<0)break;require(out.size()+n<=DB_MIGRATION_LIMIT);out.write(buffer,0,n)}
                        out.toByteArray().also(::requireStandaloneSqlite)
                    }
                }
                if(slot=="A"){source=data;sourceUri=uri;schema=null;queryGrid=null}else{alternate=data;alternateUri=uri}
                comparison=null;outputDb=null
                report="Selected SQLite snapshot "+slot+". Source is not written."
            }catch(e:CancellationException){throw e}catch(_:Exception){report="Choose a closed standalone SQLite snapshot under 16 MiB."}
            finally{fileBusy=false}
        }
    }
    val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.sqlite3")){uri->
        val bytes=export;export=null
        if(uri!=null&&bytes!=null)scope.launch{
            fileBusy=true
            try{
                require(!sameStudioDocument(uri,sourceUri)&&!sameStudioDocument(uri,alternateUri)){"Choose a different new destination."}
                withContext(Dispatchers.IO){
                    requireNotNull(context.contentResolver.openOutputStream(uri,"w")).use{it.write(bytes);it.flush()}
                    // Confirm bytes after write rather than report success on stream open alone.
                    requireNotNull(context.contentResolver.openInputStream(uri)).use{input->
                        var offset=0;val buffer=ByteArray(32768)
                        while(true){val n=input.read(buffer);if(n<0)break;check(offset+n<=bytes.size)
                            for(i in 0 until n)check(buffer[i]==bytes[offset+i])
                            offset+=n
                        };check(offset==bytes.size)
                    }
                }
                report="Verified SQLite copy exported ("+bytes.size+" bytes). Original snapshots unchanged."
            }catch(e:CancellationException){throw e}catch(_:Exception){report="Export could not be verified. Original selection is never opened for writing."}
            finally{fileBusy=false}
        }
    }
    when(page){
        "Design"->{
            SectionHeading("Visual SQLite schema designer")
            Note("Design simple tables and single-column foreign-key relationships. Creates a new private database, never edits an existing one.")
            OutlinedTextField(tableName,{tableName=it.take(64)},label={Text("Table name")},enabled=available)
            columns.forEach{c->Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                Text(c.name+" · "+c.type+(if(c.primary)" · PRIMARY KEY" else  "")+(if(c.required)" · NOT NULL" else  "")+(c.referenceTable?.let{" → "+it+"."+c.referenceColumn}?:""),Modifier.weight(1f))
                TextButton({columns=columns-c},enabled=available){Text("Remove")}
            }}
            OutlinedTextField(columnName,{columnName=it.take(64)},label={Text("Column name")},enabled=available)
            choices(OfflineDbType.entries.map{it.name},columnType.name){columnType=OfflineDbType.valueOf(it)}
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                Checkbox(primary,{primary=it},enabled=available);Text("Primary key")
                Checkbox(required,{required=it},enabled=available);Text("Required")
            }
            OutlinedTextField(referenceTable,{referenceTable=it.take(64)},label={Text("Referenced table (optional)")},enabled=available)
            OutlinedTextField(referenceColumn,{referenceColumn=it.take(64)},label={Text("Referenced column")},enabled=available)
            OutlinedButton({
                val candidate=OfflineDbColumn(columnName,columnType.name,primary,required,referenceTable.ifBlank{null},referenceColumn.ifBlank{null})
                // Validate same grammar as actual schema generation.
                if(runCatching{offlineTableDdl(OfflineDbTable(tableName,columns+candidate))}.isSuccess){
                    columns=columns+candidate;columnName="";primary=false;required=false;referenceTable="";referenceColumn=""
                }else report="Check identifiers, unique column names, primary key and relationship fields."
            },enabled=available&&columns.size<32){Text("Add column")}
            OutlinedButton({
                val candidate=OfflineDbTable(tableName,columns)
                if(runCatching{offlineTableDdl(candidate)}.isSuccess && tables.none{it.name.equals(tableName,true)}){
                    tables=tables+candidate;columns=emptyList();tableName="";outputDb=null
                }else report="Choose a valid unique table with at least one column."
            },enabled=available&&columns.isNotEmpty()&&tables.size<12){Text("Add table")}
            tables.forEach{t->
                Text(t.name,style=MaterialTheme.typography.titleSmall)
                SelectionContainer{Text(offlineTableDdl(t),style=MaterialTheme.typography.bodySmall)}
                TextButton({tables=tables-t;outputDb=null},enabled=available){Text("Remove table")}
            }
            if(tables.isNotEmpty()){
                OfflineRelationshipGraph(OfflineDbSchema(1,tables))
                button("Create reviewed local SQLite database",available){
                    val exact=tables.toList()
                    action("Create offline SQLite database"){
                        check(gate.review("Create new private database?",exact.joinToString("\n",transform=::offlineTableDdl),"Create local copy"))
                        outputDb=withContext(Dispatchers.IO){createOfflineDatabase(context.cacheDir,exact)}
                        "Created and integrity-checked new SQLite database. Export it to a new file."
                    }
                }
                outputDb?.let{bytes->button("Export new database",available){export=bytes;exporter.launch("astra-designed.db")}}
                input("dataCodePath","New generated Python CRUD file")
                val selected=get("dataTable")
                choices(tables.map{it.name},selected){set("dataTable",it)}
                val target=tables.firstOrNull{it.name==selected}
                if(target!=null)task("Generate reviewed CRUD code",get("dataCodePath").endsWith(".py")){
                    val path=get("dataCodePath");val code=offlineCrudPython(target)
                    check(gate.review("Create generated source?",path+"\n"+code,"Create source"))
                    makeFiles(mapOf(path to code))
                    "Generated parameterized Python sqlite3 model and CRUD functions. No database mutation."
                }
            }
        }
        "Inspect and query","Compare"->{
            SectionHeading("Offline SQLite studio")
            Note("Read only on sandbox copies of selected closed snapshots. No WAL, views, triggers, virtual tables, attached databases or arbitrary SQL. Result strings and row counts bounded.")
            OutlinedButton({picking="A";picker.launch(arrayOf("*/*"))},enabled=available){Text("Choose database A")}
            if(source!=null)Note("A · "+source!!.size+" bytes")
            if(page=="Compare"){
                OutlinedButton({picking="B";picker.launch(arrayOf("*/*"))},enabled=available){Text("Choose database B")}
                if(alternate!=null)Note("B · "+alternate!!.size+" bytes")
                button("Compare bounded schemas",available&&source!=null&&alternate!=null){
                    val a=source!!;val b=alternate!!
                    action("Compare local SQLite schemas"){
                        comparison=withContext(Dispatchers.IO){offlineCompareSchema(inspectOfflineDatabase(context.cacheDir,a),inspectOfflineDatabase(context.cacheDir,b))}
                        "Compared supported table/column schema. Review all findings and any additive migration."
                    }
                }
                comparison?.let{c->
                    Note(c.findings.joinToString("\n").ifBlank{"No table/column differences in supported schema."})
                    Note(if(c.complete)"Supported additive changes only. Rehearse actual migration before use." else "Unsupported removals/changes present; generated SQL is incomplete and must not be used as full migration.")
                    if(c.migration.isNotBlank())SelectionContainer{Text(c.migration)}
                    input("dataMigrationPath","New migration SQL path")
                    task("Save reviewed additive migration",c.complete&&c.migration.isNotBlank()&&get("dataMigrationPath").endsWith(".sql")){
                        val path=get("dataMigrationPath")
                        check(gate.review("Create migration draft?",path+"\n"+c.migration,"Create draft"))
                        makeFiles(mapOf(path to c.migration))
                        "Draft created; use SQLite migrations to rehearse against a separate copy."
                    }
                }
            }else{
                button("Inspect schema and relationship graph",available&&source!=null){
                    val a=source!!
                    action("Inspect local SQLite schema"){
                        schema=withContext(Dispatchers.IO){inspectOfflineDatabase(context.cacheDir,a)}
                        "Inspected schema of selected private snapshot."
                    }
                }
                schema?.let{OfflineRelationshipGraph(it)}
                OutlinedTextField(query,{query=it.take(2000)},label={Text("Read-only SQL SELECT")},modifier=Modifier.fillMaxWidth(),enabled=available)
                OutlinedTextField(argument,{argument=it.take(512)},label={Text("Optional single ? argument")},enabled=available)
                Note("One saved table, simple projection, optional literal ? comparison and order, LIMIT up to 100. Example: SELECT id,name FROM items WHERE id = ?. For supported writes/DDL use Services → SQLite migrations on a separate copy.")
                listOf(false,true).forEach{plan->
                    button(if(plan)"Explain query plan" else "Run read-only query",available&&source!=null){
                        val a=source!!;val sql=query;val arg=argument
                        action(if(plan)"Inspect local query plan" else "Run local read-only query"){
                            val signal=android.os.CancellationSignal()
                            queryGrid=coroutineScope {
                                val worker=async(Dispatchers.IO){readOfflineQuery(context.cacheDir,a,sql,arg,plan,signal)}
                                try{withTimeout(5000){worker.await()}}
                                finally{signal.cancel();worker.cancel()}
                            }
                            "Completed on a private copy. No original changes."
                        }
                    }
                }
                queryGrid?.let{OfflineDataGridPreview(it)}
                button("Verify backup or restore snapshot",available&&source!=null){
                    val a=source!!
                    action("Verify local SQLite backup"){
                        withContext(Dispatchers.IO){verifyOfflineDatabaseBackup(context.cacheDir,a)}
                        outputDb=a.copyOf()
                        "Verified standalone SQLite snapshot; select a new destination."
                    }
                }
                outputDb?.let{bytes->button("Export verified backup / restored copy",available){export=bytes;exporter.launch("astra-data-backup.db")}}
            }
            TextButton({source=null;alternate=null;sourceUri=null;alternateUri=null;schema=null;queryGrid=null;comparison=null;outputDb=null},enabled=available){Text("Clear selected databases and results")}
        }
        else->offlineDatasetPage()
    }
}
private fun sameStudioDocument(a:Uri,b:Uri?):Boolean{
    if(b==null)return false
    return a==b || a.authority==b.authority&&runCatching{DocumentsContract.getDocumentId(a)==DocumentsContract.getDocumentId(b)}.getOrDefault(false)
}
@Composable
private fun OfflineRelationshipDiagram(schema:OfflineDbSchema){
    val tables=schema.tables.take(24)
    if(tables.isEmpty())return
    val locations=tables.mapIndexed{i,t->t.name to (i%2 to i/2)}.toMap()
    val edges=tables.flatMap{t->t.columns.mapNotNull{c->c.referenceTable?.takeIf{it in locations}?.let{t.name to it}}}.distinct()
    val color=MaterialTheme.colorScheme.primary
    Note("Relationship diagram · directed links point toward referenced tables."+(if(schema.tables.size>24) " Showing first 24." else ""))
    Box(Modifier.horizontalScroll(rememberScrollState())){
        Box(Modifier.width(380.dp).height((((tables.size+1)/2)*76+8).dp)){
            Canvas(Modifier.matchParentSize()){
                edges.forEach{(from,to)->
                    val a=locations.getValue(from);val b=locations.getValue(to)
                    val sx=(a.first*190+85).dp.toPx();val sy=(a.second*76+24).dp.toPx()
                    val tx=(b.first*190+85).dp.toPx();val ty=(b.second*76+24).dp.toPx()
                    if(a!=b){
                        val mid=(sy+ty)/2;val mx=(sx+tx)/2
                        drawLine(color,Offset(sx,sy),Offset(mx,mid),2.dp.toPx())
                        drawLine(color,Offset(mx,mid),Offset(tx,ty),2.dp.toPx())
                        val px=(mx+tx)/2;val py=(mid+ty)/2
                        val dx=tx-mx;val dy=ty-mid
                        val length=kotlin.math.sqrt(dx*dx+dy*dy)
                        if(length>0f){
                            val ux=dx/length;val uy=dy/length;val size=8.dp.toPx()
                            drawLine(color,Offset(px,py),Offset(px-ux*size-uy*size/2,py-uy*size+ux*size/2),2.dp.toPx())
                            drawLine(color,Offset(px,py),Offset(px-ux*size+uy*size/2,py-uy*size-ux*size/2),2.dp.toPx())
                        }
                    }
                }
            }
            tables.forEach{table->
                val p=locations.getValue(table.name)
                Surface(Modifier.offset((p.first*190+6).dp,(p.second*76+4).dp).width(158.dp).height(40.dp),
                    shape=MaterialTheme.shapes.small,color=MaterialTheme.colorScheme.secondaryContainer){
                    Box(Modifier.padding(4.dp)){Text(table.name.take(20)+(if(table.name.length>20) "…" else ""),maxLines=1)}
                }
            }
        }
    }
}
@Composable
private fun OfflineRelationshipGraph(schema:OfflineDbSchema){
    SectionHeading("Tables and relationships")
    Note("Schema version "+schema.version+" · "+schema.tables.size+" tables")
    schema.unsupported.forEach{Note(it)}
    OfflineRelationshipDiagram(schema)
    schema.indexes.forEach{index->Note("Index "+index.name+" → "+index.table+"("+index.columns.joinToString()+")"+(if(index.unique) " · unique" else ""))}
    schema.tables.forEach{table->
        Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh){
            Column(Modifier.fillMaxWidth().padding(8.dp)){
                Text(table.name,style=MaterialTheme.typography.titleMedium)
                table.columns.forEach{c->
                    Text(c.name+" : "+c.type+(if(c.primary)" [PK]" else  "")+(if(c.required)" [required]" else  ""))
                    if(c.referenceTable!=null)Text("  └─ FK → "+c.referenceTable+"."+c.referenceColumn,color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
@Composable
private fun OfflineDataGridPreview(grid:OfflineDbGrid){
    Note(grid.rows.size.toString()+" rows · "+grid.columns.size+" columns. Cell display bounded."+(if(grid.truncated)" Additional rows omitted." else  ""))
    Column(Modifier.horizontalScroll(rememberScrollState())){
        Row{grid.columns.forEach{Text(it,Modifier.width(120.dp).padding(3.dp),style=MaterialTheme.typography.titleSmall)}}
        grid.rows.take(20).forEach{row->Row{row.forEach{Text(it.take(80),Modifier.width(120.dp).padding(3.dp),style=MaterialTheme.typography.bodySmall)}}}
    }
}
@Composable
private fun Bench.offlineDatasetPage(){
    SectionHeading("Local dataset editor")
    Note("Import bounded CSV or uniform JSON scalar objects. Edit individual typed cells, add/drop rows, preview a table and export a new project file. Nested JSON unsupported. No AI or network. CSV cells beginning with formula markers are preserved; treat as data when opening spreadsheet software.")
    var format by remember(run.workspace){mutableStateOf("CSV")}
    var raw by remember(run.workspace){mutableStateOf("")}
    var grid by remember(run.workspace){mutableStateOf<OfflineDbGrid?>(null)}
    var rowIndex by remember(run.workspace){mutableStateOf(0)}
    var colIndex by remember(run.workspace){mutableStateOf(0)}
    var originalPath by remember(run.workspace){mutableStateOf("")}
    var originalText by remember(run.workspace){mutableStateOf("")}
    choices(listOf("CSV","JSON"),format){format=it;originalPath="";originalText=""}
    input("dataInputPath","Saved project CSV or JSON path")
    task("Load saved local dataset",get("dataInputPath").endsWith(".csv")||get("dataInputPath").endsWith(".json")){
        val path=get("dataInputPath")
        authorize(ChatTool.READ,"Open selected local dataset only: "+path)
        val saved=withContext(Dispatchers.IO){requireNotNull(projectText(storage,path)){"Saved dataset unavailable."}}
        val kind=if(path.endsWith(".csv")) "CSV" else "JSON"
        val parsed=withContext(Dispatchers.Default){if(kind=="CSV")offlineCsv(saved) else offlineJsonGrid(saved)}
        originalPath=path;originalText=saved;format=kind;grid=parsed;rowIndex=0;colIndex=0;raw=""
        "Loaded private saved dataset into a local editable draft."
    }
    OutlinedTextField(raw,{raw=it.take(64000)},label={Text("Paste data")},modifier=Modifier.fillMaxWidth(),maxLines=5,enabled=idle)
    button("Load editable table",raw.isNotBlank()){
        try{grid=if(format=="CSV")offlineCsv(raw)else offlineJsonGrid(raw);rowIndex=0;colIndex=0;raw="";originalPath="";originalText="";report="Loaded editable local dataset."}
        catch(_:Exception){report="Invalid or unsupported table. Use uniform scalar-valued objects or rectangular CSV, up to 200 rows."}
    }
    OfflineSyntheticRulePanel(run.workspace,idle){generated->grid=generated;rowIndex=0;colIndex=0;originalPath="";originalText=""}
    grid?.let{g->
        OfflineDataGridPreview(g)
        if(g.rows.isNotEmpty()){
            choices(g.rows.indices.map{(it+1).toString()},(rowIndex+1).toString()){rowIndex=it.toInt()-1}
            choices(g.columns,g.columns.getOrElse(colIndex){""}){colIndex=g.columns.indexOf(it)}
            if(rowIndex in g.rows.indices&&colIndex in g.columns.indices){
                OutlinedTextField(g.rows[rowIndex][colIndex],{v->
                    val updated=g.rows.mapIndexed{i,row->if(i==rowIndex)row.mapIndexed{j,cell->if(j==colIndex)v.take(1000)else cell}else row}
                    grid=g.copy(rows=updated)
                },label={Text("Selected cell")},enabled=idle)
                if(format=="JSON"){
                    val matrix=g.jsonKinds?:List(g.rows.size){List(g.columns.size){OfflineCellKind.STRING}}
                    val selected=matrix[rowIndex][colIndex]
                    choices(OfflineCellKind.entries.map{it.name},selected.name){kind->
                        grid=g.copy(jsonKinds=matrix.mapIndexed{i,row->if(i==rowIndex)row.mapIndexed{j,cell->if(j==colIndex)OfflineCellKind.valueOf(kind) else cell} else row})
                    }
                }
                TextButton({grid=g.copy(rows=g.rows.filterIndexed{i,_->i!=rowIndex},jsonKinds=g.jsonKinds?.filterIndexed{i,_->i!=rowIndex});rowIndex=0},enabled=idle){Text("Delete selected draft row")}
            }
        }
        TextButton({grid=g.copy(rows=g.rows+listOf(List(g.columns.size){""}),jsonKinds=g.jsonKinds?.plus(listOf(List(g.columns.size){OfflineCellKind.STRING})));rowIndex=g.rows.size},enabled=idle&&g.rows.size<200){Text("Add draft row")}
        if(originalPath.isNotBlank()){
            Note("Editing saved file draft: "+originalPath+". Apply uses current exact original fingerprint, reviewed diff and recoverable transaction.")
            task("Review and apply saved dataset edits"){
                val path=originalPath;val before=originalText
                val body=if(format=="CSV")offlineCsvText(g) else offlineJsonText(g)
                require(body.length<=64000)
                require(projectText(storage,path)==before){"Saved dataset changed. Reload before applying."}
                val change=Revision(path,before,body)
                check(gate.review("Apply one dataset file?",change.diff()+"\nSource SHA "+contentId(before.toByteArray())+"\nNew SHA "+contentId(body.toByteArray()),"Apply reviewed edit"))
                require(projectText(storage,path)==before){"Source changed after review."}
                checkpoint();applyBatch(listOf(change),true)
                originalText=body
                "Applied one reviewed dataset edit; use Source history for recovery."
            }
        }
        input("dataExportPath","New dataset path (.csv or .json)")
        task("Review and save dataset",get("dataExportPath").let{if(format=="CSV")it.endsWith(".csv")else it.endsWith(".json")}){
            val path=get("dataExportPath");val body=if(format=="CSV")offlineCsvText(g)else offlineJsonText(g)
            require(body.length<=64000){"Export exceeds the supported size."}
            check(gate.review("Create new local dataset?",path+" · "+g.rows.size+" rows. Existing files will not be replaced.","Save dataset"))
            makeFiles(mapOf(path to body))
            "Saved new local dataset."
        }
        TextButton({grid=null;raw="";originalPath="";originalText=""},enabled=idle){Text("Discard in-memory dataset")}
    }
}
