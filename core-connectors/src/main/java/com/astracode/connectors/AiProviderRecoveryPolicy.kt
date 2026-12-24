package com.astracode.connectors

/** Never interpret an exhausted quota, rate limit, or policy denial as permission to change provider. */
fun restrictedProviderFailure(error:AiProviderRequestException):Boolean {
    if(error.restrictedFailure||error.statusCode in setOf(401,403,429))return true
    val reason=error.message.orEmpty().lowercase()
    return listOf("quota","rate limit","rate_limit","rate-limit","billing","payment","credit balance",
        "authentication","authorization","forbidden","policy","safety","usage limit","insufficient credits","insufficient_quota").any { it in reason }
}

/** A response-stream error is not an initial HTTP response; never silently replay it elsewhere. */
fun providerOutageFallbackAllowed(error:AiProviderRequestException):Boolean =
    error.initialHttpFailure && error.retryable && error.statusCode in setOf(502,503,504) && !restrictedProviderFailure(error)

fun sameProviderRetryAllowed(error:AiProviderRequestException):Boolean =
    error.initialHttpFailure && error.retryable && !restrictedProviderFailure(error) &&
        (error.statusCode in setOf(408,409,425) || (error.statusCode ?:0) in 500..599)
