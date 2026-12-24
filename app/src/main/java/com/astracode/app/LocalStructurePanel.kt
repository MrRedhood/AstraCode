package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun Bench.localStructurePanel(jump:(String,Int)->Unit) {
    var tree by remember { mutableStateOf<LocalStructure.Tree?>(null) }
    SectionHeading("Offline syntax tree and local intelligence")
    Note("Structure and simple expression AST for saved Kotlin, Java, JavaScript and TypeScript files. Supported declarations and token-based complexity, possible unused/unreachable code, repeated function bodies and limited literal-expression type hints. Not compiler-level semantic analysis or proof; run tests after changes.")
    androidx.compose.material3.OutlinedTextField(get("astPath"),{set("astPath",it.take(300))},
        label={Text("Saved source path")}, enabled=idle,modifier=androidx.compose.ui.Modifier.fillMaxWidth().testTag("local-ast-path"))
    task("Analyze selected source") {
        authorize(ChatTool.READ,"Analyze the selected saved source")
        val path=get("astPath").trim()
        val source=withContext(Dispatchers.IO){requireNotNull(projectText(storage,path)){"No eligible saved source"}}
        val parsed=withContext(Dispatchers.Default){LocalStructure.parse(path,source)}
        tree=parsed
        val complexity=withContext(Dispatchers.Default){LocalStructure.estimatedComplexity(parsed)}
        val unused=withContext(Dispatchers.Default){LocalStructure.localUnusedCandidates(parsed)}
        val dead=withContext(Dispatchers.Default){LocalStructure.unreachableCandidates(parsed)}
        val duplicates=withContext(Dispatchers.Default){LocalStructure.duplicateBodies(parsed)}
        val patterns=withContext(Dispatchers.Default){LocalStructure.duplicatePatterns(parsed)}
        buildString {
            appendLine("${parsed.nodes.size} syntax nodes; ${parsed.declarations.size} recognized declarations")
            appendLine(if(parsed.valid)"Balanced delimiters; not a compiler syntax check" else parsed.notice)
            appendLine("Complexity estimates (1 + recognized branch tokens):")
            complexity.take(30).forEach{(d,score)->appendLine("${d.name}: $score")}
            appendLine("Potential unused direct immutable locals: "+unused.joinToString{it.name})
            appendLine("Potential unreachable direct declarations at lines: "+dead.joinToString())
            appendLine("Repeated function bodies: "+duplicates.joinToString("; "){group->group.joinToString{it.name}})
            appendLine("Possible structurally repeated bodies (identifier/literal-normalized, review only): "+patterns.joinToString("; "){group->group.joinToString{it.name}})
            appendLine("Explicit or supported expression type hints:")
            parsed.declarations.filter{it.typeHint!=null}.take(40).forEach{appendLine("${it.name}: ${it.typeHint}")}
        }
    }
    val current=tree
    if(current!=null) {
        Note("AST snapshot: ${current.path}. Reanalyze after edits.")
        input("astKind","Node kind (e.g. block, fun, expr:binary)",40)
        input("astName","Node name/operator filter",64)
        val kind=get("astKind");val name=get("astName")
        val hits=remember(current,kind,name){current.search(kind,name)}
        hits.take(60).forEach { node ->
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("${node.kind} ${node.name} · #${node.id} parent ${node.parent} · line ${node.line}")
                TextButton({jump(current.path,node.line)},enabled=idle){Text("Open")}
            }
        }
        if(hits.size>60)Note("First 60 displayed; narrow the filter.")
    }
    val activePath=get("astPath").trim()
    checkedLocalRenamePanel(current,activePath,{tree=it},jump)
    val legacyRename=!activePath.endsWith(".kt")
    if(legacyRename)input("astOldName","Direct immutable local identifier",64)
    input("astNewName",if(legacyRename)"New identifier / extracted constant name" else "Extracted constant name",64)
    input("astExtractLine","Return line for literal extraction",8)
    if(legacyRename)task("Preview scoped local rename"){
        authorize(ChatTool.READ,"Preview local source identifier edit")
        check(preview.isEmpty()){"Review or discard the existing source preview first"}
        check(!dirty()){"Save all drafts first"}
        val path=get("astPath").trim()
        val old=withContext(Dispatchers.IO){requireNotNull(projectText(storage,path))}
        val next=withContext(Dispatchers.Default){LocalStructure.renameLocal(LocalStructure.parse(path,old),get("astOldName"),get("astNewName"))}
        reviewMode=null;preview=listOf(Revision(path,old,next))
        "Open Source tools to review the exact scoped rename and apply through the existing checked transaction. No edit has been made."
    }
    task("Preview literal extraction"){
        authorize(ChatTool.READ,"Inspect the selected saved source for literal extraction")
        check(preview.isEmpty()){"Review or discard the existing source preview first"}
        check(!dirty()){"Save all drafts first"}
        val path=get("astPath").trim()
        val line=requireNotNull(get("astExtractLine").toIntOrNull()){"Enter a return line"}
        val old=withContext(Dispatchers.IO){requireNotNull(projectText(storage,path))}
        val next=withContext(Dispatchers.Default){LocalStructure.extractReturnLiteral(LocalStructure.parse(path,old),line,get("astNewName"))}
        reviewMode=null;preview=listOf(Revision(path,old,next))
        "Open Source tools to review the extracted literal and apply through the existing transaction."
    }
    input("astImportType","Unresolved public project type",64)
    task("Preview unique local type import"){
        authorize(ChatTool.READ,"Inspect eligible saved source declarations for unique type import")
        check(preview.isEmpty()){"Review or discard the existing source preview first"}
        check(!dirty()){"Save all drafts first"}
        val path=get("astPath").trim();val name=get("astImportType").trim()
        val files=readSources()
        val proposed=withContext(Dispatchers.Default){proposeLocalTypeImport(path,files,name)}
        reviewMode=null;preview=listOf(Revision(proposed.path,proposed.old,proposed.updated))
        "Unique eligible project declaration: ${proposed.target}. Open Source tools to review, then compile to verify. No automatic source edit."
    }
    task("Preview organize explicit imports"){
        authorize(ChatTool.READ,"Inspect the selected saved explicit imports")
        check(preview.isEmpty()){"Review or discard the existing source preview first"}
        check(!dirty()){"Save all drafts first"}
        val path=get("astPath").trim()
        val old=withContext(Dispatchers.IO){requireNotNull(projectText(storage,path))}
        val next=withContext(Dispatchers.Default){LocalStructure.organizeImports(path,old)}
        if(old==next)return@task "No import change needed."
        reviewMode=null;preview=listOf(Revision(path,old,next))
        "Open Source tools to review the sorted explicit imports. Identical duplicate imports removed. No unused-import guess or edit has been made."
    }
}
