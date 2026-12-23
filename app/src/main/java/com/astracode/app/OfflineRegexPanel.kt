package com.astracode.app

import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun Bench.offlineRegexPanel() {
    SectionHeading("Offline project regex replacement")
    Note("Search saved eligible text sources with Java regular expressions and capture references such as $1. Preview every changed file through Source tools. Scope is a literal path prefix or the whole eligible project; large or pathological patterns are refused, not applied. No network.")
    OutlinedTextField(get("regexExpr"),{set("regexExpr",it.take(200))},label={Text("Regular expression")},enabled=idle,modifier=Modifier.fillMaxWidth().testTag("local-regex-expression"))
    OutlinedTextField(get("regexReplacement"),{set("regexReplacement",it.take(2000))},label={Text("Replacement (capture references allowed)")},enabled=idle,modifier=Modifier.fillMaxWidth().testTag("local-regex-replacement"))
    input("regexPrefix","Optional literal path prefix",200)
    flag("regexCase","Ignore case")
    task("Preview regex replacement") {
        check(preview.isEmpty()){"Review or discard the current preview first"}
        check(!dirty()){"Save open drafts first"}
        val expression=get("regexExpr");val replacement=get("regexReplacement")
        val prefix=get("regexPrefix").trim();val ignore=get("regexCase")=="on"
        require(prefix.isEmpty() || prefix.split('/').all{it.isNotEmpty() && it !in setOf(".","..") && '\\' !in it}){"Enter a relative path prefix"}
        val sources=readSources().filterKeys{prefix.isEmpty() || it==prefix || it.startsWith("$prefix/")}
        require(sources.isNotEmpty()){"No eligible source files match the selected scope"}
        val edits=withContext(Dispatchers.Default) {
            var bytes=0L; var matched=0
            val results=mutableListOf<Revision>()
            // Fail closed if a selected file exceeds the per-file parser limit.
            require(sources.size<=100){"Narrow the regex scope to at most 100 files"}
            for((path,source) in sources) {
                val revised=OfflineRegexReplace.replace(source,expression,replacement,ignore)
                matched+=revised.matches
                require(matched<=10000){"Narrow the regex scope to at most 10,000 matches"}
                if(revised.output!=source){
                    bytes+=revised.output.toByteArray().size
                    require(bytes<=4194304){"Narrow the replacement to 4 MiB of changed sources"}
                    results+=Revision(path,source,revised.output)
                }
            }
            results to matched
        }
        reviewMode=null;preview=edits.first
        "${edits.second} matches; ${edits.first.size} changed source files. Nothing written. Open Source tools for the checked diff review."
    }
}
