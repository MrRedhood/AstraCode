package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety

internal data class ComparisonPatch(val text: String,val paths: Set<String>,val digest: String)
private val diffHeader=Regex("diff --git a/([A-Za-z0-9_./+-]{1,240}) b/([A-Za-z0-9_./+-]{1,240})")
private val compareCommit=Regex("[a-f0-9]{40}|[a-f0-9]{64}")
internal fun validateComparisonPatch(raw: String): ComparisonPatch {
    require(raw.length in 1..18000 && cleaned(raw)==raw && "[REDACTED" !in raw && '\u0000' !in raw && '\r' !in raw) {
        "Use a complete non-redacted text Git diff."
    }
    val text=raw.trimEnd('\n')+"\n"
    val lines=text.lines()
    val starts=lines.indices.filter { lines[it].startsWith("diff --git ") }
    require(starts.isNotEmpty() && starts.first()==0 && starts.size<=16) { "Only complete Git unified text diffs (up to 16 files) are supported." }
    val paths=linkedSetOf<String>()
    starts.forEachIndexed { i,start ->
        val match=diffHeader.matchEntire(lines[start]) ?: error("Unsupported diff path or quoted filename.")
        val path=match.groupValues[1]
        require(path==match.groupValues[2] && paths.add(path)) { "Rename/copy/duplicate paths are not supported." }
        WorkspaceSafety.validatePath(path)
        require(!isSigningMaterial(path) && path.split('/').none { it.equals(".git",true) || it.startsWith(".astracode",true) }) {
            "Protected repository or signing path in proposed patch."
        }
        val end=starts.getOrNull(i+1) ?: lines.size
        val block=lines.subList(start+1,end)
        val old=block.indexOfFirst { it.startsWith("--- ") }
        require(old>=0 && old+2<block.size && block[old+1].startsWith("+++ ") && block[old+2].startsWith("@@ ")) { "Missing unified text hunk." }
        require(block[old] in setOf("--- a/$path","--- /dev/null") && block[old+1] in setOf("+++ b/$path","+++ /dev/null") &&
            !(block[old]=="--- /dev/null" && block[old+1]=="+++ /dev/null")) { "Diff file headers do not match the reviewed path." }
        require(block.take(old).all { line ->
            line.matches(Regex("index [a-fA-F0-9]+\\.\\.[a-fA-F0-9]+(?: 100(?:644|755))?")) ||
                line in setOf("new file mode 100644","new file mode 100755","deleted file mode 100644","deleted file mode 100755")
        }) { "Binary, mode-change, rename and unsupported patch metadata are blocked." }
    }
    return ComparisonPatch(text,paths,contentId(text.toByteArray()))
}

internal data class LocalComparisonTestResult(val base: String,val baselineExit: Int,val left: String,val right: String)
internal fun comparisonTestScript(base: String,left: ComparisonPatch,right: ComparisonPatch,test: String): String {
    require(compareCommit.matches(base)) { "Use the full clean local HEAD commit hash." }
    require(test.length in 1..800 && test.isNotBlank() && cleaned(test)==test && '\u0000' !in test) { "Use a trusted non-secret bounded test command." }
    require(validateComparisonPatch(left.text)==left && validateComparisonPatch(right.text)==right)
    // Source patch text is quoted as data; Git's own safety checks and a validated index diff
    // protect the original repository path. The tests themselves are not an OS sandbox.
    val dollar='$'
    fun allowedPaths(patch:ComparisonPatch)=patch.paths.joinToString("|"){shellQuote(it)}
    val script = """
set -euo pipefail
expected=${shellQuote(base)}
test_command=${shellQuote(test)}
repo=${dollar}(git rev-parse --show-toplevel)
[ "${dollar}(git -C "${dollar}repo" rev-parse HEAD)" = "${dollar}expected" ] || exit 2
[ -z "${dollar}(git -C "${dollar}repo" status --porcelain --untracked-files=normal)" ] || exit 2
command -v timeout >/dev/null
scratch=${dollar}(mktemp -d)
tree="${dollar}scratch/worktree"
cleanup_tree() {
    if [ -e "${dollar}tree/.git" ]; then git -C "${dollar}repo" worktree remove --force "${dollar}tree" >/dev/null 2>&1 || return 1; fi
}
cleanup() {
    cleanup_tree || return 1
    rm -rf -- "${dollar}scratch"
}
trap 'cleanup || printf "ASTRA_COMPARE:CLEANUP_REQUIRED\n"' EXIT
trap 'exit 130' INT TERM
fresh() {
    git -c core.hooksPath=/dev/null -C "${dollar}repo" worktree add --detach "${dollar}tree" "${dollar}expected" >/dev/null 2>&1
}
test_tree() {
    code=0
    (cd "${dollar}tree" && timeout -k 5s 45s sh -c "${dollar}test_command") >/dev/null 2>&1 || code=${dollar}?
}
check_modes() {
    git -C "${dollar}tree" diff --cached --raw --no-renames | awk '
        /^:/ { a=substr(${dollar}1,2); b=${dollar}2; if(a!="000000" && a!="100644" && a!="100755") exit 1; if(b!="000000" && b!="100644" && b!="100755") exit 1 }'
}
fresh
test_tree
printf 'ASTRA_COMPARE:BASE:%s:%s\n' "${dollar}expected" "${dollar}code"
cleanup_tree
printf '%s' ${shellQuote(left.text)} > "${dollar}scratch/left.patch"
printf '%s' ${shellQuote(right.text)} > "${dollar}scratch/right.patch"
check_patch() {
    side="${dollar}1"
    fresh
    if ! git -C "${dollar}tree" apply --index --check "${dollar}scratch/${dollar}side.patch" >/dev/null 2>&1 ||
       ! git -C "${dollar}tree" apply --index "${dollar}scratch/${dollar}side.patch" >/dev/null 2>&1 ||
       ! check_modes; then
        printf 'ASTRA_COMPARE:PATCH:%s:REJECTED\n' "${dollar}side"
        cleanup_tree
        return
    fi
    git -C "${dollar}tree" diff --cached --name-only -z > "${dollar}scratch/paths"
    [ -s "${dollar}scratch/paths" ] || { printf 'ASTRA_COMPARE:PATCH:%s:REJECTED\n' "${dollar}side"; cleanup_tree; return; }
    while IFS= read -r -d '' path; do
        if [ "${dollar}side" = left ]; then
            case "${dollar}path" in
                ${allowedPaths(left)}) ;;
                *) printf 'ASTRA_COMPARE:PATCH:%s:REJECTED\n' "${dollar}side"; cleanup_tree; return ;;
            esac
        else
            case "${dollar}path" in
                ${allowedPaths(right)}) ;;
                *) printf 'ASTRA_COMPARE:PATCH:%s:REJECTED\n' "${dollar}side"; cleanup_tree; return ;;
            esac
        fi
    done < "${dollar}scratch/paths"
    test_tree
    printf 'ASTRA_COMPARE:PATCH:%s:%s\n' "${dollar}side" "${dollar}code"
    cleanup_tree
}
check_patch left
check_patch right
[ "${dollar}(git -C "${dollar}repo" rev-parse HEAD)" = "${dollar}expected" ] || exit 2
[ -z "${dollar}(git -C "${dollar}repo" status --porcelain --untracked-files=normal)" ] || exit 2
printf 'ASTRA_COMPARE:DONE\n'
""".trimIndent()
    require(script.length<=8192) { "Combined proposed patches exceed the private command limit; use smaller diffs." }
    return script
}

internal fun parseLocalComparisonTest(output: String, expected: String): LocalComparisonTestResult? {
    val markers=output.lineSequence().filter { it.startsWith("ASTRA_COMPARE:") }.toList()
    if(markers.size!=4 || markers.last()!="ASTRA_COMPARE:DONE")return null
    val baseline=Regex("ASTRA_COMPARE:BASE:([a-f0-9]{40}|[a-f0-9]{64}):([0-9]+)").matchEntire(markers[0]) ?: return null
    if(baseline.groupValues[1]!=expected)return null
    fun side(index:Int,name:String):String?=Regex("ASTRA_COMPARE:PATCH:$name:(REJECTED|[0-9]+)").matchEntire(markers[index])?.groupValues?.get(1)
    val left=side(1,"left")?:return null
    val right=side(2,"right")?:return null
    val baseCode=baseline.groupValues[2].toIntOrNull()?.takeIf { it in 0..255 }?:return null
    if(listOf(left,right).any { it!="REJECTED" && it.toIntOrNull()?.let { n->n !in 0..255 }!=false })return null
    return LocalComparisonTestResult(expected,baseCode,left,right)
}
