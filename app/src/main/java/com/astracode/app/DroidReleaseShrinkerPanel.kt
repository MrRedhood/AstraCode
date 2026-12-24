package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.*

@Composable
internal fun Bench.offlineDroidOptimizerPanel(privateProject:Boolean){
    SectionHeading("AstraDroid · Release size optimization")
    Note("Enable Android's built-in release code/resource shrinker with a source-only reviewed edit. Supported: a simple Android application Kotlin Gradle release block with both explicit flags and existing proguard-rules.pro. Reflection, JNI, serialization and dynamic resource lookup can require keep rules. This never deletes individual resources, rewrites APKs or changes signing.")
    if(!privateProject){Note("Use a private project.");return}
    var path by remember{mutableStateOf("app/build.gradle.kts")}
    var preview by remember{mutableStateOf<Revision?>(null)}
    OutlinedTextField(path,{path=it.take(240);preview=null},label={Text("Saved application module build.gradle.kts")},modifier=Modifier.fillMaxWidth().testTag("droid-shrink-path"),singleLine=true,enabled=idle)
    task("Preview release shrinking",path.isNotBlank()){
        val selected=path
        val before=withContext(Dispatchers.IO){
            require(isAiWorkspaceTextFile(selected)&&!isSigningMaterial(selected)&&selected.substringAfterLast('/')=="build.gradle.kts"){"Choose a private module build.gradle.kts"}
            val rules=selected.substringBeforeLast('/',"").let{if(it.isBlank())"proguard-rules.pro" else it+"/proguard-rules.pro"}
            val entry=requireNotNull(findWorkspaceEntry(storage,rules)){"Create and review proguard-rules.pro yourself first"}
            require(entry.type==com.astracode.filesystem.FileEntryType.FILE&&entry.sizeBytes in 0..512L*1024){"Expected bounded regular ProGuard source"}
            require(com.astracode.app.storage.WorkspaceSafety.validatePath(rules)==rules)
            val ruleBytes=storage.readBytes(rules)
            require(ruleBytes.size.toLong()==entry.sizeBytes)
            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(ruleBytes))
            requireNotNull(projectText(storage,selected)){"Saved Gradle file missing"}
        }
        val after=droidShrinkRelease(before)
        if(after==before){preview=null;"Both flags are already enabled; no change"}
        else{
            val change=Revision(selected,before,after)
            exactDroidReviewDiff(change);preview=change
            "Release optimization candidate ready."
        }
    }
    preview?.let{change->
        SelectionContainer{Text(exactDroidReviewDiff(change),style=MaterialTheme.typography.bodySmall)}
        task("Review and save release optimization"){
            check(preview==change&&path==change.path)
            check(withContext(Dispatchers.IO){projectText(storage,path)==change.before}){"Source changed; preview again"}
            check(gate.review("Enable release shrinking?",exactDroidReviewDiff(change)+"\n\nKeep a baseline release APK, then perform a new build of the same variant, verify and test it (especially reflective and native paths), and compare both APKs in Artifact explorer → Size. Restore the checkpoint if behavior changes.","Apply"))
            checkpoint();applyBatch(listOf(change),false);preview=null
            "Saved source flags. No build has run. Build and test the exact release variant before comparing artifacts."
        }
    }
}
