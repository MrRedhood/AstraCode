package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class EnvironmentProfilesTest {
    @Test fun profilesRoundTripAndSelectedEnvironmentOnly() {
        val config=EnvironmentConfig(mapOf("ASTRA_CFG_ORIGIN" to "https://staging.example"),mapOf("ASTRA_SECRET_API" to "ASTRA_SECRET_LOCAL_API"))
        val profiles=EnvironmentProfiles(mapOf(
            FlagEnvironment.DEVELOPMENT to EnvironmentConfig(mapOf("ASTRA_CFG_ORIGIN" to "https://dev.example")),
            FlagEnvironment.STAGING to config,FlagEnvironment.PRODUCTION to EnvironmentConfig()),FlagEnvironment.STAGING)
        val settings=mapOf(ENV_PROFILE_KEY to profiles.encode(),ENV_ACTIVE_KEY to "STAGING")
        assertEquals(profiles,EnvironmentProfiles.read(settings))
        val script=envScript(settings)
        assertTrue(script.contains("export ASTRA_CFG_ORIGIN='https://staging.example'"))
        assertFalse(script.contains("dev.example"))
        assertFalse(script.contains("ASTRA_SECRET"))
        val privateScript=config.privateReferencesScript()
        assertTrue(privateScript.contains("ASTRA_SECRET_LOCAL_API"))
        assertTrue(privateScript.contains("export ASTRA_SECRET_API"))
        assertTrue(privateScript.contains("exit 1"))
        assertFalse(privateScript.contains("https://staging.example"))
    }
    @Test fun publicValuesAreShellQuotedAndSecretFieldsAreRefOnly() {
        val config=EnvironmentConfig(mapOf("ASTRA_CFG_VALUE" to "a'; echo literal; \$(noop)"))
        assertEquals("export ASTRA_CFG_VALUE="+shellQuote("a'; echo literal; \$(noop)")+"\n",config.publicScript())
        assertTrue(runCatching { EnvironmentConfig(mapOf("PATH" to "/other")).validate() }.isFailure)
        assertTrue(runCatching { EnvironmentConfig(mapOf("ASTRA_CFG_API_KEY" to "not allowed")).validate() }.isFailure)
        assertTrue(runCatching { EnvironmentConfig(mapOf("ASTRA_CFG_ORIGIN" to "https://user:secret@example")).validate() }.isFailure)
        assertTrue(runCatching { EnvironmentConfig(references=mapOf("ASTRA_SECRET_API" to "literal-secret")).validate() }.isFailure)
        assertTrue(runCatching { parseEnvironmentRows("ASTRA_CFG_A=one\nASTRA_CFG_A=two") }.isFailure)
        assertTrue(runCatching { EnvironmentProfiles.read(mapOf(ENV_ACTIVE_KEY to "STAGING")) }.isFailure)
        assertEquals("",projectEnvironmentScript(emptyMap()))
    }
}
