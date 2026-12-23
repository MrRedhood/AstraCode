package com.astracode.app

internal const val ENV_PROFILE_KEY = "projectEnvironmentProfiles"
internal const val ENV_ACTIVE_KEY = "projectEnvironmentActive"
private val publicVariable = Regex("ASTRA_CFG_[A-Z][A-Z0-9_]{0,60}")
private val secretVariable = Regex("ASTRA_SECRET_[A-Z][A-Z0-9_]{0,60}")
private val secretWords = Regex("(^|_)(TOKEN|PASSWORD|PASSWD|SECRET|API_KEY|PRIVATE_KEY|CREDENTIAL|ACCESS_KEY)(_|$)")

internal data class EnvironmentConfig(val values: Map<String,String> = emptyMap(), val references: Map<String,String> = emptyMap()) {
    fun validate() {
        require(values.size <= 30 && references.size <= 15)
        values.forEach { (key,value) ->
            require(key.matches(publicVariable) && !secretWords.containsMatchIn(key)) { "Use ASTRA_CFG_ names for non-secret settings only." }
            require(value.length <= 512 && value.none { it.isISOControl() } && cleaned(value)==value &&
                !Regex("(?i)[a-z][a-z0-9+.-]*://[^\\s/@]+:[^\\s/@]+@").containsMatchIn(value)) {
                "Settings must be short non-secret single-line values."
            }
        }
        references.forEach { (target,source) ->
            require(target.matches(secretVariable) && source.matches(secretVariable)) {
                "Secret references must be ASTRA_SECRET_ environment variable names, never secret values."
            }
        }
    }
    fun publicScript(): String {
        validate()
        return values.toSortedMap().entries.joinToString("") { (key,value) -> "export $key=${shellQuote(value)}\n" }
    }
    /** Variable names only. Shell exits before a reviewed private command when any inherited value is absent. */
    fun privateReferencesScript(): String {
        validate()
        return buildString {
            // Resolve all source variables before assigning any destination (chains must not mutate later references).
            references.toSortedMap().entries.forEachIndexed { i,(target,source) ->
                appendLine("if [ -z \"\${$source-}\" ]; then printf '%s\\n' 'Missing required secret reference: $target' >&2; exit 1; fi")
                appendLine("_astra_secret_$i=\"\${$source}\"")
            }
            references.toSortedMap().keys.forEachIndexed { i,target ->
                appendLine("export $target=\"\$_astra_secret_$i\"")
                appendLine("unset _astra_secret_$i")
            }
        }
    }
}

internal data class EnvironmentProfiles(
    val profiles: Map<FlagEnvironment,EnvironmentConfig> = FlagEnvironment.entries.associateWith { EnvironmentConfig() },
    val active: FlagEnvironment = FlagEnvironment.DEVELOPMENT
) {
    fun validate() {
        require(profiles.keys == FlagEnvironment.entries.toSet())
        profiles.values.forEach(EnvironmentConfig::validate)
    }
    fun encode(): String {
        validate()
        return org.json.JSONObject().apply {
            FlagEnvironment.entries.forEach { env ->
                val config=profiles.getValue(env)
                put(env.name,org.json.JSONObject().put("values",org.json.JSONObject(config.values.toSortedMap()))
                    .put("references",org.json.JSONObject(config.references.toSortedMap())))
            }
        }.toString()
    }
    fun selected() = profiles.getValue(active)
    companion object {
        @Suppress("UNCHECKED_CAST")
        fun read(settings: Map<String,String>): EnvironmentProfiles {
            val encoded=settings[ENV_PROFILE_KEY]
            if(encoded==null) {
                require(settings[ENV_ACTIVE_KEY]==null) { "Missing environment profile data." }
                return EnvironmentProfiles()
            }
            val root=ContractJson(encoded).parse() as? Map<String,Any?> ?: error("Invalid environment profiles.")
            require(root.keys==FlagEnvironment.entries.map { it.name }.toSet())
            fun stringMap(raw: Any?): Map<String,String> = (raw as? Map<String,Any?> ?: error("Invalid configuration values."))
                .mapValues { it.value as? String ?: error("Configuration values must be text.") }
            val data=FlagEnvironment.entries.associateWith { env ->
                val profile=root[env.name] as? Map<String,Any?> ?: error("Missing environment.")
                require(profile.keys==setOf("values","references"))
                EnvironmentConfig(stringMap(profile["values"]),stringMap(profile["references"]))
            }
            return EnvironmentProfiles(data,FlagEnvironment.valueOf(requireNotNull(settings[ENV_ACTIVE_KEY]))).also { it.validate() }
        }
    }
}

internal fun parseEnvironmentRows(raw: String): Map<String,String> {
    require(raw.length <= 20_000)
    val result=linkedMapOf<String,String>()
    raw.lines().filter { it.isNotBlank() }.forEach { row ->
        require('=' in row) { "Use NAME=value, one per line." }
        val key=row.substringBefore('=').trim()
        val value=row.substringAfter('=')
        require(key !in result) { "Duplicate environment setting." }
        result[key]=value
    }
    return result
}

internal fun projectEnvironmentScript(settings: Map<String,String>): String =
    EnvironmentProfiles.read(settings).selected().publicScript()
