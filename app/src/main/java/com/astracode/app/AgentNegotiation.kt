package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

internal enum class NegotiationChoice { LEFT, RIGHT, MERGE, REJECT }
internal data class NegotiatedPosition(val choice:NegotiationChoice,val reason:String,val patch:ComparisonPatch?){
    init{require(reason.isNotBlank() && reason.length<=1200 && cleaned(reason)==reason && ExternalInstructionGuard.detect(reason).isEmpty());require((choice==NegotiationChoice.MERGE)==(patch!=null))}
}
internal fun negotiationPatch(raw:String,path:String):ComparisonPatch{
    val reply=reviewedComparisonReply("Negotiation",raw)
    val text=if(raw.trimStart().startsWith("diff --git "))raw.trimStart() else reply.patches.singleOrNull() ?:error("One complete diff required.")
    require(!reply.responseClipped && ExternalInstructionGuard.detect(text).isEmpty())
    return validateComparisonPatch(text).also{require(it.paths==setOf(path)){"Both proposals must change only the exact selected source path."}}
}
internal fun parseNegotiationPosition(raw:String,path:String):NegotiatedPosition{
    require(raw.length in 1..10000 && cleaned(raw)==raw)
    val obj=ContractJson(raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()).parse() as? Map<*,*> ?:error("Invalid position")
    require(obj.keys==setOf("choice","reason","patch"))
    val choice=NegotiationChoice.valueOf(obj["choice"] as? String ?:error("Choice missing"))
    val reason=obj["reason"] as? String ?:error("Reason missing")
    val patch=obj["patch"] as? String ?:error("Patch field missing")
    require(choice==NegotiationChoice.MERGE || patch.isBlank())
    return NegotiatedPosition(choice,reason,patch.takeIf{it.isNotBlank()}?.let{negotiationPatch(it,path)})
}
internal fun negotiateSelectedPatch(position:NegotiatedPosition,left:ComparisonPatch,right:ComparisonPatch,evidence:LocalComparisonTestResult,mergeProof:LocalComparisonTestResult?):ComparisonPatch?{
    if(evidence.baselineExit !in 0..1)return null
    return when(position.choice){
    NegotiationChoice.LEFT->left.takeIf{evidence.left=="0"}
    NegotiationChoice.RIGHT->right.takeIf{evidence.right=="0"}
    NegotiationChoice.MERGE->position.patch?.takeIf{mergeProof?.base==evidence.base && mergeProof.baselineExit==evidence.baselineExit && mergeProof.left=="0" && mergeProof.right=="0"}
    NegotiationChoice.REJECT->null
    }
}
