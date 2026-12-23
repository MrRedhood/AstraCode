package com.astracode.app

import androidx.compose.material3.*
import androidx.compose.runtime.*
import java.nio.file.Files
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun Bench.pocketLockPanel(settings:Map<String,String>){
    var expanded by remember{mutableStateOf(false)}
    OutlinedButton({expanded=!expanded},enabled=idle){Text(if(expanded)"Hide dependency locks & npm cache" else "Dependency locks & npm cache")}
    if(!expanded)return
    Note("Inventory recognized pinned dependency records locally. Cache-only npm lock generation is isolated from source and supports public registry semver ranges. Other lock formats can be inventoried and used with their compatible installed toolchains; this generator never guesses their resolutions.")
    task("Inspect dependency lock evidence"){
        authorize(ChatTool.READ,"Inspect bounded saved text lockfiles locally.")
        val entries=withContext(Dispatchers.IO){pocketLockInventory(projectSources(storage))}
        if(entries.isEmpty())"No recognized lock in bounded saved text snapshot."
        else entries.joinToString("\n"){it.path+" · "+it.bytes+" bytes · SHA-256 "+it.digest}
    }
    task("Review cache-only npm lock generation"){preparePocketNpmLock(settings)}
    task("Inspect and verify local npm cache"){
        val stage=withContext(Dispatchers.IO){Files.createTempDirectory(app.cacheDir.canonicalFile.toPath(),"astra-npm-cache-").toFile()}
        try{
            val script=pocketNpmCacheVerifyCommand(stage,settings.filterKeys{it in pocketToolKeys})
            check(gate.review("Verify local npm cache?",script+"\nNpm verifies the runtime HOME/.npm cache, may garbage-collect unreferenced entries, and ignores source .npmrc and user/global config. No project source modification or package download.","Verify cache"))
            val result=command(script)
            require(result.ok){"Npm cache verification did not complete."}
            result.text.take(12000)
        }finally{withContext(NonCancellable+Dispatchers.IO){stage.deleteRecursively()}}
    }
}
