package com.astracode.app

import com.astracode.connectors.AiSecretRedactor
import com.astracode.terminal.TerminalCommandResult

internal const val aptRecoveryExit=82
internal const val aptRecoveryMarker="ASTRA_APT_RECOVERY_REQUIRED"

/** Detect actual unfinished or unreadable dpkg package state, not every advisory
 * audit warning. The native package manager still owns locking and transactions. */
private fun aptPendingStatusFunction():String{
    val d='$'
    return """
_astra_db_pending() {
    local rows row
    rows=${d}("${d}PREFIX/bin/dpkg-query" -W -f='${d}{Status}\n') || return 2
    [[ -n ${d}rows ]] || return 2
    while IFS= read -r row; do
        case "${d}row" in
            *' reinstreq '*|*' half-installed'|*' unpacked'|*' half-configured'|*' triggers-awaited'|*' triggers-pending') return 1 ;;
            *' ok installed'|*' ok config-files'|*' ok not-installed') ;;
            *) return 2 ;;
        esac
    done <<< "${d}rows"
    return 0
}
""".trimIndent()+"\n"
}

/** Run before acquiring signed indices/archives, and again before cached install.
 * A read-only check cannot authorize repairing an interrupted global package db. */
internal fun aptDatabaseGuardScript():String=aptPendingStatusFunction()+"""
if ! _astra_db_pending; then
    printf '%s\n' '$aptRecoveryMarker' >&2
    printf '%s\n' 'Package database has pending or unreadable configuration. Inspect it before retrying native installation.' >&2
    exit $aptRecoveryExit
fi
""".trimIndent()+"\n"

internal fun aptToolInspectionScript(packages:List<String>):String{
    val spec=ToolTransferSpec.apt(packages)
    val d='$'
    // The Bash runtime activates an already installed direct prefix. Never
    // bootstrap/download/repair during an explicitly local inspection.
    val head="""set -eo pipefail
export LC_ALL=C
test -x "${d}PREFIX/bin/dpkg-query"
test -x "${d}PREFIX/bin/dpkg"
"""+aptPendingStatusFunction()+"""
if _astra_db_pending; then
    printf 'ASTRA_APT_PENDING:no\n'
else
    status=${d}?
    test "${d}status" = 1 || exit 1
    printf 'ASTRA_APT_PENDING:yes\n'
fi
audit=${d}("${d}PREFIX/bin/dpkg" --audit 2>&1) || { printf '%s\n' "${d}audit" >&2; exit 1; }
if [[ -n ${d}audit ]]; then
    printf 'ASTRA_APT_AUDIT:findings\n'
    printf '%s\n' "${d}audit" >&2
else
    printf 'ASTRA_APT_AUDIT:clean\n'
fi
"""
    return head+spec.packages.joinToString("\n"){name->
        """status=${d}("${d}PREFIX/bin/dpkg-query" -W -f='${d}{Status}' '$name' 2>/dev/null || true)
case "${d}status" in
    *' ok installed') printf 'ASTRA_APT_PACKAGE:$name:installed\n' ;;
    *) printf 'ASTRA_APT_PACKAGE:$name:not-confirmed\n' ;;
esac"""
    }+"\n"
}

internal data class AptInstallationInspection(val pending:Boolean,val auditFindings:Boolean,val installed:Set<String>,
    val requested:List<String>,val detail:String){
    val message:String get()=buildString{
        appendLine("Requested package metadata: ${installed.size}/${requested.size} recorded installed. This is not a compiler test.")
        if(pending)appendLine("Pending package configuration remains. Review dpkg --audit in Terminal. If you choose to repair an interrupted transaction, dpkg --configure -a runs existing package scripts; review before running, then inspect again.")
        else appendLine("No pending package configuration reported. The earlier installation result is still unverified; retry a reviewed installation or probe the installed tool.")
        appendLine(if(auditFindings)"dpkg audit returned findings:" else "dpkg audit reported no findings.")
        if(auditFindings&&detail.isNotBlank())append(detail)
    }.trim().take(1600)
}

internal fun parseAptInstallationInspection(packages:List<String>,result:TerminalCommandResult):AptInstallationInspection?=runCatching{
    val spec=ToolTransferSpec.apt(packages)
    require(result.succeeded&&!result.outputTruncated)
    val lines=result.standardOutput.lineSequence().filter{it.isNotBlank()}.toList()
    require(lines.size==spec.packages.size+2)
    val pending=when(lines[0]){"ASTRA_APT_PENDING:yes"->true;"ASTRA_APT_PENDING:no"->false;else->error("No pending-state receipt")}
    val audit=when(lines[1]){"ASTRA_APT_AUDIT:findings"->true;"ASTRA_APT_AUDIT:clean"->false;else->error("No audit receipt")}
    val installed=spec.packages.mapIndexedNotNull{index,name->
        when(lines[index+2]){
            "ASTRA_APT_PACKAGE:$name:installed"->name
            "ASTRA_APT_PACKAGE:$name:not-confirmed"->null
            else->error("Mismatched package receipt")
        }
    }.toSet()
    val detail=AiSecretRedactor.redact(result.standardError.takeLast(1100)).content
        .filterNot{it.isISOControl()&&it!='\n'&&it!='\t'}.trim()
    AptInstallationInspection(pending,audit,installed,spec.packages,detail)
}.getOrNull()

internal class AptRecoveryRequiredException(message:String):IllegalStateException(message)
