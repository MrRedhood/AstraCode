package com.astracode.app

import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class PocketLockEntry(val path:String,val digest:String,val bytes:Int)
internal fun pocketLockInventory(sources:Map<String,String>):List<PocketLockEntry>{
    val names=setOf("package-lock.json","npm-shrinkwrap.json","yarn.lock","pnpm-lock.yaml","poetry.lock","uv.lock",
        "Pipfile.lock","Cargo.lock","go.sum","pubspec.lock","gradle.lockfile","verification-metadata.xml","requirements.lock")
    return sources.entries.filter{(path,_)->path.substringAfterLast('/') in names||path.endsWith(".lockfile")}
        .sortedBy{it.key}.take(120).map{(path,text)->
            val bytes=text.toByteArray();PocketLockEntry(path,cacheDigest(bytes.inputStream()),bytes.size)
        }
}
private val npmDependencyFields=setOf("dependencies","devDependencies","optionalDependencies","peerDependencies")
private val npmNamePattern=Regex("(?:@[A-Za-z0-9][A-Za-z0-9_.-]{0,49}/)?[A-Za-z0-9][A-Za-z0-9_.-]{0,79}")
internal fun pocketNpmManifest(text:String):JSONObject{
    require(text.toByteArray().size<=128*1024&&ContractJson(text).parse() is Map<*,*>)
    val o=JSONObject(text)
    require(o.optString("name").matches(npmNamePattern)&&o.optString("version").matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+(?:-[A-Za-z0-9.-]+)?"))){"Named, fixed-version npm project required."}
    require(listOf("workspaces","overrides","resolutions","bundleDependencies","bundledDependencies").none(o::has)){"Unsupported workspace or dependency override fields."}
    if(o.has("packageManager"))require(o.getString("packageManager").matches(Regex("npm@[0-9]+\\.[0-9]+\\.[0-9]+"))){"Use a supported npm package manager."}
    npmDependencyFields.forEach{field->
        if(o.has(field)){
            val deps=o.getJSONObject(field);require(deps.length()<=200)
            deps.keys().forEach{key->
                val value=deps.get(key) as? String?:error("Invalid dependency version")
                require(key.matches(npmNamePattern)&&value.matches(Regex("[0-9xX*.^~<>=| -]{1,100}"))){"Only public registry semver/range dependencies; no file/git/URL/link references."}
            }
        }
    }
    return o
}
internal fun validatePocketNpmLock(text:String,manifest:JSONObject):JSONObject{
    require(text.toByteArray().size<=512*1024&&ContractJson(text,512*1024).parse() is Map<*,*>&&cleaned(text)==text)
    val o=JSONObject(text)
    require(o.getInt("lockfileVersion") in 2..3)
    require(o.optString("name")==manifest.getString("name")&&o.optString("version")==manifest.getString("version"))
    val packages=o.getJSONObject("packages");require(packages.length() in 1..2000)
    val root=packages.getJSONObject("")
    for(key in npmDependencyFields){
        fun entries(json:JSONObject)=json.optJSONObject(key)?.let{deps->deps.keys().asSequence().associateWith{deps.getString(it)}}.orEmpty()
        require(entries(root)==entries(manifest)){"Root lock manifest dependencies differ."}
    }
    packages.keys().forEach{path->
        if(path.isNotEmpty()){
            require(path.startsWith("node_modules/")&&path.length<=500&&path.split('/').none{it.isBlank()||it=="."||it==".."||it.contains('\\')||it.any(Char::isISOControl)})
            val p=packages.getJSONObject(path)
            require(!p.optBoolean("link")&&p.optString("version").isNotBlank())
            if(p.has("resolved")){
                val uri=URI(p.getString("resolved"))
                require(uri.scheme=="https"&&uri.host=="registry.npmjs.org"&&uri.userInfo==null&&uri.port==-1&&uri.query==null&&uri.fragment==null){"Non-public or credential-bearing lock download URL."}
                require(p.optString("integrity").matches(Regex("sha(?:1|256|384|512)-[A-Za-z0-9+/=]{20,160}"))){"Missing supported lock integrity hash."}
            }else require(p.optBoolean("inBundle")){"Non-registry package missing resolved integrity proof."}
            npmDependencyFields.forEach{key->
                p.optJSONObject(key)?.let{deps->deps.keys().forEach{k->require(k.matches(npmNamePattern)&&deps.getString(k).matches(Regex("[0-9xX*.^~<>=| -]{1,100}")))}} 
            }
        }
    }
    return o
}
/** Fresh private stage contains neither a project .npmrc nor shared config identity. */
internal fun pocketNpmIsolation(stage:File):String{
    require(stage.isDirectory&&stage.canonicalFile==stage.absoluteFile)
    return "cd "+shellQuote(stage.absolutePath)+"\n"+
        "unset NPM_TOKEN NODE_AUTH_TOKEN\n"+
        "umask 077\n"+
        "if [ -e .astra-npm-user.conf ] || [ -L .astra-npm-user.conf ] || [ -e .astra-npm-global.conf ] || [ -L .astra-npm-global.conf ]; then exit 1; fi\n"+
        "(set -C; : > .astra-npm-user.conf; : > .astra-npm-global.conf)\n"
}
internal fun pocketNpmConfigFlags(stage:File):String{
    val d='$'
    return "--registry=https://registry.npmjs.org/ --userconfig="+shellQuote(File(stage,".astra-npm-user.conf").absolutePath)+
        " --globalconfig="+shellQuote(File(stage,".astra-npm-global.conf").absolutePath)+
        " --cache=\""+d+"{HOME:?Local runtime HOME is missing}/.npm\""
}
internal fun pocketNpmLockCommand(stage:File,settings:Map<String,String>):String{
    require(settings.keys.all{it in pocketToolKeys})
    return envScript(settings)+"set -euo pipefail\n"+pocketNpmIsolation(stage)+
        "npm install --package-lock-only --offline --ignore-scripts --no-audit --no-fund "+pocketNpmConfigFlags(stage)+"\n"
}
internal fun pocketNpmCacheVerifyCommand(stage:File,settings:Map<String,String>):String{
    require(settings.keys.all{it in pocketToolKeys})
    return envScript(settings)+"set -euo pipefail\n"+pocketNpmIsolation(stage)+
        "npm cache verify --offline --ignore-scripts --no-audit --no-fund "+pocketNpmConfigFlags(stage)+"\n"
}
internal suspend fun DevelopmentRun.preparePocketNpmLock(settings:Map<String,String>):String{
    authorize(ChatTool.READ,"Inspect the exact saved npm manifest and optional existing package lock.")
    require(ChatTool.TERMINAL in enabled()&&!dirty()&&!pending)
    projectRoot()
    val inputs=withContext(Dispatchers.IO){
        require(!storage.exists("npm-shrinkwrap.json")){"This generator supports package-lock.json only. Remove no files automatically."}
        val manifest=requireNotNull(projectText(storage,"package.json")){"No package.json"}
        val old=projectText(storage,"package-lock.json")
        require(!storage.exists("package-lock.json")||old!=null){"Existing lock is unreadable or too large; preserve it."}
        val parsed=pocketNpmManifest(manifest)
        if(old!=null){
            // Existing root lock may be stale; only accept a lock whose recorded root is independently valid.
            val existing=JSONObject(old);val root=existing.getJSONObject("packages").getJSONObject("")
            val prior=JSONObject().put("name",existing.getString("name")).put("version",existing.getString("version"))
            npmDependencyFields.forEach{key->root.optJSONObject(key)?.let{prior.put(key,it)}}
            validatePocketNpmLock(old,pocketNpmManifest(prior.toString()))
        }
        Triple(manifest,old,parsed)
    }
    val stage=withContext(Dispatchers.IO){Files.createTempDirectory(app.cacheDir.canonicalFile.toPath(),"astra-lock-").toFile()}
    try{
        withContext(Dispatchers.IO){
            File(stage,"package.json").writeText(inputs.first)
            if(inputs.second!=null)File(stage,"package-lock.json").writeText(requireNotNull(inputs.second))
        }
        val script=pocketNpmLockCommand(stage,settings.filterKeys{it in pocketToolKeys})
        check(gate.review("Resolve an offline npm lock candidate?",script+"\nOnly the copied reviewed public-registry manifest and optional lock are used; cache-only, lifecycle scripts disabled. No project edits until the separate diff review.","Generate candidate"))
        val result=command(script)
        require(result.ok){"Available npm cache could not resolve lock; no source modified."}
        val generated=withContext(Dispatchers.IO){
            require(File(stage,"package.json").readText()==inputs.first){"Copied manifest changed; no candidate."}
            val lock=File(stage,"package-lock.json")
            require(lock.isFile&&lock.canonicalFile==lock.absoluteFile&&lock.length() in 1..512L*1024)
            Files.newInputStream(lock.toPath(),LinkOption.NOFOLLOW_LINKS).bufferedReader(Charsets.UTF_8).use{it.readText()}.also{validatePocketNpmLock(it,inputs.third)}
        }
        require(withContext(Dispatchers.IO){projectText(storage,"package.json")==inputs.first&&projectText(storage,"package-lock.json")==inputs.second}){"Project lock or manifest changed during resolution."}
        if(generated==inputs.second)return "Offline npm lock resolver returned equivalent existing text."
        reviewMode=null
        preview=listOf(Revision("package-lock.json",inputs.second,generated))
        return "Cache-only npm resolver returned an actual validated candidate package-lock.json. Review changes; no project file written yet. Rerun offline build/test after applying."
    }finally{withContext(NonCancellable+Dispatchers.IO){stage.deleteRecursively()}}
}
