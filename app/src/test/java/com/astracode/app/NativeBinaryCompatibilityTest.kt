package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class NativeBinaryCompatibilityTest {
    private fun elf(bits: Int,machine: Int,little: Boolean=true,type: Int=3): ByteArray {
        val bytes = ByteArray(if (bits == 32) 52 else 64)
        bytes[0] = 127; bytes[1] = 69; bytes[2] = 76; bytes[3] = 70
        bytes[4] = (if (bits == 32) 1 else 2).toByte()
        bytes[5] = (if (little) 1 else 2).toByte(); bytes[6] = 1
        fun set(offset: Int,value: Int,count: Int) {
            repeat(count) { i -> bytes[offset + if (little) i else count-1-i] = (value ushr (8*i)).toByte() }
        }
        set(16,type,2); set(18,machine,2); set(20,1,4); set(if (bits == 32) 40 else 52,bytes.size,2)
        return bytes
    }
    @Test fun comparesClassMachineEndiannessAndTypeWithoutClaimingExecution() {
        val abis = setOf("arm64-v8a","armeabi-v7a")
        assertEquals(true,inspectBinaryArchitecture(elf(64,183),abis).match)
        assertEquals(true,inspectBinaryArchitecture(elf(32,40),abis).match)
        assertEquals(false,inspectBinaryArchitecture(elf(64,62),abis).match)
        assertEquals(false,inspectBinaryArchitecture(elf(64,183,false),abis).match)
        assertEquals(false,inspectBinaryArchitecture(elf(32,183),abis).match)
        assertNull(inspectBinaryArchitecture(elf(64,183,type=1),abis).match)
        assertNull(inspectBinaryArchitecture(elf(64,183).take(15).toByteArray(),abis).match)
        assertNull(inspectBinaryArchitecture("MZfake".toByteArray(),abis).match)
        assertTrue(inspectBinaryArchitecture(elf(64,183),abis).report().contains("not verified"))
    }
    @Test fun rejectsEscapingAndSigningPathsAndReadsOnlyWorkspaceHeader() {
        val root = java.nio.file.Files.createTempDirectory("native-header").toFile().canonicalFile
        try {
            File(root,"bin").writeBytes(elf(64,183)+ByteArray(1024))
            assertEquals("arm64-v8a",inspectWorkspaceBinary(root,"bin",setOf("arm64-v8a")).abi)
            assertTrue(runCatching { inspectWorkspaceBinary(root,"../bin",emptySet()) }.isFailure)
            File(root,"release.keystore").writeBytes(elf(64,183))
            assertTrue(runCatching { inspectWorkspaceBinary(root,"release.keystore",emptySet()) }.isFailure)
            val link = File(root,"link").toPath()
            java.nio.file.Files.createSymbolicLink(link,File(root,"bin").toPath())
            assertTrue(runCatching { inspectWorkspaceBinary(root,"link",emptySet()) }.isFailure)
        } finally { root.deleteRecursively() }
    }
}
