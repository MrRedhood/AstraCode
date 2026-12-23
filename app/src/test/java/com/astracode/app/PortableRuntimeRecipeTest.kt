package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class PortableRuntimeRecipeTest {
    @Test fun recipeRoundTripsAndDifferentManifestOrPackagePreventsVerifiedRestore() {
        val files=mapOf("package.json" to """{"engines":{"node":">=20","npm":"^10"}}""","package-lock.json" to "{}")
        val req=runtimeRequirements(detectRuntimeCandidates(files).single(),files)
        val obs=parseRecipeObservation("ASTRA_PLATFORM:Linux/aarch64\nASTRA_RUNTIME:node\nASTRA_RUNTIME:npm\nASTRA_VERSION:node:v20.3.0\nASTRA_VERSION:npm:10.2.0\nASTRA_APT:yes\nASTRA_PACKAGE:nodejs-lts:20.3.0")
        val recipe=makeRuntimeRecipe(req,files,obs,"npm ci && npm run build","npm test","dist/index.html")
        assertEquals(recipe,RuntimeRecipe.decode(recipe.encode()))
        assertTrue(compareRuntimeRecipe(recipe,req,files,obs).issues.isEmpty())
        assertFalse(compareRuntimeRecipe(recipe,req,files+("package-lock.json" to "{ }"),obs).sameInputs)
        assertEquals(mapOf("nodejs-lts" to "20.3.0"),compareRuntimeRecipe(recipe,req,files,obs.copy(packages=emptyMap())).missingPackages)
        assertEquals(setOf("nodejs-lts"),compareRuntimeRecipe(recipe,req,files,obs.copy(packages=mapOf("nodejs-lts" to "21.0"))).conflictingPackages)
        assertTrue(runCatching{recipe.copy(compile="TOKEN=secret npm ci").encode()}.isFailure)
        assertTrue(recipeProbe(req).contains("\${Version}"))
    }
    @Test fun aptRestoreRequiresCompleteNoUpgradeExactVersionPlan() {
        val requested=mapOf("nodejs-lts" to "20.3.0")
        val plan="0 upgraded, 2 newly installed, 0 to remove and 3 not upgraded.\nInst libuv (1.45.0 repo [aarch64])\nInst nodejs-lts (20.3.0 repo [aarch64])\nConf libuv (1.45.0 repo [aarch64])"
        assertEquals(mapOf("libuv" to "1.45.0","nodejs-lts" to "20.3.0"),parseAptRecipePlan(requested,plan))
        assertTrue(aptRecipeCommand(requested,true).startsWith("LC_ALL=C apt-get -s --no-upgrade --no-remove install"))
        assertTrue(runCatching{parseAptRecipePlan(requested,plan.replace("0 upgraded","1 upgraded"))}.isFailure)
        assertTrue(runCatching{parseAptRecipePlan(requested,plan.replace("Inst libuv (","Inst libuv [old] ("))}.isFailure)
        assertTrue(runCatching{parseAptRecipePlan(requested,plan.lines().drop(1).joinToString("\n"))}.isFailure)
        assertTrue(runCatching{parseAptRecipePlan(requested,plan.replace("20.3.0 repo","20.4.0 repo"))}.isFailure)
    }
}
