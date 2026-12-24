package com.astracode.buildengine

import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.CRC32
import java.nio.file.Files
import java.nio.file.LinkOption

enum class BuildDiagnosticSeverity {
    ERROR,
    WARNING,
    INFO,
}

data class BuildDiagnostic(
    val path: String,
    val line: Int,
    val column: Int?,
    val severity: BuildDiagnosticSeverity,
    val message: String,
    val rawLine: String,
)

class BuildDiagnosticParser {
    private val kotlinDiagnostic = Regex(
        """^(?:e|w):\s*(.+?\.(?:kt|java)):\s*\((\d+),\s*(\d+)\):\s*(.*)$""",
        RegexOption.IGNORE_CASE,
    )
    private val modernKotlinDiagnostic = Regex(
        """^(?:e|w):\s*(.+?\.(?:kts?|java)):(\d+):(\d+):?\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )
    private val javaDiagnostic = Regex(
        """^(.+?\.(?:java|kts?|c|cc|cpp|cxx|h|hpp|dart|tsx?|jsx?|xml)):(\d+)(?::(\d+))?:\s*(error|warning):\s*(.*)$""",
        RegexOption.IGNORE_CASE,
    )

    private val typeScriptDiagnostic = Regex(
        """^(.+?\.(?:tsx?|jsx?))\((\d+),\s*(\d+)\):\s*(error|warning)\s+(TS\d+:.*)$""",
        RegexOption.IGNORE_CASE,
    )
    private val ansi = Regex("""\x1B\[[0-9;]*m""")

    fun parse(output: String, workspaceRoot: File): List<BuildDiagnostic> {
        val root = runCatching { workspaceRoot.canonicalFile }.getOrNull() ?: return emptyList()
        if (!root.isDirectory) return emptyList()
        val diagnostics = mutableListOf<BuildDiagnostic>()

        output.lineSequence().forEach { raw ->
            if (diagnostics.size >= MAX_DIAGNOSTICS) return diagnostics
            val line = ansi.replace(raw.take(MAX_RAW_LINE_CHARS), "").trim()
            val kotlinMatch = kotlinDiagnostic.matchEntire(line) ?: modernKotlinDiagnostic.matchEntire(line)
            if (kotlinMatch != null) {
                val path = resolveWorkspacePath(root, kotlinMatch.groupValues[1]) ?: return@forEach
                diagnostics += BuildDiagnostic(
                    path = path,
                    line = kotlinMatch.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return@forEach,
                    column = kotlinMatch.groupValues[3].toIntOrNull(),
                    severity = severityFromPrefix(line),
                    message = kotlinMatch.groupValues[4].trim(),
                    rawLine = raw.take(MAX_RAW_LINE_CHARS),
                )
                return@forEach
            }

            val javaMatch = javaDiagnostic.matchEntire(line) ?: typeScriptDiagnostic.matchEntire(line) ?: return@forEach
            val path = resolveWorkspacePath(root, javaMatch.groupValues[1]) ?: return@forEach
            diagnostics += BuildDiagnostic(
                path = path,
                line = javaMatch.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return@forEach,
                column = javaMatch.groupValues[3].toIntOrNull(),
                severity = if (javaMatch.groupValues[4].equals("warning", true)) {
                    BuildDiagnosticSeverity.WARNING
                } else {
                    BuildDiagnosticSeverity.ERROR
                },
                message = javaMatch.groupValues[5].trim(),
                rawLine = raw.take(MAX_RAW_LINE_CHARS),
            )
        }
        return diagnostics
    }

    private fun severityFromPrefix(raw: String): BuildDiagnosticSeverity =
        if (raw.trimStart().startsWith("w:", ignoreCase = true)) {
            BuildDiagnosticSeverity.WARNING
        } else {
            BuildDiagnosticSeverity.ERROR
        }

    private fun resolveWorkspacePath(root: File, reportedPath: String): String? {
        val normalized = reportedPath.trim().trim('"', '\'')
        val file = runCatching {
            if (normalized.startsWith("file:", ignoreCase = true)) {
                File(URI(normalized))
            } else {
                File(normalized)
            }
        }.getOrElse { return null }

        val canonical = runCatching {
            (if (file.isAbsolute) file else File(root, normalized)).canonicalFile
        }.getOrElse { return null }
        if (!canonical.toPath().normalize().startsWith(root.toPath().normalize())) return null
        return root.toPath().relativize(canonical.toPath()).toString().replace(File.separatorChar, '/')
    }

    private companion object {
        const val MAX_DIAGNOSTICS = 2_000
        const val MAX_RAW_LINE_CHARS = 2_000
    }
}

enum class BuildArtifactKind {
    APK,
    AAB,
    JAR,
    AAR,
    ZIP,
    UNKNOWN,
}

data class BuildArtifact(
    val file: File,
    val kind: BuildArtifactKind,
    val sizeBytes: Long,
    val sha256: String,
    val valid: Boolean,
    val validationMessage: String?,
)

/**
 * Finds likely build outputs and performs structural checks. A passing archive
 * check does not prove that an APK/AAB is signed, installable, or Play-ready.
 */
data class BuildArtifactStamp(val bytes:Long,val modifiedMillis:Long)

/** Bounded no-follow local output evidence. This proves ZIP integrity and required
 * entries, not an Android package signature or installability. */
class BuildArtifactScanner(
    private val maximumFiles: Int = 2_000,
    private val maximumArtifactBytes: Long = 1024L * 1024L * 1024L,
    private val maximumTotalBytes: Long = 1024L * 1024L * 1024L,
    private val checkCancelled: () -> Unit = {
        if(Thread.currentThread().isInterrupted)throw InterruptedException("Artifact scan cancelled")
    },
) {
    init {
        require(maximumFiles in 1..20_000)
        require(maximumArtifactBytes in 1..(4L * 1024L * 1024L * 1024L))
        require(maximumTotalBytes in 1..(4L * 1024L * 1024L * 1024L))
    }

    private fun exact(file:File):File? {
        val absolute=file.toPath().toAbsolutePath().normalize().toFile()
        val canonical=runCatching{file.canonicalFile}.getOrNull()?:return null
        return absolute.takeIf{it==canonical&&!Files.isSymbolicLink(it.toPath())}
    }

    private fun candidates(buildOutputDirectory:File):List<File>{
        val root=exact(buildOutputDirectory)?.takeIf{it.isDirectory}?:return emptyList()
        val found=mutableListOf<File>()
        val pending=ArrayDeque<File>();pending.add(root)
        var visited=0
        while(pending.isNotEmpty()&&found.size<maximumFiles&&visited<maximumFiles*10){
            checkCancelled()
            val directory=exact(pending.removeLast())?:continue
            if(!directory.toPath().startsWith(root.toPath())||!directory.isDirectory)continue
            try { Files.newDirectoryStream(directory.toPath()).use{entries->
                for(path in entries){
                    checkCancelled()
                    if(++visited>maximumFiles*10)break
                    val entry=exact(path.toFile())?:continue
                    if(!entry.toPath().startsWith(root.toPath()))continue
                    when{
                        entry.isDirectory&&!entry.isHidden->pending.add(entry)
                        entry.isFile&&entry.length() in 1..maximumArtifactBytes&&artifactKind(entry)!=BuildArtifactKind.UNKNOWN->found+=entry
                    }
                    if(found.size>=maximumFiles)break
                }
            }} catch(_:java.io.IOException){continue} catch(_:java.nio.file.DirectoryIteratorException){continue}
        }
        return found.distinctBy{it.absolutePath}.sortedByDescending{it.lastModified()}
    }

    fun snapshot(buildOutputDirectory:File):Map<String,BuildArtifactStamp> =
        candidates(buildOutputDirectory).associate{it.absolutePath to BuildArtifactStamp(it.length(),it.lastModified())}

    fun scan(buildOutputDirectory:File, include:(File)->Boolean={true}):List<BuildArtifact>{
        var remainingHash=maximumTotalBytes
        var remainingProof=maximumTotalBytes
        val output=mutableListOf<BuildArtifact>()
        for(file in candidates(buildOutputDirectory)){
            checkCancelled()
            if(!include(file))continue
            val stamp=BuildArtifactStamp(file.length(),file.lastModified())
            if(stamp.bytes !in 1..remainingHash)continue
            remainingHash-=stamp.bytes
            val artifact=inspect(file,stamp){count->
                require(count in 0..remainingProof){"Combined archive integrity verification exceeds limit"}
                remainingProof-=count
            }
            if(artifact!=null)output+=artifact
        }
        return output.sortedByDescending{it.file.lastModified()}
    }

    private fun inspect(file:File,stamp:BuildArtifactStamp,consume:(Long)->Unit):BuildArtifact?{
        if(exact(file)==null||!file.isFile)return null
        val kind=artifactKind(file)
        val validation=validateArchive(file,kind,consume)
        val digest=try{sha256(file,stamp.bytes)}catch(cancel:java.util.concurrent.CancellationException){throw cancel}
            catch(interrupted:InterruptedException){throw interrupted}catch(_:java.io.IOException){return null}
        if(exact(file)==null||!file.isFile||BuildArtifactStamp(file.length(),file.lastModified())!=stamp)return null
        return BuildArtifact(file,kind,stamp.bytes,digest,validation==null,validation)
    }

    private fun validateArchive(file:File,kind:BuildArtifactKind,consume:(Long)->Unit):String?{
        if(kind==BuildArtifactKind.UNKNOWN)return "Unsupported artifact type"
        return try{
            ZipFile(file).use{zip->
                require(zip.size() in 1..MAX_ZIP_ENTRIES){"Invalid archive entry count"}
                val names=HashSet<String>()
                var hasManifest=false;var hasBundleManifest=false;var hasBundleConfig=false;var hasJarContent=false;var hasClassesJar=false
                var inflated=0L
                val buffer=ByteArray(64*1024)
                val entries=zip.entries()
                while(entries.hasMoreElements()){
                    checkCancelled()
                    val entry=entries.nextElement()
                    require(names.add(entry.name)&&entry.name.length in 1..1024&&!entry.name.startsWith("/")&&
                        '\\' !in entry.name&&'\u0000' !in entry.name&&entry.name.split('/').none{it==".."}){"Unsafe or duplicate archive entry"}
                    require(entry.size in 0L..(MAX_INFLATED-inflated)&&entry.crc in 0L..0xffffffffL){"Invalid archive size or CRC metadata"}
                    val crc=CRC32()
                    var count=0L
                    zip.getInputStream(entry).use{input->
                        while(true){
                            checkCancelled()
                            val n=input.read(buffer);if(n<0)break
                            require(n>0&&n.toLong()<=entry.size-count&&n.toLong()<=MAX_INFLATED-inflated){"Archive exceeds verification bounds"}
                            consume(n.toLong());count+=n;inflated+=n;crc.update(buffer,0,n)
                        }
                    }
                    require(count==entry.size&&crc.value==entry.crc){"Archive entry failed ZIP integrity verification"}
                    if(entry.isDirectory||entry.size==0L)continue
                    when(entry.name){
                        "AndroidManifest.xml"->hasManifest=true
                        "base/manifest/AndroidManifest.xml"->hasBundleManifest=true
                        "BundleConfig.pb"->hasBundleConfig=true
                        "META-INF/MANIFEST.MF"->hasJarContent=true
                        "classes.jar"->hasClassesJar=true
                    }
                    if(entry.name.endsWith(".class"))hasJarContent=true
                }
                when(kind){
                    BuildArtifactKind.APK->if(!hasManifest)"APK is missing AndroidManifest.xml" else null
                    BuildArtifactKind.AAB->if(!hasBundleConfig||!hasBundleManifest)"AAB is missing BundleConfig.pb or the base Android manifest" else null
                    BuildArtifactKind.JAR->if(!hasJarContent)"JAR has no manifest or class entries" else null
                    BuildArtifactKind.AAR->if(!hasClassesJar)"AAR is missing classes.jar" else null
                    BuildArtifactKind.ZIP->null
                    BuildArtifactKind.UNKNOWN->"Unsupported artifact type"
                }
            }
        }catch(cancel:java.util.concurrent.CancellationException){throw cancel}
        catch(interrupted:InterruptedException){throw interrupted}
        catch(error:Exception){"Artifact failed bounded ZIP verification: "+(error.message?:"invalid archive").take(300)}
    }

    private fun sha256(file:File,expected:Long):String{
        val digest=MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS).buffered().use{input->
            val buffer=ByteArray(64*1024)
            var observed=0L
            while(true){checkCancelled();val count=input.read(buffer);if(count<0)break
                if(count.toLong()>expected-observed)throw java.io.IOException("Artifact changed during hashing")
                observed+=count;digest.update(buffer,0,count)
            }
            if(observed!=expected)throw java.io.IOException("Artifact changed during hashing")
        }
        return digest.digest().joinToString(""){"%02x".format(it)}
    }

    private fun artifactKind(file:File):BuildArtifactKind=when(file.extension.lowercase()){
        "apk"->BuildArtifactKind.APK;"aab"->BuildArtifactKind.AAB;"jar"->BuildArtifactKind.JAR
        "aar"->BuildArtifactKind.AAR;"zip"->BuildArtifactKind.ZIP;else->BuildArtifactKind.UNKNOWN
    }

    private companion object{
        const val MAX_ZIP_ENTRIES=20_000
        const val MAX_INFLATED=512L*1024L*1024L
    }
}
