package com.astracode.app

import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal const val IMAGE_ASSET_ENDPOINT="https://api.openai.com/v1/images/generations"
internal val imageAssetModels=listOf("gpt-image-2.6-flare","gpt-image-2.6-sunburst")
internal val imageAssetSizes=listOf("1024x1024","1536x1024","1024x1536")
internal data class ImageAssetRequest(val model:String,val prompt:String,val size:String,val quality:String,val transparent:Boolean) {
    fun payload():String {
        require(model in imageAssetModels && size in imageAssetSizes && quality in setOf("low","medium","high"))
        require(prompt.isNotBlank() && prompt.length<=4000 && cleaned(prompt)==prompt)
        return JSONObject().put("model",model).put("prompt",prompt).put("size",size).put("quality",quality)
            .put("n",1).put("background",if(transparent)"transparent" else "opaque").put("output_format","png")
            .put("stream",false).toString()
    }
}
private const val IMAGE_RESPONSE_LIMIT=6*1024*1024
internal data class ImageAssetResult(val png:ByteArray,val totalTokens:Long?,val outputTokens:Long?)
internal fun parseImageAsset(raw:String):ImageAssetResult {
    val response=ContractJson(raw,IMAGE_RESPONSE_LIMIT).parse() as? Map<*,*> ?:error("Invalid image response.")
    require(response["error"]==null)
    val entries=response["data"] as? List<*> ?:error("No generated image returned.")
    require(entries.size==1)
    val item=entries.single() as? Map<*,*> ?:error("Invalid image entry.")
    val encoded=item["b64_json"] as? String ?:error("Expected inline image bytes; external URL downloads are not enabled.")
    require(encoded.length in 1..IMAGE_RESPONSE_LIMIT)
    val png=Base64.getDecoder().decode(encoded)
    require(png.size<=4*1024*1024) { "Generated PNG exceeds local 4 MiB bound." }
    requireFigmaPng(png)
    val usage=response["usage"] as? Map<*,*>
    fun tokens(key:String)=(usage?.get(key) as? BigDecimal)?.let{runCatching{it.longValueExact()}.getOrNull()}?.takeIf{it>=0}
    return ImageAssetResult(png,tokens("total_tokens"),tokens("output_tokens"))
}
internal fun interface ImageAssetTransport { suspend fun generate(token:String,payload:String):String }
internal val authorizedImageAssetTransport=ImageAssetTransport { token,payload ->
    require(token.length in 1..4096 && token.all{it in '!'..'~'})
    val request=Request.Builder().url(IMAGE_ASSET_ENDPOINT.toHttpUrl()).header("Authorization","Bearer $token")
        .header("Accept","application/json").post(payload.toRequestBody("application/json".toMediaType())).build()
    val call=webClient.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .readTimeout(150,TimeUnit.SECONDS).callTimeout(160,TimeUnit.SECONDS).build().newCall(request)
    cancellableProviderRequest(call::cancel) {
        call.execute().use { response ->
            require(response.isSuccessful) { "Image generation returned HTTP "+response.code+". No automatic retry." }
            val source=requireNotNull(response.body).source()
            require(!source.request(IMAGE_RESPONSE_LIMIT.toLong()+1)) { "Image response exceeded local bound; the provider may still charge for generation." }
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(source.readByteArray())).toString()
        }
    }
}
internal suspend fun generateImageAsset(request:ImageAssetRequest,token:String,transport:ImageAssetTransport=authorizedImageAssetTransport):ImageAssetResult {
    require(token.isNotBlank())
    return parseImageAsset(transport.generate(token,request.payload()))
}
