package com.astracode.app

import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class AdvancedWorkstationTerminalGitTest {
    @Test fun terminalModelUsesLiteralArgumentsAndRejectsSensitiveSettings(){
        assertEquals(listOf("git","grep"),terminalDependencyNames("git status | grep hello"))
        assertTrue(runCatching{terminalDependencyNames("echo \$(cat file)")}.isFailure)
        assertTrue(runCatching{terminalDependencyNames("echo hello & git status")}.isFailure)
        val bookmark=CommandBookmark("List","ls {{arg}}")
        assertEquals("ls 'x'\\''; rm -rf /'",terminalBookmarkDraft(bookmark,"x'; rm -rf /"))
        assertTrue(runCatching{terminalBookmarkDraft(CommandBookmark("Bad","echo '{{arg}}'"),"x")}.isFailure)
        validateTerminalEnvironment("APP_VARIANT","dev")
        assertTrue(runCatching{validateTerminalEnvironment("LD_PRELOAD","dylib")}.isFailure)
        assertTrue(runCatching{validateTerminalEnvironment("ACCESS_TOKEN","abc")}.isFailure)
        assertTrue(runCatching{validateTerminalEnvironment("PROJECT","outside")}.isFailure)
        val base=mapOf("PATH" to "/system/bin","PROJECT" to "/private/project","BASE_FLAG" to "runtime")
        assertEquals(base+("APP_VARIANT" to "dev"),mergeTerminalProjectEnvironment(base,mapOf("APP_VARIANT" to "dev")))
        assertTrue(runCatching{mergeTerminalProjectEnvironment(base,mapOf("BASE_FLAG" to "replacement"))}.isFailure)
        assertEquals("fatal: missing",terminalFilteredOutput("loading\nfatal: missing\nwarning: foo",TerminalFilter.ERRORS,""))
        assertEquals(listOf(TerminalMetric("parse",50.0,true),TerminalMetric("build",90.0,true)),terminalMetrics("parse: 50%\nbuild: 90%"))
        assertTrue(terminalMetrics("loading arbitrary 13 percent").isEmpty())
    }

    @Test fun actualGitPartialStageStashWorktreeAndRecovery()=fixture{repo,client,native->
        val file=File(repo,"tracked.txt")
        file.writeText("alpha\nold-a\ncenter\nold-b\nend\n")
        native("add","tracked.txt");native("commit","-m","initial")
        file.writeText("alpha\nnew-a\ncenter\nnew-b\nend\n")
        val patch=client.patch("tracked.txt")
        val hunk=patch.hunks.single()
        val selected=hunk.lines.indices.filter{hunk.lines[it]=="-old-a"||hunk.lines[it]=="+new-a"}.toSet()
        assertEquals(2,selected.size)
        client.stage(patch,0,selected)
        assertEquals("alpha\nnew-a\ncenter\nold-b\nend\n",native("show",":tracked.txt"))
        assertEquals("alpha\nnew-a\ncenter\nnew-b\nend\n",file.readText())
        assertTrue(runCatching{client.stage(patch,0,selected)}.isFailure)
        val before=client.snapshot()
        client.stash("local checkpoint",before)
        val stash=client.stashes().single()
        assertTrue(client.stashDiff(stash.id).contains("new-b"))
        assertEquals("alpha\nold-a\ncenter\nold-b\nend\n",file.readText())
        assertTrue(client.stashApply(stash.id).contains("retained"))
        assertEquals("alpha\nnew-a\ncenter\nnew-b\nend\n",file.readText())
        native("add","tracked.txt");native("commit","-m","change")
        val head=client.history(2).first().id
        client.addWorktree("separate",head)
        val tree=client.worktrees().single{it.managed}
        assertEquals(head,tree.head)
        File(tree.path,"tracked.txt").appendText("dirty\n")
        assertTrue(runCatching{client.removeWorktree(tree.path,head)}.isFailure)
        File(tree.path,"tracked.txt").writeText(file.readText())
        assertTrue(client.removeWorktree(tree.path,head).contains("removed"))
        assertTrue(client.doctor().contains("exit 0"))
        val entry=client.reflog().first()
        client.recover(entry.id,"fixture")
        assertEquals(head,native("rev-parse","HEAD").trim())
        assertEquals(entry.id,native("rev-parse","recovered-fixture").trim())
    }

    @Test fun actualLinearSquashAndBundleImportAreLocalAndVerified()=fixture{repo,client,native->
        File(repo,"a.txt").writeText("base\n");native("add","a.txt");native("commit","-m","base")
        val base=native("rev-parse","HEAD").trim()
        File(repo,"b.txt").writeText("one\n");native("add","b.txt");native("commit","-m","one")
        File(repo,"c.txt").writeText("two\n");native("add","c.txt");native("commit","-m","two")
        val oldHead=native("rev-parse","HEAD").trim()
        val plan=client.rebasePlan(base)
        val rows=plan.rows.reversed().mapIndexed{i,row->row.copy(operation=if(i==0)"pick"else"squash")}
        val edited=plan.copy(rows=rows)
        assertTrue(client.rebase(edited).contains("completed"))
        assertFalse(client.rebaseInProgress())
        assertEquals("2",native("rev-list","--count","HEAD").trim())
        assertNotEquals(oldHead,native("rev-parse","HEAD").trim())
        assertTrue(File(repo,"b.txt").isFile)
        assertTrue(File(repo,"c.txt").isFile)
        val head=native("rev-parse","HEAD").trim()
        val bundle=client.createBundle()
        val receipt=client.verifyBundle(bundle)
        assertTrue(receipt.refs.any{(id,ref)->id==head&&ref.startsWith("refs/heads/")})
        assertTrue(client.importBundle(receipt).contains("Imported"))
        assertEquals(head,native("rev-parse","HEAD").trim())
        val imported=native("for-each-ref","--format=%(objectname)","refs/astra-bundles").trim()
        assertTrue(imported.lines().contains(head))
        bundle.delete()
    }

    @Test fun gitReviewRejectsUnsafePathAndExternalFilter()=fixture{repo,client,native->
        val file=File(repo,"tracked.txt");file.writeText("first\n");native("add","tracked.txt");native("commit","-m","base")
        file.writeText("second\n")
        val digest=client.reviewDiff("tracked.txt",false).first
        file.writeText("third\n")
        assertNotEquals(digest,client.reviewDiff("tracked.txt",false).first)
        assertTrue(runCatching{client.reviewDiff("../outside.txt",false)}.isFailure)
        assertTrue(runCatching{gitProPath(repo,"secrets/signing.jks")}.isFailure)
        native("config","filter.unsafe.clean","echo surprise")
        assertTrue(runCatching{client.modifiedFiles()}.isFailure)
        native("config","--unset","filter.unsafe.clean")
        // A configured custom merge driver can invoke arbitrary shell during rebase/stash.
        // Refuse the entire operation before the driver can create even a local sentinel.
        native("config","merge.unsafe.driver","printf executed > sentinel")
        assertTrue(runCatching{client.snapshot()}.isFailure)
        assertTrue(runCatching{client.rebasePlan(native("rev-parse","HEAD").trim())}.isFailure)
        assertFalse(File(repo,"sentinel").exists())
        native("config","--unset","merge.unsafe.driver")
        native("config","diff.unsafe.textconv","printf executed > sentinel")
        assertTrue(runCatching{client.reviewDiff("tracked.txt",false)}.isFailure)
        assertFalse(File(repo,"sentinel").exists())
    }

    @Test fun gitMetadataRedirectsFailBeforeNativeDispatchAndCannotMutateAnotherRepository()=fixture{repo,client,native->
        native("commit","--allow-empty","-m","selected")
        val branch=native("symbolic-ref","--short","HEAD").trim()
        val outside=File(repo.parentFile,"outside").apply{mkdir()}
        native("-C",outside.path,"init","-b",branch)
        native("-C",outside.path,"-c","user.name=Fixture","-c","user.email=fixture@example.invalid","commit","--allow-empty","-m","outside")
        val externalBefore=native("-C",outside.path,"show-ref")
        val metadata=File(repo,".git")
        val scratch=File(repo.parentFile,"scratch")
        val worktrees=File(repo.parentFile,"trees")
        var dispatched=0
        val probe=GitProClient(repo,scratch,worktrees){_,_->
            dispatched++;error("A redirected repository must be refused before native dispatch")
        }
        // A real .git directory with a common-directory marker still passes
        // the former working-tree check and can be clean. Actual native Git
        // resolves its refs in the unrelated fixture instead of this repo.
        val redirect=File(metadata,"commondir")
        redirect.writeText(File(outside,".git").absolutePath+"\n")
        assertEquals(repo.path,native("rev-parse","--show-toplevel").trim())
        assertEquals(File(outside,".git").path,native("rev-parse","--git-common-dir").trim())
        assertTrue(native("status","--porcelain=v1","-z").isEmpty())
        assertTrue(runCatching{client.branchDesk()}.isFailure)
        assertTrue(runCatching{probe.version()}.isFailure)
        assertEquals(0,dispatched)
        assertTrue(runCatching{GitProClient(repo,scratch,worktrees){_,_->dispatched++;error("No dispatch")}}.isFailure)
        assertEquals(externalBefore,native("-C",outside.path,"show-ref"))
        assertTrue(redirect.delete())

        val nested=File(metadata,"refs/heads/redirected")
        Files.createSymbolicLink(nested.toPath(),File(outside,".git/refs/heads/$branch").toPath())
        assertTrue(runCatching{probe.version()}.isFailure)
        assertEquals(0,dispatched)
        Files.delete(nested.toPath())

        val alternates=File(metadata,"objects/info/alternates")
        alternates.parentFile.mkdirs()
        alternates.writeText(File(outside,".git/objects").path+"\n")
        assertTrue(runCatching{probe.version()}.isFailure)
        assertEquals(0,dispatched)
        assertTrue(alternates.delete())

        val config=File(metadata,"config")
        val prior=config.readText()
        config.appendText("\n[includeIf \"gitdir:./\"]\n path = "+File(outside,".git/config").path+"\n")
        assertTrue(runCatching{probe.version()}.isFailure)
        assertEquals(0,dispatched)
        config.writeText(prior)
        assertTrue(client.version().contains("git version"))
        assertEquals(externalBefore,native("-C",outside.path,"show-ref"))
    }

    private class LocalGitCommand(private val execute:(Array<out String>)->String){operator fun invoke(vararg args:String)=execute(args)}
    private fun fixture(run:(File,GitProClient,LocalGitCommand)->Unit) {
        // Linux unit CI uses the real Git executable; Android native runtime compatibility is separately tested on-device.
        Assume.assumeTrue(runCatching{ProcessBuilder("git","--version").start().waitFor(5,TimeUnit.SECONDS)}.getOrDefault(false))
        val root=Files.createTempDirectory("advanced-git-pro").toFile().canonicalFile
        val repo=File(root,"repo").apply{mkdir()}
        val scratch=File(root,"scratch").apply{mkdir()}
        val trees=File(root,"trees").apply{mkdir()}
        fun invoke(args:List<String>,env:Map<String,String> = emptyMap()):GitProResult{
            val process=ProcessBuilder(listOf("git")+args).directory(repo).apply{environment().putAll(env)}.start()
            // These fixtures are deliberately tiny and cannot fill the native pipe before collection.
            val stdout=process.inputStream.bufferedReader().readText()
            val stderr=process.errorStream.bufferedReader().readText()
            check(process.waitFor(15,TimeUnit.SECONDS))
            return GitProResult(process.exitValue(),stdout,stderr)
        }
        fun native(vararg args:String):String{
            val result=invoke(args.toList())
            check(result.exit==0){result.stderr}
            return result.stdout
        }
        try{
            native("init");native("config","user.name","Astra Fixture");native("config","user.email","fixture@example.invalid")
            val client=GitProClient(repo,scratch,trees,::invoke)
            run(repo,client,LocalGitCommand{args->native(*args)})
        }finally{root.deleteRecursively()}
    }
}
