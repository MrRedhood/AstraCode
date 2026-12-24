package com.astracode.app

internal data class PocketContractObservation(val status:Int?,val evidence:ContractEvidence,val schemaDigest:String,val elapsedMillis:Long)

internal fun pocketLocalContract(
    suite:PocketServiceSuite,kind:PocketServiceKind,spec:String,template:String,method:String,path:String,expected:Int,request:String?
):PocketContractObservation{
    require(matchesApiContractPath(template,pocketPath(path))){"Local route must match the documented path template."}
    require(method in setOf("GET","POST","PUT","DELETE") && (request==null||method in setOf("POST","PUT")))
    val contract=ApiResponseContract(spec,method,template,expected)
    val digest=contentId(spec.toByteArray())
    val requestEvidence=contract.verifyRequest(request)
    if(!requestEvidence.passed)return PocketContractObservation(null,requestEvidence,digest,0)
    val start=System.nanoTime()
    val reply=suite.localRequest(kind,method,path,request?.toByteArray()?:byteArrayOf(),"application/json")
    val body=runCatching{
        Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(reply.body)).toString()
    }.getOrNull()
    val evidence=if(reply.status==expected&&(!reply.type.startsWith("application/json;")||body==null))
        ContractEvidence(false,listOf("Expected valid UTF-8 application/json response."))
        else contract.verify(reply.status,body.orEmpty(),request)
    return PocketContractObservation(reply.status,evidence,digest,(System.nanoTime()-start)/1_000_000L)
}
