package com.astracode.app

import com.astracode.connectors.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TaskContextEfficiencyTest{
    @Test fun exactUtf8WholeRecordBudgetDedupAndMandatoryRulesRemainIntact(){
        val rule="User-approved project AI rules:\nCoding: preserve exact boundaries 汉字\n"
        val records=listOf(
            TaskContextRecord(TaskContextLayer.RECENT,"Recent conversation:","[user #1] Same invoice task","Same invoice task",100,3),
            TaskContextRecord(TaskContextLayer.DECISIONS,"Saved decisions:","• Same invoice task","Same invoice task",80,3),
            TaskContextRecord(TaskContextLayer.ARCHITECTURE,"Metadata:","untrusted enormous "+ "界".repeat(600),"large",90,10),
            TaskContextRecord(TaskContextLayer.DECISIONS,"Saved decisions:","• preserve exact boundaries 汉字","preserve exact boundaries 汉字",80,1),
            TaskContextRecord(TaskContextLayer.ARCHIVED,"Archive:","• Existing invoice endpoint",priority=25,relevance=2)
        )
        val result=selectTaskContext(records,rule,"invoice",220)
        assertTrue(result.optionalBytes<=220)
        assertEquals(contextUtf8(result.layers.wireText()),result.optionalBytes+result.mandatoryBytes)
        assertEquals(contextUtf8(rule),result.mandatoryBytes)
        assertTrue(result.layers.decisions.contains(rule))
        assertFalse(result.layers.wireText().contains("untrusted enormous"))
        assertEquals(2,result.duplicates)
        assertEquals(1,result.overBudget)
        assertEquals(1,Regex("Same invoice task").findAll(result.layers.wireText()).count())
        assertTrue(result.layers.archived.contains("Existing invoice endpoint"))
        assertTrue(result.receipt("Initial").contains("not provider tokens"))
        val noOptional=selectTaskContext(records,rule,"invoice",0)
        assertEquals(rule,noOptional.layers.decisions)
        assertEquals(0,noOptional.optionalBytes)
        assertEquals("a",contextPrefix("a😀z",4))
        assertEquals("a😀",contextPrefix("a😀z",5))
    }

    @Test fun selectedSkillBodiesAreRelevantAndExplicitCurrentTurnPicksCannotDisappear(){
        val relevant=DeveloperExtension("Invoice schema","1","invoice-skill",skill="Inspect invoice schema before changing totals.")
        val explicit=DeveloperExtension("Animation manual","1","manually-picked",skill="Manual mandatory animation constraints.")
        val unrelated=DeveloperExtension("Animal care","1","unrelated-skill",skill="Unique unrelated zoology instructions.")
        val duplicate=DeveloperExtension("Copy of invoice","1","invoice-copy",skill=relevant.skill)
        val result=prepareEfficientSkillContext("Fix invoice totals\nReference source bytes","Fix invoice totals",
            listOf(unrelated,duplicate,relevant,explicit),setOf(explicit.id),true)
        assertTrue(result.text.startsWith("Fix invoice totals\nReference source bytes"))
        assertTrue(result.text.contains("Inspect invoice schema"))
        assertTrue(result.mandatoryReference.contains("Manual mandatory animation"))
        assertFalse(result.mandatoryReference.contains("Inspect invoice schema"))
        assertFalse(result.text.contains("Unique unrelated zoology instructions"))
        assertTrue(result.text.contains(unrelated.id)) // bounded selected skill catalog, not its body
        assertEquals(1,Regex("Inspect invoice schema").findAll(result.text).count())
        assertTrue(result.optionalBytes<=OPTIONAL_SKILL_BYTES)
        assertTrue(result.catalogBytes<=SKILL_CATALOG_BYTES)
        assertTrue(result.references.any{it.contains("unmatched")})
        val requested=prepareEfficientSkillContext("Use Animal care.","Use Animal care.",listOf(unrelated))
        assertTrue(requested.mandatoryReference.contains("Unique unrelated zoology instructions"))
        val noLookup=prepareEfficientSkillContext("Fix invoice","Fix invoice",listOf(unrelated),canLookup=false)
        assertEquals("Fix invoice",noLookup.text)
        assertEquals(0,noLookup.catalogBytes)
        val huge=(1..4).map{i->DeveloperExtension("Explicit $i","1","big-$i",skill="界".repeat(8192))}
        val identical=prepareEfficientSkillContext("Work","Work",huge,huge.map{it.id}.toSet())
        assertEquals(huge.map{it.id}.toSet(),identical.includedIds)
        assertTrue(huge.all{skill->identical.mandatoryReference.contains(skill.id)})
        assertTrue(huge.all{skill->identical.references.any{it.contains(skill.id)}})
        val duplicateBody=huge.first().skill!!
        assertTrue(identical.mandatoryReference.contains(duplicateBody))
        assertEquals(identical.mandatoryReference.indexOf(duplicateBody),identical.mandatoryReference.lastIndexOf(duplicateBody))
        assertTrue(identical.mandatoryBytes<=EXPLICIT_SKILL_BYTES)
        val distinctHuge=(1..4).map{i->DeveloperExtension("Explicit $i","1","distinct-$i",skill="$i"+"界".repeat(8191))}
        assertTrue(runCatching{prepareEfficientSkillContext("Work","Work",distinctHuge,distinctHuge.map{it.id}.toSet())}.isFailure)
    }

    @Test fun onlyMatchingSharedArchiveAndCorrectionRecordsAndNotCrossThread(){
        val candidates=projectMemoryRecords("invoice Android",
            listOf(ProjectDecision("d",1,"Invoice totals use integer cents"),ProjectDecision("e",2,"Garden plants")),
            listOf(ProjectCorrection("c","invoice","Do not round until final total",1),ProjectCorrection("x","weather","Use umbrellas",2)),
            "",listOf("Invoice layout constraints","Old garden plans","Unrelated astronomy"))
        val selected=selectTaskContext(candidates.records,"","invoice Android",CHAT_OPTIONAL_MEMORY_BYTES,candidates.excluded)
        assertTrue(selected.layers.decisions.contains("integer cents"))
        assertTrue(selected.layers.decisions.contains("Do not round"))
        assertTrue(selected.layers.archived.contains("Invoice layout"))
        assertFalse(selected.layers.wireText().contains("Garden"))
        assertFalse(selected.layers.wireText().contains("umbrellas"))
        assertFalse(selected.layers.wireText().contains("astronomy"))
        val cache=ThreadMemory("expected")
        fun row(id:Long,thread:String,role:AiConversationRole,body:String)=AiConversationMessage(id,thread,role,body,null,null,id,null,null)
        cache.sync(listOf(row(1,"unexpected",AiConversationRole.USER,"Foreign workspace confidential exemplar"),
            row(2,"expected",AiConversationRole.USER,"Invoice task"),
            row(3,"expected",AiConversationRole.ASSISTANT,"EARLIER VERIFIED ANSWER\n"+"z".repeat(7000)+"\nEnd of earlier answer marker")),null)
        val context=selectTaskContext(cache.taskContextRecords("Use immediately previous assistant reply as reference"),"",
            "Use immediately previous assistant reply as reference",CHAT_OPTIONAL_MEMORY_BYTES)
        assertTrue(context.layers.recent.contains("EARLIER VERIFIED ANSWER"))
        assertTrue(context.layers.recent.contains("End of earlier answer marker"))
        assertFalse(context.layers.wireText().contains("Foreign workspace"))
        assertTrue(context.optionalBytes<=CHAT_OPTIONAL_MEMORY_BYTES)
    }

    @Test fun currentTypedRequirementsAndExplicitSkillRemainAfterLongReferenceCompaction()=runBlocking{
        val typed="Plan only: preserve the existing adapter. "+ "important ".repeat(750)+"\nNever touch release signing."
        val required=typed+"\nExplicit chosen skill: Mandatory constraint"
        val request=typed+"\nReference file sample.kt\n"+"x".repeat(12000)+"\nExplicit chosen skill: Mandatory constraint"
        val host=ChatAccess(null,"project",{error("No workspace execution allowed")},{},recall={"previous message"})
        val captured=mutableListOf<String>()
        val result=toolTurn(request,setOf(ChatTool.RECALL),"Fixture",host,{_,_,_->true},{},
            requiredCurrentRequest=required) { prompt->
            captured+=prompt
            if(captured.size==1)"""ASTRA_TOOL {"name":"RECALL","input":"#request@0"}""" else "done"
        }
        assertEquals("done",result)
        assertTrue(captured.first().contains(request))
        assertTrue(captured.last().contains(required))
        assertFalse(captured.last().contains("x".repeat(9000)))
        assertTrue(captured.last().contains("RECALL #request@0"))
        val ref=TurnReference("A😀B"+"x".repeat(6000),{"other"}, "Typed requirement")
        assertTrue(ref.read("#request@2").startsWith("😀B"))
    }

    @Test fun plannerFindsRelevantDeepDeclarationsWithoutUnrelatedOrProtectedFiles(){
        val related="src/domain/InvoiceService.kt"
        val source=(1..250).joinToString("\n"){"// ordinary filler line $it"}+"\nfun calculateInvoiceTotal(): Int = 42\n"
        val unrelated="src/Misc.kt"
        val sources=linkedMapOf(related to source,unrelated to "fun randomHelper() = 7",
            "../outside.kt" to "fun calculateInvoiceTotal() = -1",
            "key.properties" to "calculateInvoiceTotal credential material",
            "src/test/InvoiceTest.kt" to "fun testInvoiceTotal() = calculateInvoiceTotal()")
        val evidence=buildTaskSourceEvidence("Fix calculateInvoiceTotal",sources,null)
        assertTrue(evidence.selectedPaths.contains(related))
        assertFalse(evidence.selectedPaths.contains(unrelated))
        assertTrue(evidence.excerpts.contains("251: fun calculateInvoiceTotal"))
        assertTrue(evidence.excerpts.contains(contentId(source.toByteArray()).take(12)))
        assertFalse(evidence.paths.contains("../outside.kt"))
        assertFalse(evidence.paths.contains("key.properties"))
        assertFalse(evidence.excerpts.contains("credential material"))
        assertTrue(evidence.bytes<=9*1024)
        val withoutMatch=buildTaskSourceEvidence("unrelated zebra",mapOf(unrelated to "fun randomHelper()=7"),null)
        assertEquals("",withoutMatch.excerpts)
        assertTrue(withoutMatch.paths.contains(unrelated))
    }

    @Test fun matchingTwinStatusDeltaUsesExactSavedBytesAndNeverLeaksSource(){
        val path="app/src/main/java/Invoice.kt"
        val old=mapOf(path to "class InvoiceService { val neverSendRaw = \"OLD_RAW_MARKER\" }")
        val current=mapOf(path to "class InvoiceService { val neverSendRaw = \"NEW_RAW_MARKER\" }")
        val previousHash=contentId(old.getValue(path).toByteArray())
        val twin=DigitalTwinSnapshot(1,sourceFingerprint(knowledgeEligible(old)),
            listOf(TwinFile(path,previousHash,listOf(TwinFact(TwinKind.SYMBOL,"class InvoiceService",1)),emptyList())),
            emptyList(),DevelopmentContextGraph(),1,0)
        val index=WorkspaceKnowledgeIndex(1,twin.source,1,listOf(KnowledgeFact("symbol","class InvoiceService · line 1",path)))
        val meta=taskProjectMetadata("InvoiceService",index,twin,current)
        assertTrue(meta.sourceVerified)
        assertEquals(1,meta.changedPaths)
        val selected=selectTaskContext(meta.records,"","InvoiceService",DEVELOPMENT_OPTIONAL_MEMORY_BYTES)
        val wire=selected.layers.wireText()
        assertTrue(wire.contains("saved text differs"))
        assertTrue(wire.contains(previousHash.take(12)))
        assertTrue(wire.contains(contentId(current.getValue(path).toByteArray()).take(12)))
        assertFalse(wire.contains("OLD_RAW_MARKER"))
        assertFalse(wire.contains("NEW_RAW_MARKER"))
        assertEquals(1,Regex("class InvoiceService").findAll(wire).count())
        val noLive=taskProjectMetadata("InvoiceService",null,twin,null)
        assertFalse(noLive.sourceVerified)
        assertEquals(0,noLive.changedPaths)
        assertTrue(noLive.records.any{it.body.contains("live bytes unverified")})
        val blocked=taskProjectMetadata("InvoiceService",null,null,current)
        assertTrue(blocked.records.isEmpty())
        val absent=taskProjectMetadata("InvoiceService",null,twin,mapOf("Other.kt" to "val something=1"))
        assertTrue(absent.records.any{it.body.contains("do not assume deleted")})
    }
}
