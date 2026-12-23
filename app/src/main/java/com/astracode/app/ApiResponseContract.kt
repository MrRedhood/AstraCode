package com.astracode.app

import java.math.BigDecimal

private typealias JsonObject = Map<String, Any?>
@Suppress("UNCHECKED_CAST")
private fun obj(value: Any?, label: String): JsonObject =
    value as? Map<String, Any?> ?: throw IllegalArgumentException("$label must be a JSON object.")
private fun str(value: Any?, label: String): String = value as? String ?: error("$label must be text.")
private fun arr(value: Any?, label: String): List<Any?> = value as? List<Any?> ?: error("$label must be an array.")
private fun bool(value: Any?, label: String): Boolean = value as? Boolean ?: error("$label must be true or false.")
private fun decimal(value: Any?, label: String): BigDecimal = value as? BigDecimal ?: error("$label must be a number.")
private fun natural(value: Any?, label: String): Int =
    runCatching { decimal(value, label).intValueExact().also { require(it in 0..524288) } }
        .getOrElse { error("$label must be a bounded non-negative integer.") }

internal data class ContractEvidence(val passed: Boolean, val errors: List<String>)

internal class ApiResponseContract(rawSpec: String, method: String, path: String, private val expected: Int) {
    private val root = obj(ContractJson(rawSpec).parse(), "OpenAPI document")
    private var compiled = 0
    private val schema: Schema
    private val requestSchema: Schema?
    private val requestRequired: Boolean
    private data class Schema(
        val type: String, val nullable: Boolean, val enumeration: List<Any?>?,
        val properties: Map<String, Schema>, val required: Set<String>, val extraAllowed: Boolean, val extraSchema: Schema?,
        val items: Schema?, val minSize: Int?, val maxSize: Int?, val minimum: BigDecimal?, val maximum: BigDecimal?,
        val exclusiveMin: Boolean, val exclusiveMax: Boolean
    )
    init {
        require((root["openapi"] as? String)?.matches(Regex("3\\.0\\.[0-9]+")) == true) { "OpenAPI 3.0 JSON required." }
        require(expected in 100..599 && method in setOf("GET","POST","PUT","PATCH","DELETE") &&
            path.startsWith("/") && !path.startsWith("//") && path.length <= 1000 && path.none { it.isISOControl() || it in "\\?#" }) {
            "Use a documented method, exact path template and status code."
        }
        val operation = obj(obj(obj(root["paths"], "Paths")[path], "Documented path")[method.lowercase()], "Documented method")
        val response = dereference(obj(obj(operation["responses"], "Responses")[expected.toString()], "Exact documented status"), "responses", emptySet())
        val media = obj(obj(response["content"], "Response content")["application/json"], "JSON response")
        schema = compile(obj(media["schema"], "Response schema"), emptySet(), 0)
        val request = if ("requestBody" in operation) dereference(obj(operation["requestBody"], "Request body"), "requestBodies", emptySet()) else null
        requestRequired = request?.let { if ("required" in it) bool(it["required"], "Required request body") else false } ?: false
        requestSchema = request?.let {
            val requestMedia = obj(obj(it["content"], "Request content")["application/json"], "JSON request")
            compile(obj(requestMedia["schema"], "Request schema"), emptySet(), 0)
        }
    }

    private fun target(reference: String, section: String): JsonObject {
        val prefix = "#/components/$section/"
        require(reference.startsWith(prefix)) { "Only local OpenAPI component references are supported." }
        val raw = reference.removePrefix(prefix)
        require(raw.isNotEmpty() && '/' !in raw && !Regex("~(?![01])").containsMatchIn(raw)) { "Invalid local component reference." }
        val name = raw.replace("~1", "/").replace("~0", "~")
        return obj(obj(obj(root["components"], "Components")[section], "Component section")[name], "Referenced component")
    }
    private fun dereference(value: JsonObject, section: String, seen: Set<String>): JsonObject {
        if (!value.containsKey("\$ref")) return value
        require(value.keys == setOf("\$ref")) { "Reference siblings are unsupported." }
        val name = str(value["\$ref"], "Reference")
        require(name !in seen && seen.size < 24) { "Cyclic or too deep component reference." }
        return dereference(target(name, section), section, seen + name)
    }
    private fun compile(value: JsonObject, seen: Set<String>, depth: Int): Schema {
        require(depth <= 32 && ++compiled <= 3000) { "Schema complexity exceeds verification limit." }
        if ("\$ref" in value) {
            require(value.keys == setOf("\$ref")) { "Reference siblings are unsupported." }
            val name = str(value["\$ref"], "Schema reference")
            require(name !in seen) { "Recursive schema reference is unsupported." }
            return compile(target(name, "schemas"), seen + name, depth + 1)
        }
        val common = setOf("type","nullable","enum","title","description","example","default","deprecated","externalDocs")
        val type = str(value["type"], "Schema type")
        val specific = when (type) {
            "object" -> setOf("properties","required","additionalProperties","minProperties","maxProperties")
            "array" -> setOf("items","minItems","maxItems")
            "string" -> setOf("minLength","maxLength")
            "integer","number" -> setOf("minimum","maximum","exclusiveMinimum","exclusiveMaximum")
            "boolean" -> emptySet()
            else -> error("Unsupported schema type.")
        }
        require(value.keys.all { it in common || it in specific || it.startsWith("x-") }) {
            "Unsupported schema keyword. This test cannot establish compatibility."
        }
        val properties = if ("properties" in value) obj(value["properties"], "Properties").mapValues {
            compile(obj(it.value, "Property schema"), seen, depth + 1)
        } else emptyMap()
        val required = if ("required" in value) arr(value["required"], "Required properties").map { str(it, "Required property") }.toSet() else emptySet()
        val extra = value["additionalProperties"]
        val extraAllowed = if ("additionalProperties" !in value) true else when (extra) {
            is Boolean -> extra
            is Map<*, *> -> true
            else -> error("Invalid additionalProperties schema.")
        }
        val extraSchema = if (extra is Map<*, *>) compile(obj(extra, "Additional property schema"), seen, depth + 1) else null
        val items = if (type == "array") compile(obj(value["items"], "Array item schema"), seen, depth + 1) else null
        val minKey = when (type) { "object" -> "minProperties"; "array" -> "minItems"; "string" -> "minLength"; else -> "" }
        val maxKey = when (type) { "object" -> "maxProperties"; "array" -> "maxItems"; "string" -> "maxLength"; else -> "" }
        val minSize = if (minKey in value) natural(value[minKey], "Minimum size") else null
        val maxSize = if (maxKey in value) natural(value[maxKey], "Maximum size") else null
        require(minSize == null || maxSize == null || minSize <= maxSize) { "Invalid size limits." }
        val minimum = if ("minimum" in value) decimal(value["minimum"], "Minimum") else null
        val maximum = if ("maximum" in value) decimal(value["maximum"], "Maximum") else null
        require(minimum == null || maximum == null || minimum <= maximum) { "Invalid numeric limits." }
        val exclusiveMin = if ("exclusiveMinimum" in value) bool(value["exclusiveMinimum"], "Exclusive minimum") else false
        val exclusiveMax = if ("exclusiveMaximum" in value) bool(value["exclusiveMaximum"], "Exclusive maximum") else false
        require(!exclusiveMin || minimum != null); require(!exclusiveMax || maximum != null)
        val enumeration = if ("enum" in value) arr(value["enum"], "Enum").also { require(it.isNotEmpty() && it.size <= 1000) } else null
        return Schema(type, if ("nullable" in value) bool(value["nullable"], "Nullable") else false,
            enumeration, properties, required, extraAllowed, extraSchema, items, minSize, maxSize, minimum, maximum, exclusiveMin, exclusiveMax)
    }

    fun verifyRequest(body: String?): ContractEvidence {
        if (body == null) return ContractEvidence(!requestRequired,
            if (requestRequired) listOf("Required JSON request fixture was not provided.") else emptyList())
        val expectedSchema = requestSchema ?: return ContractEvidence(false, listOf("No JSON request body is documented."))
        return verifyBody(expectedSchema, body, "request")
    }

    fun verify(status: Int, body: String, request: String? = null): ContractEvidence {
        val requestEvidence = verifyRequest(request)
        val responseEvidence = if (status != expected) ContractEvidence(false, listOf("Expected HTTP $expected, observed $status."))
            else verifyBody(schema, body, "response")
        return ContractEvidence(requestEvidence.passed && responseEvidence.passed, (requestEvidence.errors + responseEvidence.errors).take(25))
    }

    private fun verifyBody(bodySchema: Schema, body: String, rootPath: String): ContractEvidence {
        val parsed = try { ContractJson(body).parse() } catch (_: IllegalArgumentException) {
            return ContractEvidence(false, listOf("$rootPath was not valid bounded JSON."))
        }
        val errors = mutableListOf<String>()
        var checked = 0
        var enumCompared = 0
        fun equal(a: Any?, b: Any?): Boolean {
            require(++enumCompared <= 100_000) { "Response enum comparison budget exceeded." }
            return when {
                a is BigDecimal && b is BigDecimal -> a.compareTo(b) == 0
                a is List<*> && b is List<*> -> a.size == b.size && a.indices.all { equal(a[it], b[it]) }
                a is Map<*, *> && b is Map<*, *> -> a.keys == b.keys && a.keys.all { equal(a[it], b[it]) }
                else -> a == b
            }
        }
        fun check(s: Schema, v: Any?, path: String) {
            if (errors.size >= 25) return
            require(++checked <= 40_000) { "Response verification budget exceeded." }
            fun fail(message: String) { errors += "$path: $message" }
            if (s.enumeration != null && s.enumeration.none { equal(it, v) }) fail("not a documented enum value")
            if (v == null) { if (!s.nullable) fail("null is not allowed"); return }
            val typed = when (s.type) {
                "object" -> v is Map<*, *>
                "array" -> v is List<*>
                "string" -> v is String
                "number" -> v is BigDecimal
                "integer" -> v is BigDecimal && v.stripTrailingZeros().scale() <= 0
                "boolean" -> v is Boolean
                else -> false
            }
            if (!typed) { fail("expected ${s.type}"); return }
            val size = when (v) {
                is Map<*, *> -> v.size
                is List<*> -> v.size
                is String -> v.codePointCount(0, v.length)
                else -> null
            }
            if (size != null) {
                if (s.minSize != null && size < s.minSize) fail("below minimum size")
                if (s.maxSize != null && size > s.maxSize) fail("above maximum size")
            }
            if (v is BigDecimal) {
                if (s.minimum != null && (v < s.minimum || s.exclusiveMin && v.compareTo(s.minimum) == 0)) fail("below numeric minimum")
                if (s.maximum != null && (v > s.maximum || s.exclusiveMax && v.compareTo(s.maximum) == 0)) fail("above numeric maximum")
            }
            if (v is Map<*, *>) {
                s.required.forEach { if (!v.containsKey(it) && errors.size < 25) fail("required property absent") }
                v.forEach { (key, child) ->
                    val known = (key as? String)?.let { s.properties[it] }
                    if (known != null) check(known, child, "$path.${cleaned(key.toString()).take(70)}".take(500))
                    else if (s.extraSchema != null) check(s.extraSchema, child, "$path.<extra>".take(500))
                    else if (!s.extraAllowed && errors.size < 25) fail("undocumented additional property")
                }
            }
            if (v is List<*>) v.forEachIndexed { i, child -> check(requireNotNull(s.items), child, "$path[$i]".take(500)) }
        }
        check(bodySchema, parsed, rootPath)
        return ContractEvidence(errors.isEmpty(), errors.take(25))
    }
}
