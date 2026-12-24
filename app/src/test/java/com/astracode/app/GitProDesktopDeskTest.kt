package com.astracode.app

import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

class GitProDesktopDeskTest {
    @Test fun actualLocalBranchesCompareSwitchAndFastForwardWithoutForceOrOverwrite()=fixture{repo,client,native->
        File(repo,"base.txt").writeText("base\n");native("add","base.txt");native("commit","-m","base")
        val base=native("rev-parse","HEAD").trim()
        val initial=client.branchDesk()
        assertEquals("main",initial.current)
        val choice=client.commitChoice(base)
        assertTrue(client.createBranch(initial,"feature/offline",choice).contains("unchanged"))
        assertEquals(base,native("rev-parse","HEAD").trim())
        assertTrue(runCatching{client.createBranch(initial,"feature/offline",choice)}.isFailure)
        assertTrue(runCatching{gitProLocalRefName("../outside")}.isFailure)
        assertTrue(runCatching{gitProLocalRefName("feature//unsafe")}.isFailure)
        val desk=client.branchDesk()
        val feature=desk.rows.single{it.name=="feature/offline"}
        client.switchBranch(desk,feature)
        assertEquals("feature/offline",client.branchDesk().current)
        File(repo,"feature.txt").writeText("new feature\n");native("add","feature.txt");native("commit","-m","add feature")
        val featureHead=native("rev-parse","HEAD").trim()
        val onFeature=client.branchDesk()
        File(repo,"base.txt").appendText("dirty\n")
        assertTrue(runCatching{client.switchBranch(onFeature,onFeature.rows.single{it.name=="main"})}.isFailure)
        assertEquals("feature/offline",client.branchDesk().current)
        File(repo,"base.txt").writeText("base\n")
        client.switchBranch(onFeature,onFeature.rows.single{it.name=="main"})
        val main=client.branchDesk();val target=main.rows.single{it.name=="feature/offline"}
        val review=client.compareBranch(main,target)
        assertEquals(0L,review.leftOnly);assertEquals(1L,review.rightOnly)
        assertEquals(listOf(GitProPathChange("A","feature.txt")),review.changes)
        assertTrue(client.fastForwardBranch(main,target,review).contains("Fast-forwarded"))
        assertEquals(featureHead,native("rev-parse","HEAD").trim())
        assertEquals("main",client.branchDesk().current)
        assertEquals("2",native("rev-list","--count","HEAD").trim())
        assertTrue(File(repo,"feature.txt").isFile)
        assertTrue(runCatching{client.fastForwardBranch(main,target,review)}.isFailure)
    }

    @Test fun actualLightweightAndAnnotatedTagsCompareWithoutMovingHeadOrReplacingRef()=fixture{repo,client,native->
        File(repo,"asset.txt").writeText("v1\n");native("add","asset.txt");native("commit","-m","first")
        val base=native("rev-parse","HEAD").trim()
        val one=client.commitChoice(base)
        client.createTag(client.tagDesk(),"v1",one,null)
        File(repo,"asset.txt").appendText("v2\n");native("add","asset.txt");native("commit","-m","second")
        val head=native("rev-parse","HEAD").trim()
        val snapshot=client.tagDesk()
        client.createTag(snapshot,"release/v2",client.commitChoice(head),"Release fixture")
        val tags=client.tagDesk()
        val light=tags.rows.single{it.name=="v1"};val annotated=tags.rows.single{it.name=="release/v2"}
        assertFalse(light.annotated);assertEquals(base,light.objectId);assertEquals(base,light.commitId)
        assertTrue(annotated.annotated);assertNotEquals(head,annotated.objectId);assertEquals(head,annotated.commitId)
        assertTrue(annotated.summary.contains("Release fixture"))
        val comparison=client.compareTag(tags,light)
        assertEquals(0L,comparison.leftOnly);assertEquals(1L,comparison.rightOnly)
        assertEquals(listOf(GitProPathChange("M","asset.txt")),comparison.changes)
        assertTrue(runCatching{client.createTag(tags,"v1",client.commitChoice(head),"replacement")}.isFailure)
        assertEquals(base,native("rev-parse","refs/tags/v1").trim())
        assertEquals(head,native("rev-parse","HEAD").trim())
    }

    @Test fun actualCherryPickAndRevertCreateNewCommitsPreserveOriginalHistory()=fixture{repo,client,native->
        File(repo,"base.txt").writeText("base\n");native("add","base.txt");native("commit","-m","base")
        native("switch","-c","side")
        File(repo,"side.txt").writeText("side\n");native("add","side.txt");native("commit","-m","side")
        val originalSide=native("rev-parse","HEAD").trim()
        native("switch","main")
        File(repo,"ours.txt").writeText("ours\n");native("add","ours.txt");native("commit","-m","ours")
        val originalMain=native("rev-parse","HEAD").trim()
        val preview=client.previewTransfer(originalSide)
        assertEquals(listOf(GitProPathChange("A","side.txt")),preview.changes)
        val pick=client.beginTransfer(GitProTransferKind.CHERRY_PICK,preview)
        assertNull(pick.paused);assertTrue(pick.message.contains("created local unsigned commit"))
        val picked=native("rev-parse","HEAD").trim()
        assertEquals(listOf(originalMain),client.commitChoice(picked).parents)
        assertEquals("side\n",File(repo,"side.txt").readText())
        val revert=client.beginTransfer(GitProTransferKind.REVERT,client.previewTransfer(picked))
        assertNull(revert.paused);assertTrue(revert.message.contains("created local unsigned commit"))
        val after=native("rev-parse","HEAD").trim()
        assertEquals(listOf(picked),client.commitChoice(after).parents)
        assertFalse(File(repo,"side.txt").exists())
        assertEquals(originalSide,native("rev-parse","side").trim())
        assertTrue(client.commitChoice(originalMain).id==originalMain)
        assertNull(client.transferState(null))
    }

    @Test fun actualConflictRequiresExactOwnedMarkerAndSupportsContinueAndAbort()=fixture{repo,client,native->
        val file=File(repo,"conflict.txt");file.writeText("base\n");native("add","conflict.txt");native("commit","-m","base")
        native("switch","-c","side");file.writeText("side\n");native("add","conflict.txt");native("commit","-m","side")
        val side=native("rev-parse","HEAD").trim()
        native("switch","main");file.writeText("ours\n");native("add","conflict.txt");native("commit","-m","ours")
        val ours=native("rev-parse","HEAD").trim()
        val first=requireNotNull(client.beginTransfer(GitProTransferKind.CHERRY_PICK,client.previewTransfer(side)).paused)
        val firstState=requireNotNull(client.transferState(first))
        assertTrue(firstState.owned);assertEquals(listOf("conflict.txt"),firstState.conflictPaths)
        assertFalse(requireNotNull(client.transferState(null)).owned)
        // The same exact target and timestamp are not enough if someone replaces the marker.
        val marker=File(repo,".git/CHERRY_PICK_HEAD")
        val replacement=Files.createTempFile(marker.parentFile.toPath(),"marker-replaced-",".txt")
        Files.write(replacement,marker.readBytes())
        Files.setLastModifiedTime(replacement,Files.getLastModifiedTime(marker.toPath()))
        Files.move(replacement,marker.toPath(),StandardCopyOption.REPLACE_EXISTING)
        assertFalse(requireNotNull(client.transferState(first)).owned)
        assertTrue(runCatching{client.finishTransfer(first,true)}.isFailure)
        assertTrue(marker.isFile)
        native("cherry-pick","--abort")
        assertEquals(ours,native("rev-parse","HEAD").trim())

        val owned=requireNotNull(client.beginTransfer(GitProTransferKind.CHERRY_PICK,client.previewTransfer(side)).paused)
        file.writeText("resolved\n");native("add","conflict.txt")
        val resolvedState=requireNotNull(client.transferState(owned))
        assertTrue(resolvedState.owned);assertTrue(resolvedState.conflictPaths.isEmpty())
        val continued=client.finishTransfer(owned,false)
        assertNull(continued.paused)
        val resolved=native("rev-parse","HEAD").trim()
        assertEquals(listOf(ours),client.commitChoice(resolved).parents)
        assertEquals("resolved\n",file.readText())
        assertNull(client.transferState(null))
        val revert=requireNotNull(client.beginTransfer(GitProTransferKind.REVERT,client.previewTransfer(side)).paused)
        assertTrue(requireNotNull(client.transferState(revert)).owned)
        assertEquals(GitProTransferKind.REVERT,revert.kind)
        file.writeText("abort draft\n");native("add","conflict.txt")
        val aborted=client.finishTransfer(revert,true)
        assertNull(aborted.paused);assertTrue(aborted.message.contains("aborted"))
        assertEquals(resolved,native("rev-parse","HEAD").trim())
        assertEquals("resolved\n",file.readText())
        assertNull(client.transferState(null))
    }

    private class LocalGit(private val run:(Array<out String>)->String){operator fun invoke(vararg args:String)=run(args)}
    private fun fixture(test:(File,GitProClient,LocalGit)->Unit){
        Assume.assumeTrue(runCatching{ProcessBuilder("git","--version").start().waitFor(5,TimeUnit.SECONDS)}.getOrDefault(false))
        val root=Files.createTempDirectory("git-desktop-desk-fixture").toFile().canonicalFile
        val repo=File(root,"repo").apply{mkdir()}
        val scratch=File(root,"scratch").apply{mkdir()}
        val worktrees=File(root,"trees").apply{mkdir()}
        fun execute(args:List<String>,environment:Map<String,String> = emptyMap()):GitProResult{
            val process=ProcessBuilder(listOf("git")+args).directory(repo).apply{environment().putAll(environment)}.start()
            val out=process.inputStream.bufferedReader().readText();val err=process.errorStream.bufferedReader().readText()
            check(process.waitFor(20,TimeUnit.SECONDS))
            return GitProResult(process.exitValue(),out,err)
        }
        fun native(vararg args:String):String{
            val result=execute(args.toList())
            check(result.exit==0){result.stderr};return result.stdout
        }
        try{
            native("init","-b","main");native("config","user.name","Astra Fixture");native("config","user.email","fixture@example.invalid")
            test(repo,GitProClient(repo,scratch,worktrees,::execute),LocalGit{args->native(*args)})
        }finally{root.deleteRecursively()}
    }
}
