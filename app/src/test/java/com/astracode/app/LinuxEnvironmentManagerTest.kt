package com.astracode.app
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class LinuxEnvironmentManagerTest{
    @Test fun dialectAliasesAndSnapshotRestoreAreScoped(){
        val alias=workspaceLinuxAlias("workspace-a")
        assertNotEquals(alias,workspaceLinuxAlias("workspace-b"))
        assertEquals(LinuxEnvironmentDialect.MODERN,linuxDialect(" -n, --name NAME\n--override-alias old"))
        assertEquals(LinuxEnvironmentDialect.LEGACY,linuxDialect("--override-alias NAME"))
        assertNull(linuxDialect("unsupported"))
        assertTrue(linuxInstallCommand(alias,LinuxEnvironmentDialect.MODERN).contains("debian:bookworm"))
        assertTrue(linuxInstallCommand(alias,LinuxEnvironmentDialect.LEGACY).contains("--override-alias"))
        assertTrue(linuxProjectCommand(alias,"pwd",false).contains("--isolated"))
        assertFalse(linuxProjectCommand(alias,"pwd",false).contains("--bind"))
        assertTrue(linuxProjectCommand(alias,"pwd",true).contains("/workspace"))
        val id="a".repeat(32);val hash="b".repeat(64)
        val snapshot=parseLinuxSnapshot("ASTRA_SNAPSHOT:"+hash+":123",id,alias,"aarch64")
        assertEquals(snapshot,LinuxEnvironmentSnapshot.decode(snapshot.encode()))
        val restore=linuxRestoreCommand(snapshot,alias+"-12345678")
        assertTrue(restore.contains(hash));assertTrue(restore.contains("aarch64"))
        assertTrue(restore.contains("proot-distro install --name"))
        assertFalse(restore.contains("proot-distro restore"))
        assertTrue(runCatching{linuxRestoreCommand(snapshot,alias)}.isFailure)
        assertTrue(runCatching{linuxInstallCommand("../bad",LinuxEnvironmentDialect.MODERN)}.isFailure)
    }
    @Test fun snapshotPublicationCannotOverwriteExistingArchive(){
        val root=Files.createTempDirectory("astra-linux-snapshot-publication").toFile()
        try{
            val id="a".repeat(32)
            val destination=File(root,id+".oci.tar.gz").apply{writeText("existing")}
            val tmp=File(root,"candidate").apply{mkdir()}
            val source=File(tmp,"backup.oci.tar.gz").apply{writeText("new")}
            val lines=linuxSnapshotCommand(workspaceLinuxAlias("workspace"),id).lines()
            val start=lines.indexOfFirst{it.startsWith("mv -T -n --")}
            val script="set -eu\n"+lines.subList(start,start+3).joinToString("\n")
            val p=ProcessBuilder("bash","-c",script).apply{
                environment()["tmp"]=tmp.path
                environment()["root"]=root.path
            }.start()
            assertTrue(p.waitFor(10,TimeUnit.SECONDS));assertNotEquals(0,p.exitValue())
            assertEquals("existing",destination.readText())
            assertEquals("new",source.readText())
        }finally{root.deleteRecursively()}
    }
    @Test fun generatedScriptsHaveValidShellSyntax(){
        val alias=workspaceLinuxAlias("workspace")
        val snapshot=LinuxEnvironmentSnapshot("a".repeat(32),alias,"aarch64","b".repeat(64),50)
        listOf(linuxInstallCommand(alias,LinuxEnvironmentDialect.MODERN),linuxProjectCommand(alias,"echo test",true),
            linuxSnapshotCommand(alias,snapshot.id),linuxRestoreCommand(snapshot,alias+"-12345678")).forEach{script->
            val process=ProcessBuilder("bash","-n").redirectErrorStream(true).start()
            process.outputStream.use{it.write(script.toByteArray())}
            val output=process.inputStream.bufferedReader().readText()
            assertEquals(output,0,process.waitFor())
        }
    }
}
