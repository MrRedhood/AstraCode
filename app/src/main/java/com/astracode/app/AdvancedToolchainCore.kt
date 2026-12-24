package com.astracode.app

import android.net.Uri
import com.astracode.connectors.AstraOfflineNetwork
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest

private val advancedNpmName=Regex("(?:@[A-Za-z0-9_.-]{1,80}/)?[A-Za-z0-9_.-]{1,100}")
private fun npmDependencyLocation(path:String,name:String,known:Set<String>):String?{
    require(advancedNpmName.matches(name))
    var current=path
    repeat(20){
        val next=(if(current.isEmpty())"" else current+"/")+"node_modules/"+name
        if(next in known)return next
        if(current.isEmpty())return null
        current=current.substringBeforeLast("/node_modules/","")
    }
    return null
}
internal data class AdvancedDependencyNode(val location:String,val name:String,val version:String,val direct:Boolean)
internal data class AdvancedDependencyEdge(val from:String,val to:String?,val name:String,val constraint:String,val optional:Boolean)
internal data class AdvancedDependencyGraph(val nodes:List<AdvancedDependencyNode>,val edges:List<AdvancedDependencyEdge>)
/** npm lockfile v2/v3 standard registry packages. No script execution, links or guessed transitive resolution. */
internal fun advancedNpmGraph(raw:String):AdvancedDependencyGraph{
    require(raw.length<=524288)
    val root=JSONObject(raw)
    require(root.optInt("lockfileVersion") in 2..3){"npm package-lock v2 or v3 JSON required."}
    val packages=root.getJSONObject("packages")
    require(packages.has("")&&packages.length() in 1..350){"Lockfile package count outside supported bounds."}
    val known=packages.keys().asSequence().toSet()
    val pattern=Regex("(node_modules/(?:@[A-Za-z0-9_.-]{1,80}/)?[A-Za-z0-9_.-]{1,100})(/node_modules/(?:@[A-Za-z0-9_.-]{1,80}/)?[A-Za-z0-9_.-]{1,100}){0,16}")
    require(known.all{it==""||it.length<=500&&pattern.matches(it)}){"Workspace links or non-standard package paths are not supported."}
    val edges=mutableListOf<AdvancedDependencyEdge>()
    for(path in known.sorted()){
        val item=packages.getJSONObject(path)
        require(!item.optBoolean("link")){"Linked packages are not supported."}
        val maps=listOf("dependencies","optionalDependencies","peerDependencies")+(if(path.isEmpty())listOf("devDependencies")else emptyList())
        val constraints=linkedMapOf<String,Pair<String,Boolean>>()
        for(key in maps){
            val deps=item.optJSONObject(key)?:continue
            for(name in deps.keys().asSequence()){
                require(advancedNpmName.matches(name))
                val constraint=deps.getString(name)
                require(constraint.length in 1..200&&cleaned(constraint)==constraint&&constraint.none{it.isISOControl()})
                constraints[name]=constraint to (key=="optionalDependencies"||key=="peerDependencies")
            }
        }
        for((name,pair) in constraints){
            require(edges.size<1200){"Dependency edge count exceeds limit."}
            // npm peer dependencies resolve from the package's parent, not an owned child. The
            // lockfile can encode optional/peer edges; unresolved/absent entries stay visible.
            val peer=item.optJSONObject("peerDependencies")?.has(name)==true&&
                item.optJSONObject("dependencies")?.has(name)!=true&&item.optJSONObject("optionalDependencies")?.has(name)!=true
            val from=if(peer&&path.isNotEmpty())path.substringBeforeLast("/node_modules/","")else path
            edges+=AdvancedDependencyEdge(path,npmDependencyLocation(from,name,known),name,pair.first,pair.second)
        }
    }
    val direct=edges.filter{it.from==""}.mapNotNull{it.to}.toSet()
    val nodes=known.filter{it.isNotEmpty()}.sorted().map{path->
        val item=packages.getJSONObject(path)
        val name=path.substringAfterLast("node_modules/")
        val version=item.optString("version")
        require(version.matches(Regex("[0-9A-Za-z.+_~-]{1,100}"))){"Unsupported non-registry package version."}
        AdvancedDependencyNode(path,name,version,path in direct)
    }
    return AdvancedDependencyGraph(nodes,edges)
}

internal fun advancedAptInspect(name:String):String{
    require(ToolTransferSpec.validPackage(name))
    return "set -eu\nexport LC_ALL=C\ncommand -v apt-cache >/dev/null\n"+
        "printf 'Local APT policy (no refresh)\\n'\napt-cache policy "+shellQuote(name)+"\n"+
        "printf '\\nInstalled metadata if present:\\n'\ndpkg-query -W -f='\${Version} \${Status}\\n' "+shellQuote(name)+" 2>/dev/null || true"
}
internal fun advancedAptCompare(left:String,right:String):String{
    val version=Regex("[0-9A-Za-z.+:~_-]{1,100}")
    require(version.matches(left)&&version.matches(right)&&!left.startsWith('-')&&!right.startsWith('-'))
    val a=shellQuote(left);val b=shellQuote(right)
    return "set -eu\nexport LC_ALL=C\ncommand -v dpkg >/dev/null\n"+
        "dpkg --validate-version "+a+" && dpkg --validate-version "+b+"\n"+
        "if dpkg --compare-versions "+a+" lt "+b+"; then echo 'ASTRA_VERSION_ORDER:older'; "+
        "elif dpkg --compare-versions "+a+" gt "+b+"; then echo 'ASTRA_VERSION_ORDER:newer'; "+
        "elif dpkg --compare-versions "+a+" eq "+b+"; then echo 'ASTRA_VERSION_ORDER:equal'; else exit 1; fi"
}
internal fun advancedArchiveDigest(stream:InputStream,maximum:Long=384L*1024*1024):Pair<Long,String>{
    require(maximum in 1L..384L*1024*1024)
    val digest=MessageDigest.getInstance("SHA-256");val bytes=ByteArray(65536);var total=0L
    while(true){if(Thread.currentThread().isInterrupted)throw InterruptedException("Archive verification cancelled.")
        val count=stream.read(bytes);if(count<0)break
        total+=count;require(total<=maximum){"Archive exceeds bounded size."}
        digest.update(bytes,0,count)
    }
    require(total>0){"Empty archive."}
    return total to digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
}
/** Publish only independently pinned bytes without replacing an existing SDK cache file. */
internal fun advancedImportPinnedSdk(home:File,component:PocketSdkComponent,staged:File):File{
    require(component in pocketSdkComponents&&staged.isFile&&!Files.isSymbolicLink(staged.toPath())&&staged.canonicalFile==staged.absoluteFile)
    require(staged.inputStream().use{advancedArchiveDigest(it).second}==component.sha){"Pinned SDK archive SHA-256 mismatch."}
    val cache=pocketPrivateDirectory(home,".cache/astra-sdk",true)
    val destination=File(cache,component.archiveName)
    require(!Files.isSymbolicLink(destination.toPath())&&destination.canonicalFile==destination.absoluteFile)
    if(destination.exists()){
        require(destination.isFile&&destination.inputStream().use{advancedArchiveDigest(it).second}==component.sha){"Existing cached file differs; not overwritten."}
        return destination
    }
    val temp=Files.createTempFile(cache.toPath(),"import-",".zip").toFile()
    try{
        staged.inputStream().use{copyPocketToolArchive(it,temp)}
        require(temp.inputStream().use{advancedArchiveDigest(it).second}==component.sha){"Staged SDK archive changed."}
        require(!destination.exists()&&!Files.isSymbolicLink(destination.toPath()))
        Files.move(temp.toPath(),destination.toPath())
        return destination
    }finally{temp.delete()}
}
internal fun advancedGradleVersionProbe(distribution:PocketGradleDistribution):String{
    require(distribution.version.matches(Regex("[0-9]+(?:\\.[0-9]+){1,2}")))
    val binary=File(distribution.home,"bin/gradle")
    require(binary.isFile&&binary.canonicalFile==binary.absoluteFile)
    return "set -eu\n"+shellQuote(binary.absolutePath)+" --offline --no-daemon --version"
}
internal fun advancedObservedGradle(raw:String,version:String):Boolean=
    raw.lineSequence().filter{it.trim().startsWith("Gradle ")}.map{it.trim().removePrefix("Gradle ")}.toList().singleOrNull()==version
internal fun advancedCompatibilityProbe(requirements:RuntimeRequirements)=
    runtimeVersionProbe(requirements).replace("java javac node npm python flutter dart","java javac node npm python dart")

/** Android's picker can present cloud and third-party documents as content URIs. Only
 * known built-in local authorities are allowed through strict offline mode; the lease
 * for all other providers spans the actual stream read and closes on error/cancel.
 */
internal suspend fun <T> guardedDevelopmentArchiveRead(uri:Uri,read:suspend ()->T):T{
    require(uri.scheme=="content"){"Use an Android document selected through the system picker."}
    return if(localDevelopmentDocumentAuthority(uri.authority))read()
    else AstraOfflineNetwork.beginExternal().use{read()}
}
