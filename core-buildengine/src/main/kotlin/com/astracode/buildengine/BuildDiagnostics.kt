package com.astracode.buildengine

import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile
import java.util.zip.CRC32
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.OpenOption
import java.nio.ByteBuffer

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
        """^(?:e|w):\s*(.+?\.(?:kts?|java)):\s*\((\d+),\s*(\d+)\):\s*(.*)$""",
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

    // AGP/AAPT2 wraps source locations with an outer severity and may include
    // an XML range. Capture only the beginning of the range for editor navigation.
    private val androidResourceDiagnostic = Regex(
        """^(?:(ERROR|WARNING):\s*)?(.+?\.xml):(\d+)(?::(\d+))?(?:-(\d+)(?::(\d+))?)?:\s*(?:(AAPT2?):\s*)?(error|warning):\s*(.*)$""",
        RegexOption.IGNORE_CASE,
    )

    // ManifestMerger2 formats locations as file.xml:line:column[-range] Error:
    // followed, when multiline, by an indented message. Unlike AAPT this
    // record has whitespace rather than a colon before the severity.
    private val manifestMergerDiagnostic = Regex(
        """^(.+?\.xml):(\d+)(?::(\d+))?(?:-(\d+)(?::(\d+))?)?[ \t]+(Error|Warning):[ \t]*(.*)$""",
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
        var pendingManifest: BuildDiagnostic? = null

        output.lineSequence().forEach { raw ->
            if (diagnostics.size >= MAX_DIAGNOSTICS) return diagnostics
            val uncolored = ansi.replace(raw.take(MAX_RAW_LINE_CHARS), "")
            val line = uncolored.trim()
            // Only the immediately following indented detail belongs to this
            // header; do not steal the next actual diagnostic or task status.
            pendingManifest?.let { header ->
                val detail = line.takeIf {
                    (uncolored.startsWith("\t") || uncolored.startsWith("    ")) && it.isNotBlank() &&
                        !it.startsWith("> Task") && !it.startsWith("* ") && !it.startsWith("FAILURE:") &&
                        listOf(manifestMergerDiagnostic, androidResourceDiagnostic, kotlinDiagnostic,
                            modernKotlinDiagnostic, javaDiagnostic, typeScriptDiagnostic).none { pattern -> pattern.matches(it) }
                }
                diagnostics += if (detail != null) header.copy(message = detail) else header
                pendingManifest = null
                if (detail != null) return@forEach
                if (diagnostics.size >= MAX_DIAGNOSTICS) return diagnostics
            }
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

            val manifestMatch = manifestMergerDiagnostic.matchEntire(line)
            if (manifestMatch != null) {
                val reported = manifestMatch.groupValues[1].trim().trim('"', '\'')
                if (':' in reported && !reported.startsWith("file:", ignoreCase = true)) return@forEach
                val path = resolveWorkspacePath(root, reported) ?: return@forEach
                // A merger may report dependency or generated manifests. Only
                // an actual saved workspace source manifest becomes an editor link.
                if (path.substringAfterLast('/') != "AndroidManifest.xml" ||
                    path.split('/').any { it == "build" || it.startsWith('.') }) return@forEach
                val source = File(root, path)
                if (!runCatching { source.isFile && source.canonicalFile == source.absoluteFile }.getOrDefault(false)) return@forEach
                val row = manifestMatch.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return@forEach
                val column = manifestMatch.groupValues[3].takeIf { it.isNotEmpty() }?.let {
                    it.toIntOrNull()?.takeIf { value -> value > 0 } ?: return@forEach
                }
                val rangeEnd = manifestMatch.groupValues[4].takeIf { it.isNotEmpty() }?.let {
                    it.toIntOrNull()?.takeIf { value -> value > 0 } ?: return@forEach
                }
                val endColumn = manifestMatch.groupValues[5].takeIf { it.isNotEmpty() }?.let {
                    it.toIntOrNull()?.takeIf { value -> value > 0 } ?: return@forEach
                }
                // SourcePosition renders a same-line column range with one
                // end number, or an absolute end row/column with two.
                if (rangeEnd != null) {
                    if (endColumn != null) {
                        if (rangeEnd < row || (rangeEnd == row && column != null && endColumn < column)) return@forEach
                    } else if (rangeEnd < (column ?: row)) return@forEach
                }
                val severity = if (manifestMatch.groupValues[6].equals("warning", true))
                    BuildDiagnosticSeverity.WARNING else BuildDiagnosticSeverity.ERROR
                val message = manifestMatch.groupValues[7].trim()
                val diagnostic = BuildDiagnostic(path, row, column, severity,
                    message.ifBlank { "Manifest merger " + severity.name.lowercase() + " (see build output)" },
                    raw.take(MAX_RAW_LINE_CHARS))
                if (message.isBlank()) pendingManifest = diagnostic else diagnostics += diagnostic
                return@forEach
            }

            val androidMatch = androidResourceDiagnostic.matchEntire(line)
            if (androidMatch != null && (androidMatch.groupValues[1].isNotEmpty() || androidMatch.groupValues[7].isNotEmpty())) {
                val reported = androidMatch.groupValues[2].trim().trim('"', '\'')
                if (':' in reported && !reported.startsWith("file:", ignoreCase = true)) return@forEach
                val path = resolveWorkspacePath(root, reported) ?: return@forEach
                // Merged-resource aliases (e.g. module-mergeDebugResources-1:/values/...) and
                // unlocated/stale paths are not editor source links. Keep their raw log visible.
                val source = File(root, path)
                if (!runCatching { source.isFile && source.canonicalFile == source.absoluteFile }.getOrDefault(false)) return@forEach
                val row = androidMatch.groupValues[3].toIntOrNull()?.takeIf { it > 0 } ?: return@forEach
                val column = androidMatch.groupValues[4].takeIf { it.isNotEmpty() }?.let {
                    it.toIntOrNull()?.takeIf { value -> value > 0 } ?: return@forEach
                }
                // Reject overflow/zero range components rather than inventing a location.
                if (androidMatch.groupValues.subList(5, 7).any { it.isNotEmpty() && (it.toIntOrNull() ?: 0) <= 0 }) return@forEach
                diagnostics += BuildDiagnostic(
                    path = path,
                    line = row,
                    column = column,
                    severity = if (androidMatch.groupValues[8].equals("warning", true))
                        BuildDiagnosticSeverity.WARNING else BuildDiagnosticSeverity.ERROR,
                    message = androidMatch.groupValues[9].trim(),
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
        pendingManifest?.let { if (diagnostics.size < MAX_DIAGNOSTICS) diagnostics += it }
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
    private val maximumTotalBytes: Long = 2L * 1024L * 1024L * 1024L,
    private val inspectionDirectory:File?=null,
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

    fun scan(buildOutputDirectory:File, include:(File)->Boolean={true}):List<BuildArtifact> =
        scanRoots(listOf(buildOutputDirectory),include)

    fun scanRoots(buildOutputDirectories:List<File>,include:(File)->Boolean={true}):List<BuildArtifact>{
        require(buildOutputDirectories.size in 1..16)
        var remainingHash=maximumTotalBytes
        var remainingProof=maximumTotalBytes
        val output=mutableListOf<BuildArtifact>()
        for(file in buildOutputDirectories.flatMap(::candidates).distinctBy{it.absolutePath}.sortedByDescending{it.lastModified()}.take(maximumFiles)){
            checkCancelled()
            if(!include(file))continue
            val stamp=BuildArtifactStamp(file.length(),file.lastModified())
            if(stamp.bytes !in 1..(remainingHash/2))continue
            remainingHash-=stamp.bytes*2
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
        val dir=inspectionDirectory?.let{exact(it)?.takeIf{d->d.isDirectory&&d.usableSpace>stamp.bytes+32L*1024*1024}?:return null}
        val copy=try{File.createTempFile("astra-artifact-proof-",".tmp",dir)}catch(_:java.io.IOException){return null}
        return try{
            val digest=sha256(file,stamp.bytes,copy)
            // ZIP parsing and CRC verification consume the exact copied bytes whose
            // digest is recorded, not a path that might change between operations.
            val validation=validateArchive(copy,kind,consume)
            if(exact(file)==null||!file.isFile||BuildArtifactStamp(file.length(),file.lastModified())!=stamp||
                sha256(file,stamp.bytes)!=digest)return null
            if(exact(file)==null||BuildArtifactStamp(file.length(),file.lastModified())!=stamp)return null
            BuildArtifact(file,kind,stamp.bytes,digest,validation==null,validation)
        }catch(cancel:java.util.concurrent.CancellationException){throw cancel}
        catch(interrupted:InterruptedException){throw interrupted}
        catch(_:java.io.IOException){null}
        finally{copy.delete()}
    }

    /** Strict bounded ZIP32 EOCD preflight BEFORE opening the native ZIP index. */
    private fun centralEntryCount(file:File):Int{
        val length=file.length()
        require(length>=22)
        val size=minOf(length,65557).toInt()
        val bytes=ByteArray(size)
        Files.newByteChannel(file.toPath(),setOf<OpenOption>(StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS)).use{channel->
            require(channel.size()==length)
            channel.position(length-size)
            val target=ByteBuffer.wrap(bytes)
            while(target.hasRemaining()){checkCancelled();require(channel.read(target)>0){"Truncated ZIP footer"}}
        }
        fun u16(i:Int)= (bytes[i].toInt() and 255) or ((bytes[i+1].toInt() and 255) shl 8)
        fun u32(i:Int)=u16(i).toLong() or (u16(i+2).toLong() shl 16)
        val i=(size-22 downTo 0).firstOrNull{u32(it)==0x06054b50L&&it+22+u16(it+20)==size}
            ?:error("Missing ZIP32 end-of-central-directory")
        val count=u16(i+10);val centralBytes=u32(i+12);val centralOffset=u32(i+16)
        require(u16(i+4)==0&&u16(i+6)==0&&u16(i+8)==count&&count in 1..MAX_ZIP_ENTRIES){"Unsupported split/large ZIP index"}
        require(centralBytes in 46L*count..16L*1024*1024&&centralOffset+centralBytes==length-size+i){"Archive central directory exceeds bounds"}
        return count
    }

    private fun validateArchive(file:File,kind:BuildArtifactKind,consume:(Long)->Unit):String?{
        if(kind==BuildArtifactKind.UNKNOWN)return "Unsupported artifact type"
        return try{
            val expected=centralEntryCount(file)
            ZipFile(file).use{zip->
                require(zip.size()==expected){"Invalid archive entry count"}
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

    private fun sha256(file:File,expected:Long,copy:File?=null):String{
        val digest=MessageDigest.getInstance("SHA-256")
        val output=copy?.outputStream()
        try{
            Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS).buffered().use{input->
                val buffer=ByteArray(64*1024)
                var observed=0L
                while(true){checkCancelled();val count=input.read(buffer);if(count<0)break
                    if(count.toLong()>expected-observed)throw java.io.IOException("Artifact changed during hashing")
                    observed+=count;digest.update(buffer,0,count);output?.write(buffer,0,count)
                }
                if(observed!=expected)throw java.io.IOException("Artifact changed during hashing")
            }
        }finally{output?.close()}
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
