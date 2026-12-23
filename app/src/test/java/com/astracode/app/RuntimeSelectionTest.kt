package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class RuntimeSelectionTest {
    @Test fun detectsActualReactManifestNotAnUnrelatedAndroidDirectory() {
        val ordinary = detectRuntimeCandidates(mapOf("package.json" to "{}","android/notes.md" to "notes"))
        assertEquals(DevProfile.WEB,ordinary.single().profile)
        val react = detectRuntimeCandidates(mapOf("package.json" to """{"dependencies":{"react-native":"1.2"}}""","android/gradlew" to ""))
        assertEquals(DevProfile.REACT,react.single().profile)
        assertNull(selectedRuntime(react,setOf("node","npm")))
        assertEquals(DevProfile.REACT,selectedRuntime(react,react.single().required)?.profile)
    }
    @Test fun doesNotAutoSelectAmbiguousStacksOrUnverifiedRequirements() {
        val mixed = detectRuntimeCandidates(mapOf("package.json" to "{}","pyproject.toml" to "[project]"))
        assertEquals(2,mixed.size)
        assertNull(selectedRuntime(mixed,setOf("node","npm","python")))
        assertEquals(setOf("node","npm"),runtimePresence("ASTRA_RUNTIME:node\nASTRA_RUNTIME:npm\nnoise ASTRA_RUNTIME:python\nASTRA_RUNTIME:evil"))
        assertNull(selectedRuntime(detectRuntimeCandidates(mapOf("package.json" to "{}")),setOf("node")))
    }
}
