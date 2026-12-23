package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety

internal data class IsolatedAgentWork(val label:String,val command:String,val paths:Set<String>){
    init{
        require(label.length in 1..60 && cleaned(label)==label && command.length in 1..800 && cleaned(command)==command && '\u0000' !in command)
        require(paths.size in 1..8 && paths.all{it.matches(Regex("[A-Za-z0-9_./+-]{1,240}"))})
        paths.forEach{WorkspaceSafety.validatePath(it);require(!WorkspaceSafety.isReservedPath(it) && !isSigningMaterial(it) && isAiWorkspaceTextFile(it))}
    }
}
internal data class IsolatedWorkResult(val label:String,val exit:Int,val patch:ComparisonPatch?)
internal data class IsolatedWorkReceipt(val base:String,val left:IsolatedWorkResult,val right:IsolatedWorkResult)
internal fun isolatedAgentScript(base:String,left:IsolatedAgentWork,right:IsolatedAgentWork):String{
    require(base.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}")) && left.paths.intersect(right.paths).isEmpty()){"Choose two disjoint path scopes."}
    fun cases(work:IsolatedAgentWork)=work.paths.sorted().joinToString("|"){shellQuote(it)}
    val script="""
set -euo pipefail
expected=BASE
repo=$(git rev-parse --show-toplevel)
test "$(git -C "DOLLARrepo" rev-parse HEAD)" = "DOLLARexpected"
test -z "$(git -C "DOLLARrepo" status --porcelain --untracked-files=normal)"
command -v timeout >/dev/null
scratch=$(mktemp -d)
cleanup(){
  for side in left right; do
    if test -e "DOLLARscratch/DOLLARside/.git"; then
      git -C "DOLLARrepo" worktree remove --force "DOLLARscratch/DOLLARside" >/dev/null 2>&1 || return 1
    fi
  done
  rm -rf -- "DOLLARscratch"
}
trap 'cleanup || printf "ASTRA_ISOLATE:CLEANUP_REQUIRED\n"' EXIT
trap 'wait DOLLAR{leftpid:-} DOLLAR{rightpid:-} 2>/dev/null || true; exit 130' INT TERM
for side in left right; do git -c core.hooksPath=/dev/null -C "DOLLARrepo" worktree add --detach "DOLLARscratch/DOLLARside" "DOLLARexpected" >/dev/null 2>&1; done
work(){
  side="DOLLAR1"; task="DOLLAR2"; tree="DOLLARscratch/DOLLARside"
  code=0
  (cd "DOLLARtree" && timeout -k 5s 45s sh -c "DOLLARtask") >"DOLLARscratch/DOLLARside.log" 2>&1 || code=DOLLAR?
  printf '%s\n' "DOLLARcode" >"DOLLARscratch/DOLLARside.exit"
  test "DOLLARcode" = 0 || return 0
  test "$(git -C "DOLLARtree" rev-parse HEAD)" = "DOLLARexpected"
  if git -C "DOLLARtree" symbolic-ref -q HEAD >/dev/null 2>&1; then exit 3; fi
  git -C "DOLLARtree" add -N -- .
  git -C "DOLLARtree" diff --raw HEAD | awk '/^:/ { a=substr(DOLLAR1,2); b=DOLLAR2; if(a!="000000" && a!="100644") exit 1; if(b!="000000" && b!="100644") exit 1 }'
  git -C "DOLLARtree" diff --name-only --no-renames -z HEAD >"DOLLARscratch/DOLLARside.paths"
  while IFS= read -r -d '' path; do
    if test "DOLLARside" = left; then
      case "DOLLARpath" in LEFTPATHS) ;; *) exit 3;; esac
    else
      case "DOLLARpath" in RIGHTPATHS) ;; *) exit 3;; esac
    fi
  done <"DOLLARscratch/DOLLARside.paths"
  git -C "DOLLARtree" -c color.ui=never diff --no-ext-diff --no-textconv --no-renames HEAD >"DOLLARscratch/DOLLARside.patch"
  test "$(wc -c <"DOLLARscratch/DOLLARside.patch")" -le 3500
}
work left LEFTCMD & leftpid=DOLLAR!
work right RIGHTCMD & rightpid=DOLLAR!
leftcode=0; rightcode=0
wait "DOLLARleftpid" || leftcode=DOLLAR?
wait "DOLLARrightpid" || rightcode=DOLLAR?
test "DOLLARleftcode" = 0 && test "DOLLARrightcode" = 0
test "$(git -C "DOLLARrepo" rev-parse HEAD)" = "DOLLARexpected"
test -z "$(git -C "DOLLARrepo" status --porcelain --untracked-files=normal)"
for side in left right; do
  printf 'ASTRA_ISOLATE:%s:%s\n' "DOLLARside" "$(cat "DOLLARscratch/DOLLARside.exit")"
  if test -f "DOLLARscratch/DOLLARside.patch"; then cat "DOLLARscratch/DOLLARside.patch"; fi
  printf 'ASTRA_ISOLATE:END:%s\n' "DOLLARside"
done
cleanup
trap - EXIT
printf 'ASTRA_ISOLATE:DONE\n'
""".trimIndent().replace("DOLLAR","$").let{template->val replacements=mapOf("BASE" to shellQuote(base),"LEFTPATHS" to cases(left),"RIGHTPATHS" to cases(right),"LEFTCMD" to shellQuote(left.command),"RIGHTCMD" to shellQuote(right.command));Regex("\\b(?:BASE|LEFTPATHS|RIGHTPATHS|LEFTCMD|RIGHTCMD)\\b").replace(template){replacements.getValue(it.value)}}
    require(script.length<=8192)
    return script
}
internal fun parseIsolatedWork(raw:String,base:String,left:IsolatedAgentWork,right:IsolatedAgentWork):IsolatedWorkReceipt{
    val lines=raw.lines()
    require(lines.count{it=="ASTRA_ISOLATE:DONE"}==1 && lines.none{it=="ASTRA_ISOLATE:CLEANUP_REQUIRED"})
    fun side(name:String,work:IsolatedAgentWork):IsolatedWorkResult{
        val marker=Regex("ASTRA_ISOLATE:"+name+":([0-9]+)")
        val start=lines.indices.single{marker.matches(lines[it])}
        val end=lines.indices.single{lines[it]=="ASTRA_ISOLATE:END:"+name}
        require(end>start)
        val exit=marker.matchEntire(lines[start])!!.groupValues[1].toInt().also{require(it in 0..255)}
        val text=lines.subList(start+1,end).joinToString("\n")
        val patch=text.takeIf{it.isNotBlank()}?.let{validateComparisonPatch(it)}
        require(exit==0 || patch==null);require(patch==null || patch.paths.all{it in work.paths})
        return IsolatedWorkResult(work.label,exit,patch)
    }
    val a=side("left",left);val b=side("right",right)
    require(a.patch?.paths.orEmpty().intersect(b.patch?.paths.orEmpty()).isEmpty())
    return IsolatedWorkReceipt(base,a,b)
}
internal fun combinedIsolatedPatch(receipt:IsolatedWorkReceipt):ComparisonPatch{
    require(receipt.left.exit==0 && receipt.right.exit==0 && receipt.left.patch!=null && receipt.right.patch!=null)
    require(receipt.left.patch.paths.intersect(receipt.right.patch.paths).isEmpty())
    return validateComparisonPatch(receipt.left.patch.text+receipt.right.patch.text)
}

internal fun isolatedMergeScript(base:String,patch:ComparisonPatch):String{
    require(base.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}")) && validateComparisonPatch(patch.text)==patch)
    val paths=patch.paths.sorted().joinToString(" "){shellQuote(it)}
    val script="""
set -euo pipefail
expected=BASE
repo=$(git rev-parse --show-toplevel)
test "$(git -C "DOLLARrepo" rev-parse HEAD)" = "DOLLARexpected"
test -z "$(git -C "DOLLARrepo" status --porcelain --untracked-files=normal)"
scratch=$(mktemp -d)
tree="DOLLARscratch/tree"
cleanup(){ if test -e "DOLLARtree/.git"; then git -C "DOLLARrepo" worktree remove --force "DOLLARtree" >/dev/null 2>&1 || return 1; fi; rm -rf -- "DOLLARscratch"; }
trap 'cleanup || printf "ASTRA_MERGE:CLEANUP_REQUIRED\n"' EXIT
git -c core.hooksPath=/dev/null -C "DOLLARrepo" worktree add --detach "DOLLARtree" "DOLLARexpected" >/dev/null 2>&1
printf '%s' PATCH > "DOLLARscratch/combined.patch"
git -C "DOLLARtree" apply --index --check "DOLLARscratch/combined.patch"
git -C "DOLLARtree" apply --index "DOLLARscratch/combined.patch"
printf '%s\n' PATHS | LC_ALL=C sort > "DOLLARscratch/expected"
git -C "DOLLARtree" diff --cached --no-renames --name-only | LC_ALL=C sort > "DOLLARscratch/actual"
cmp "DOLLARscratch/expected" "DOLLARscratch/actual"
total=0
for path in PATHS; do
  before=-
  after=-
  if git -C "DOLLARtree" cat-file -e "DOLLARexpected:DOLLARpath" 2>/dev/null; then
    git -C "DOLLARtree" show "DOLLARexpected:DOLLARpath" > "DOLLARscratch/before"
    size=$(wc -c <"DOLLARscratch/before"); total=$((total+size)); test "DOLLARtotal" -le 9000
    before=$(base64 -w0 "DOLLARscratch/before")
  fi
  if test -f "DOLLARtree/DOLLARpath" && test ! -L "DOLLARtree/DOLLARpath"; then
    size=$(wc -c <"DOLLARtree/DOLLARpath"); total=$((total+size)); test "DOLLARtotal" -le 9000
    after=$(base64 -w0 "DOLLARtree/DOLLARpath")
  else
    test ! -e "DOLLARtree/DOLLARpath"
  fi
  printf 'ASTRA_MERGE:%s|%s|%s\n' "DOLLARpath" "DOLLARbefore" "DOLLARafter"
done
test "$(git -C "DOLLARrepo" rev-parse HEAD)" = "DOLLARexpected"
test -z "$(git -C "DOLLARrepo" status --porcelain --untracked-files=normal)"
cleanup
trap - EXIT
printf 'ASTRA_MERGE:DONE\n'
""".trimIndent().replace("DOLLAR","$").let{template->val replacements=mapOf("BASE" to shellQuote(base),"PATCH" to shellQuote(patch.text),"PATHS" to paths);Regex("\\b(?:BASE|PATCH|PATHS)\\b").replace(template){replacements.getValue(it.value)}}
    require(script.length<=8192)
    return script
}
internal fun parseIsolatedMerge(raw:String,patch:ComparisonPatch):List<Revision>{
    val lines=raw.lines()
    require(lines.count{it=="ASTRA_MERGE:DONE"}==1 && lines.none{it=="ASTRA_MERGE:CLEANUP_REQUIRED"})
    fun decode(value:String):String?{
        if(value=="-")return null
        val bytes=java.util.Base64.getDecoder().decode(value)
        require(bytes.size<=9000)
        val text=Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        require('\u0000' !in text && cleaned(text)==text)
        return text
    }
    val result=lines.filter{it.startsWith("ASTRA_MERGE:") && it!="ASTRA_MERGE:DONE"}.map{line->
        val parts=line.removePrefix("ASTRA_MERGE:").split('|');require(parts.size==3 && parts[0] in patch.paths)
        val before=decode(parts[1]);val after=decode(parts[2]);require(before!=after)
        Revision(parts[0],before,after)
    }
    require(result.map{it.path}.toSet()==patch.paths && result.size==patch.paths.size)
    return result
}
