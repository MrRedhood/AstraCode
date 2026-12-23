package com.astracode.app

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.*
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

private const val provenanceAlias="astracode-observed-build-provenance-v1"
private const val provenancePayloadType="application/vnd.in-toto+json"
private const val provenancePredicate="urn:astracode:observed-build:v1"
internal data class ProvenanceSubject(val path:String,val sha256:String)
internal fun provenanceSubjects(record:Map<String,String>):List<ProvenanceSubject>{
    val outputs=requireNotNull(record["Outputs"])
    require(outputs.length in 1..35000)
    val subjects=outputs.lineSequence().filter{it.isNotBlank()}.map{line->
        val path=line.substringBeforeLast(" · ", "")
        val hash=line.substringAfterLast(" · ", "")
        require(hash.matches(Regex("[a-f0-9]{64}")))
        ProvenanceSubject(checkedOutput(path),hash)
    }.toList()
    require(subjects.size in 1..50 && subjects.map{it.path}.distinct().size==subjects.size)
    return subjects
}
internal fun observedBuildStatement(record:Map<String,String>):String{
    val subjects=provenanceSubjects(record)
    val original=JSONObject(buildProvenanceReceipt(record))
    val predicate=JSONObject().put("recorder","AstraCode local observation")
        .put("scope",original.getString("scope"))
        .put("sourceIntegrity",original.getString("sourceIntegrity"))
        .put("observations",original.getJSONObject("evidence"))
        .put("limits","Self-signed device observation, not a trusted remote builder or SLSA level claim. Toolchain output and eligible files are bounded; unobserved dependencies may exist.")
    return JSONObject().put("_type","https://in-toto.io/Statement/v1")
        .put("subject",JSONArray(subjects.map{JSONObject().put("name",it.path).put("digest",JSONObject().put("sha256",it.sha256))}))
        .put("predicateType",provenancePredicate).put("predicate",predicate).toString()
}
private fun dssePae(type:String,payload:ByteArray):ByteArray{
    val label=type.toByteArray(Charsets.UTF_8)
    return "DSSEv1 ".toByteArray()+label.size.toString().toByteArray()+" ".toByteArray()+label+" ".toByteArray()+
        payload.size.toString().toByteArray()+" ".toByteArray()+payload
}
internal fun provenanceKeyId(publicKey:PublicKey)=cacheDigest(publicKey.encoded.inputStream())
internal fun signObservedProvenance(statement:String,privateKey:PrivateKey,publicKey:PublicKey):String{
    require(statement.length in 1..200000)
    val payload=statement.toByteArray(Charsets.UTF_8)
    val signer=Signature.getInstance("SHA256withECDSA")
    signer.initSign(privateKey);signer.update(dssePae(provenancePayloadType,payload))
    val encoder=Base64.getEncoder()
    val keyId=provenanceKeyId(publicKey)
    val envelope=JSONObject().put("payloadType",provenancePayloadType).put("payload",encoder.encodeToString(payload))
        .put("signatures",JSONArray().put(JSONObject().put("keyid",keyId).put("sig",encoder.encodeToString(signer.sign()))))
    return JSONObject().put("format","astracode-dsse-receipt-v1").put("publicKey",encoder.encodeToString(publicKey.encoded))
        .put("fingerprint",keyId).put("envelope",envelope).toString(2)
}
internal data class ProvenanceVerification(val fingerprint:String,val trusted:Boolean,val subjects:List<ProvenanceSubject>)
internal fun verifyObservedProvenance(raw:String,expectedFingerprint:String?=null):ProvenanceVerification{
    require(raw.length in 1..320000)
    require(ContractJson(raw).parse() is Map<*,*>)
    val doc=JSONObject(raw);require(doc.getString("format")=="astracode-dsse-receipt-v1")
    val decoder=Base64.getDecoder()
    val publicKey=KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(decoder.decode(doc.getString("publicKey"))))
    val fingerprint=provenanceKeyId(publicKey)
    require(doc.getString("fingerprint")==fingerprint)
    val envelope=doc.getJSONObject("envelope")
    require(envelope.getString("payloadType")==provenancePayloadType && envelope.getJSONArray("signatures").length()==1)
    val payload=decoder.decode(envelope.getString("payload"));require(payload.size<=240000)
    val signature=envelope.getJSONArray("signatures").getJSONObject(0);require(signature.getString("keyid")==fingerprint)
    val verifier=Signature.getInstance("SHA256withECDSA")
    verifier.initVerify(publicKey);verifier.update(dssePae(provenancePayloadType,payload))
    require(verifier.verify(decoder.decode(signature.getString("sig")))){"Provenance signature invalid."}
    val statementText=Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(payload)).toString()
    require(ContractJson(statementText).parse() is Map<*,*>)
    val statement=JSONObject(statementText)
    require(statement.getString("_type")=="https://in-toto.io/Statement/v1" && statement.getString("predicateType")==provenancePredicate)
    val rows=statement.getJSONArray("subject");require(rows.length() in 1..50)
    val subjects=(0 until rows.length()).map{i->
        val row=rows.getJSONObject(i);val sha=row.getJSONObject("digest").getString("sha256")
        require(sha.matches(Regex("[a-f0-9]{64}")));ProvenanceSubject(checkedOutput(row.getString("name")),sha)
    }
    require(subjects.map{it.path}.distinct().size==subjects.size)
    require(expectedFingerprint==null || fingerprint==expectedFingerprint){"Signature valid for a different key than expected."}
    return ProvenanceVerification(fingerprint,expectedFingerprint!=null,subjects)
}
@Synchronized
internal fun deviceProvenanceKey():KeyPair{
    val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
    if(!store.containsAlias(provenanceAlias)){
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore").apply{
            initialize(KeyGenParameterSpec.Builder(provenanceAlias,KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1")).setDigests(KeyProperties.DIGEST_SHA256).build())
        }.generateKeyPair()
    }
    return KeyPair(requireNotNull(store.getCertificate(provenanceAlias)).publicKey,store.getKey(provenanceAlias,null) as PrivateKey)
}

internal fun existingDeviceProvenanceFingerprint():String?{
    val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
    return store.getCertificate(provenanceAlias)?.publicKey?.let(::provenanceKeyId)
}
