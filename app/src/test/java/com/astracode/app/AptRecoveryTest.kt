package com.astracode.app

import com.astracode.terminal.TerminalCommandRunner
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class AptRecoveryTest{
    private fun fixture(rows:String,audit:String="",block:(TerminalCommandRunner)->Unit){
        val root=Files.createTempDirectory("astra-apt-recovery").toFile().canonicalFile
        try{
            val prefix=File(root,"prefix")
            val bin=File(prefix,"bin").apply{mkdirs()}
            val d='$'
            File(bin,"dpkg-query").apply{
                writeText("""#!/bin/bash
if [ "$d#" = 2 ]; then
    printf '%s\n' "$d{TEST_DPKG_ROWS}"
elif [ "$d{3}" = git ]; then
    printf 'install ok installed'
else
    exit 1
fi
""")
                check(setExecutable(true))
            }
            File(bin,"dpkg").apply{
                writeText("""#!/bin/bash
test "$d{1}" = --audit || exit 19
printf '%s' "$d{TEST_DPKG_AUDIT}"
""")
                check(setExecutable(true))
            }
            block(TerminalCommandRunner(root,shellOverride="/bin/bash",shellEnvironment=mapOf(
                "PREFIX" to prefix.path,"TEST_DPKG_ROWS" to rows,"TEST_DPKG_AUDIT" to audit)))
        }finally{root.deleteRecursively()}
    }
    private val bootstrap="""
_astra_bootstrap(){ return 0; }
_astra_activate(){ return 0; }
_astra_apt(){ printf 'ACQUISITION:%s\n' "$1" >&2; }
""".trimIndent()+"\n"

    @Test fun actualPendingDatabaseGuardStopsBeforeAnyAcquisition(){
        for(rows in listOf("install ok unpacked","install ok half-configured","install reinstreq installed",
            "install ok triggers-pending","unrecognized package state")){
            fixture(rows){runner->
                val observed=runner.execute(bootstrap+aptToolDownloadScript(listOf("git")))
                assertEquals(aptRecoveryExit,observed.exitCode)
                assertTrue(observed.standardError.contains(aptRecoveryMarker))
                assertFalse(observed.standardError.contains("ACQUISITION:"))
                val cached=runner.execute(bootstrap+aptToolInstallScript(listOf("git")))
                assertEquals(aptRecoveryExit,cached.exitCode)
            }
        }
        fixture("install ok installed\ndeinstall ok config-files"){runner->
            val observed=runner.execute(bootstrap+aptToolDownloadScript(listOf("git")))
            assertTrue(observed.standardError,observed.succeeded)
            assertTrue(observed.standardError.contains("ACQUISITION:update"))
            assertTrue(observed.standardError.contains("ACQUISITION:install"))
        }
    }

    @Test fun inspectionExecutesOnlyLocalDpkgQueriesAndDoesNotClaimCompilerSuccess(){
        val packages=listOf("git","openssh")
        fixture("install ok unpacked","pending configuration fixture"){runner->
            val observed=runner.execute(aptToolInspectionScript(packages))
            val report=requireNotNull(parseAptInstallationInspection(packages,observed))
            assertTrue(report.pending)
            assertTrue(report.auditFindings)
            assertEquals(setOf("git"),report.installed)
            assertTrue(report.message.contains("pending configuration fixture"))
            assertTrue(report.message.contains("not a compiler test"))
            assertNull(parseAptInstallationInspection(packages,observed.copy(standardOutput=observed.standardOutput+"ASTRA_APT_PENDING:no\n")))
        }
        fixture("install ok installed\ndeinstall ok config-files"){runner->
            val observed=runner.execute(aptToolInspectionScript(packages))
            val report=requireNotNull(parseAptInstallationInspection(packages,observed))
            assertFalse(report.pending)
            assertFalse(report.auditFindings)
            assertEquals(setOf("git"),report.installed)
            assertTrue(report.message.contains("earlier installation result is still unverified"))
            assertFalse(aptToolInspectionScript(packages).contains("_astra_apt"))
            assertFalse(aptToolInspectionScript(packages).contains("--configure"))
        }
    }

    @Test fun transferGenerationsDifferEvenForTheSameRequestedPackage(){
        val spec=ToolTransferSpec.apt(listOf("git"))
        val paused=ToolTransferState(spec,ToolTransferPhase.PAUSED,10,resumeAllowed=true)
        val resumed=ToolTransferState(spec,ToolTransferPhase.DOWNLOADING,10,startedAt=1)
        assertNotEquals(paused.operationId,resumed.operationId)
        assertEquals(paused.operationId,paused.copy(message="Review").operationId)
    }
}
