package com.astracode.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineScope

internal fun regressionBisectScript(good:String,bad:String,test:String): String {
    val hash = Regex("[a-fA-F0-9]{40}|[a-fA-F0-9]{64}")
    require(hash.matches(good) && hash.matches(bad) && good != bad) { "Use two distinct full commit hashes." }
    require(test.isNotBlank() && test.length <= 1600 && cleaned(test) == test && '\u0000' !in test) { "Use a bounded test command without credentials." }
    return """
set -eu
good=${shellQuote(good)}
bad=${shellQuote(bad)}
test_command=${shellQuote(test)}
repo=${'$'}(git rev-parse --show-toplevel)
git -C "${'$'}repo" cat-file -e "${'$'}good^{commit}"
git -C "${'$'}repo" cat-file -e "${'$'}bad^{commit}"
good=${'$'}(git -C "${'$'}repo" rev-parse "${'$'}good^{commit}")
bad=${'$'}(git -C "${'$'}repo" rev-parse "${'$'}bad^{commit}")
command -v timeout >/dev/null
# Restrict to at most 32 first-parent transitions. Do not bisect side branches.
mapfile -t chain < <(git -C "${'$'}repo" rev-list --first-parent --max-count=33 "${'$'}bad")
limit=-1
for i in "${'$'}{!chain[@]}"; do
  if [ "${'$'}{chain[i]}" = "${'$'}good" ]; then limit=${'$'}i; break; fi
done
if [ "${'$'}limit" -lt 1 ]; then printf 'ASTRA_BISECT:INDETERMINATE:good not on bounded first-parent path\n'; exit 2; fi
scratch=${'$'}(mktemp -d)
tree="${'$'}scratch/worktree"
cleanup() {
    if [ -e "${'$'}tree/.git" ]; then git -C "${'$'}repo" worktree remove --force "${'$'}tree" >/dev/null 2>&1 || return 1; fi
    rm -rf -- "${'$'}scratch"
}
trap 'cleanup || printf "ASTRA_BISECT:CLEANUP_REQUIRED\n"' EXIT
trap 'exit 130' INT TERM
probe() {
  local sha="${'$'}1" code=0
  git -c core.hooksPath=/dev/null -C "${' --detach "${'$'}tree" "${'$'}sha" >/dev/null 2>&1 || return 3
  (cd "${'$'}tree" && timeout -k 5s 60s sh -c "${'$'}test_command") >/dev/null 2>&1 || code=${'$'}?
  git -C "${'$'}repo" worktree remove --force "${'$'}tree" >/dev/null 2>&1 || return 3
  printf 'ASTRA_BISECT:RESULT:%s:%s\n' "${'$'}sha" "${'$'}code"
  [ "${'$'}code" -eq 0 ] && return 0
  [ "${'$'}code" -eq 1 ] && return 1
  return 3
}
expect() {
  local want="${'$'}1" sha="${'$'}2" got=0
  probe "${'$'}sha" || got=${'$'}?
  if [ "${'$'}got" -ne "${'$'}want" ]; then printf 'ASTRA_BISECT:INDETERMINATE:endpoint or retest mismatch\n'; exit 2; fi
}
expect 0 "${'$'}good"
expect 1 "${'$'}bad"
lo=0
hi=${'$'}limit
while [ "${'$'}((hi-lo))" -gt 1 ]; do
  mid="${'$'}(((lo+hi)/2))"
  code=0
  probe "${'$'}{chain[mid]}" || code=${'$'}?
  case "${'$'}code" in
    0) hi=${'$'}mid ;;
    1) lo=${'$'}mid ;;
    *) printf 'ASTRA_BISECT:INDETERMINATE:unexpected exit or timeout\n'; exit 2 ;;
  esac
done
# Repeat the adjacent actual candidates from completely fresh detached worktrees.
expect 0 "${'$'}{chain[hi]}"
expect 1 "${'$'}{chain[lo]}"
printf 'ASTRA_BISECT:CANDIDATE:%s:%s\n' "${'$'}{chain[lo]}" "${'$'}{chain[hi]}"
}repo" worktree add --detach "${'$'}tree" "${'$'}sha" >/dev/null 2>&1 || return 3
  (cd "${'$'}tree" && timeout 60s sh -c "${'$'}test_command") >"${'$'}scratch/test.log" 2>&1 || code=${'$'}?
  git -C "${'$'}repo" worktree remove --force "${'$'}tree" >/dev/null 2>&1 || return 3
  rm -f -- "${'$'}scratch/test.log"
  printf 'ASTRA_BISECT:RESULT:%s:%s\n' "${'$'}sha" "${'$'}code"
  [ "${'$'}code" -eq 0 ] && return 0
  [ "${'$'}code" -eq 1 ] && return 1
  return 3
}
expect() {
  local want="${'$'}1" sha="${'$'}2" got=0
  probe "${'$'}sha" || got=${'$'}?
  if [ "${'$'}got" -ne "${'$'}want" ]; then printf 'ASTRA_BISECT:INDETERMINATE:endpoint or retest mismatch\n'; exit 2; fi
}
expect 0 "${'$'}good"
expect 1 "${'$'}bad"
lo=0
hi=${'$'}limit
while [ "${'$'}((hi-lo))" -gt 1 ]; do
  mid="${'$'}(((lo+hi)/2))"
  code=0
  probe "${'$'}{chain[mid]}" || code=${'$'}?
  case "${'$'}code" in
    0) hi=${'$'}mid ;;
    1) lo=${'$'}mid ;;
    *) printf 'ASTRA_BISECT:INDETERMINATE:unexpected exit or timeout\n'; exit 2 ;;
  esac
done
# Repeat the adjacent actual candidates from completely fresh detached worktrees.
expect 0 "${'$'}{chain[hi]}"
expect 1 "${'$'}{chain[lo]}"
printf 'ASTRA_BISECT:CANDIDATE:%s:%s\n' "${'$'}{chain[lo]}" "${'$'}{chain[hi]}"
""".trimIndent()
}

internal fun regressionBisectReport(output:String): String {
    val markers = output.lineSequence().filter { it.startsWith("ASTRA_BISECT:") }.toList()
    val hash = "(?:[a-f0-9]{40}|[a-f0-9]{64})"
    val point = Regex("ASTRA_BISECT:CANDIDATE:($hash):($hash)")
    val matches = markers.mapNotNull { point.matchEntire(it) }
    if (matches.size != 1 || markers.any { it.contains("INDETERMINATE") || it.contains("CLEANUP_REQUIRED") })
        return "No verified regression candidate. Check the endpoints, test exit convention, environment or cleanup."
    val candidate = matches.single()
    return "First failing candidate under the tested monotonic first-parent assumption:\n" + candidate.groupValues[1] +
        "\nAdjacent passing parent:\n" + candidate.groupValues[2] + "\nThis is not proof of root cause. No merge, branch switch or source edit was requested."
}

@Composable
internal fun RegressionBisector(run: DevelopmentRun, owner: CoroutineScope) {
    var open by remember(run.workspace) { mutableStateOf(false) }
    var good by remember(run.workspace) { mutableStateOf("") }
    var bad by remember(run.workspace) { mutableStateOf("") }
    var test by remember(run.workspace) { mutableStateOf("") }
    var report by remember(run.workspace) { mutableStateOf("") }
    OutlinedButton(onClick = { open = !open }) { Text("Regression bisector") }
    if (!open) return
    Note("Use a local Git project and a reproducible test: exit 0 passes, exit 1 fails, anything else is indeterminate. Up to 32 first-parent commits and 60 seconds per fresh detached worktree test. Worktrees isolate project directories, not OS permissions.")
    val idle = run.loaded && !run.active
    OutlinedTextField(good,{ good=it.take(64) },label={ Text("Known passing full commit hash") },enabled=idle,modifier=Modifier.fillMaxWidth())
    OutlinedTextField(bad,{ bad=it.take(64) },label={ Text("Known failing full commit hash") },enabled=idle,modifier=Modifier.fillMaxWidth())
    OutlinedTextField(test,{ test=it.take(1600) },label={ Text("Reproducible test command") },enabled=idle,modifier=Modifier.fillMaxWidth())
    OutlinedButton(onClick = {
        val startingGood=good; val startingBad=bad; val script=test
        run.launch(owner,"Locate regression candidate") {
            projectRoot()
            val commandText = regressionBisectScript(startingGood,startingBad,script)
            check(gate.review("Run isolated regression test searches?", "Passing: $startingGood\nFailing: $startingBad\nTest command:\n$script\nRuns fresh detached temporary worktrees, which can still access the app environment and network. No original branch switch. Continue only with trusted tests.", "Run bisector"))
            val outcome = command(commandText,privateOutput=true)
            report = if (outcome.ok) regressionBisectReport(outcome.text) else "Bisect stopped; no verified candidate. Check test convention, toolchain or worktree cleanup."
        }
    },enabled=idle && good.isNotBlank() && bad.isNotBlank() && test.isNotBlank()) { Text("Review and run bisector") }
    if (report.isNotBlank()) Text(report)
}
