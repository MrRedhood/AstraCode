package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

class PluginMarketplaceTest {
    @Test fun approvedOriginAndExactDownloadedManifestDigestAreRequired() {
        val pkg=pluginSdkSample()
        val bytes=pkg.encode().toByteArray()
        val entry=JSONObject().put("id",pkg.id).put("version",pkg.version.toString()).put("description","Fixture")
            .put("manifestUrl","https://example.org/plugin.json").put("sha256",contentId(bytes))
        fun catalog()=JSONObject().put("format","astra-marketplace-1").put("entries",JSONArray().put(entry)).toString()
        val origin=pluginCatalogUrl("https://example.org/catalog.json")
        val parsed=parsePluginCatalog(catalog(),origin).single()
        assertEquals(pkg,verifyCatalogPackage(parsed,bytes))
        assertTrue(runCatching { verifyCatalogPackage(parsed,bytes+1.toByte()) }.isFailure)
        assertTrue(runCatching { verifyCatalogPackage(parsed.copy(id="different"),bytes) }.isFailure)
        entry.put("manifestUrl","https://different.example/plugin.json")
        assertTrue(runCatching { parsePluginCatalog(catalog(),origin) }.isFailure)
        entry.put("manifestUrl","https://example.org/plugin.json?token=secret")
        assertTrue(runCatching { parsePluginCatalog(catalog(),origin) }.isFailure)
        assertTrue(runCatching { pluginCatalogUrl("http://example.org/catalog.json") }.isFailure)
        assertTrue(runCatching { pluginCatalogUrl("https://127.0.0.1/catalog.json") }.isFailure)
    }
    @Test fun offlineBundledPackagesAreValidatedAndDistinct() {
        val packages=bundledPluginPackages()
        assertEquals(3,packages.size)
        val graph=packages.associate { it.id to InstalledAstraPlugin(it) }
        validatePluginGraph(graph,emptySet())
        assertTrue(packages.flatMap { it.toolDefinitions(false) }.all { !it.enabled })
    }
}
