package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Composable
internal fun Bench.automaticLocalTestPanel(){
    val pageScope=rememberCoroutineScope()
    var settings by remember(run.workspace){mutableStateOf<Map<String,String>>(emptyMap())}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    val active=settings["enabled"]=="yes"
    LaunchedEffect(run.workspace){
        try{settings=withContext(Dispatchers.IO){run.records.read(offlineTestWatchSlot)};loaded=true}
        catch(e:CancellationException){throw e}catch(_:Exception){report="Local test watch record unavailable"}
    }
    // The user's explicit approval is bound to this project's exact
    // conservative test command plan. A changed scope or permission revocation
    // stops the watch. No scheduler executes while this page is disposed.
    LaunchedEffect(run.workspace,active,loaded){
        if(!loaded||!active)return@LaunchedEffect
        while(isActive){
            delay(60_000)
            if(!idle || run.dirty())continue
            val current=try{withContext(Dispatchers.IO){run.records.read(offlineTestWatchSlot)}}catch(e:CancellationException){throw e}catch(_:Exception){break}
            if(current["enabled"]!="yes")break
            val scope=current["scope"].orEmpty()
            if(!run.testWatchAllowed(scope,scope) || current["phase"]=="RUNNING"){
                val next=current+mapOf("enabled" to "no","phase" to "PAUSED","reason" to "Permission, Plan mode, or interrupted execution requires review")
                withContext(Dispatchers.IO){run.records.save(offlineTestWatchSlot,next)}
                settings=next;break
            }
            try{
                val files=run.readSources()
                if(!idle || run.dirty())continue
                val next=OfflineTestBaseline.from(files)
                val old=withContext(Dispatchers.IO){OfflineTestBaseline.decode(run.records.read("offline-test-watch-baseline"))}
                val changed=old.changed(next)
                if(changed.isEmpty())continue
                val gradleVersion=pocketGradleVersion(files["gradle/wrapper/gradle-wrapper.properties"].orEmpty())
                val plan=affectedOfflineTests(changed,files.keys,gradleVersion)
                // Exact multiline scripts are stored in a strict JSON array,
                // never split into individual command lines.
                val allowed=decodeOfflineTestScope(scope).toSet()
                if(plan.any{it !in allowed}){
                    val pause=current+mapOf("enabled" to "no","phase" to "PAUSED","reason" to "Affected module or toolchain changed; review scope again")
                    withContext(Dispatchers.IO){run.records.save(offlineTestWatchSlot,pause)}
                    settings=pause;break
                }
                if(plan.isEmpty()){
                    withContext(Dispatchers.IO){run.records.save("offline-test-watch-baseline",next.hashes)}
                    continue
                }
                run.launchSystem(pageScope,"Automatic affected local tests",AstraSystem.CORE){
                    val latest=withContext(Dispatchers.IO){records.read(offlineTestWatchSlot)}
                    require(latest["enabled"]=="yes" && latest["scope"]==scope && testWatchAllowed(scope,latest["scope"].orEmpty()))
                    require(OfflineTestBaseline.from(readSources())==next){"Source changed before tests; next scan will review fresh data"}
                    withContext(Dispatchers.IO){records.save(offlineTestWatchSlot,latest+mapOf("phase" to "RUNNING","changed" to changed.size.toString(),"time" to System.currentTimeMillis().toString()))}
                    try{
                        var passed=true
                        for(cmd in plan){
                            check(testWatchAllowed(scope,scope)){"Permission revoked"}
                            check(OfflineTestBaseline.from(readSources())==next){"Source or pinned wrapper requirement changed before test."}
                            val observed=command(cmd)
                            if(!observed.ok){passed=false;break}
                        }
                        val same=OfflineTestBaseline.from(readSources())==next && !dirty()
                        val done=latest+mapOf("phase" to if(passed&&same)"PASSED" else "FAILED","changed" to changed.size.toString(),
                            "time" to System.currentTimeMillis().toString(),"reason" to if(same)"Observed command exit status" else "Source changed during checks; no verified pass")
                        withContext(Dispatchers.IO){
                            if(same)records.save("offline-test-watch-baseline",next.hashes)
                            records.save(offlineTestWatchSlot,done)
                        }
                        settings=done
                        report="Automatic local tests: "+done["phase"]+" · "+changed.size+" changed eligible files."
                    }catch(e:Exception){
                        val pause=latest+mapOf("phase" to "PAUSED","enabled" to "no","reason" to "Interrupted or rejected; review before retry")
                        withContext(NonCancellable+Dispatchers.IO){records.save(offlineTestWatchSlot,pause)}
                        settings=pause;throw e
                    }
                }
            }catch(e:CancellationException){throw e}catch(_:Exception){
                val pause=current+mapOf("enabled" to "no","phase" to "PAUSED","reason" to "Unable to discover safe affected tests")
                withContext(Dispatchers.IO){run.records.save(offlineTestWatchSlot,pause)}
                settings=pause;break
            }
        }
    }
    SectionHeading("Automatic affected local tests")
    Note("Foreground Automation screen only. Scope reviewed exact module-level Gradle offline tests or existing Python/npm test commands. User project tests are trusted executable code and may still use the device network; enable airplane mode for a hard offline run. Needs automatic terminal permission, stops on revocation, Plan mode, scope change or interruption. No replay of a running process.")
    if(!loaded)return
    Note((if(active)"Enabled" else "Disabled")+" · "+settings["phase"].orEmpty()+" "+settings["reason"].orEmpty())
    operatingTask(AstraSystem.CORE,if(active)"Disable automatic affected tests" else "Review and enable automatic tests"){
        if(active){
            val next=settings+mapOf("enabled" to "no","phase" to "DISABLED")
            withContext(Dispatchers.IO){records.save(offlineTestWatchSlot,next)};settings=next
            "Automatic tests disabled."
        }else{
            require(testWatchAllowed("review","review")){"Use a saved private project with automatic terminal permission and Plan mode off."}
            val sources=readSources()
            val gradleVersion=pocketGradleVersion(sources["gradle/wrapper/gradle-wrapper.properties"].orEmpty())
            val commands=affectedOfflineTests(sources.keys,sources.keys,gradleVersion).distinct()
            require(commands.isNotEmpty()){"No supported test plan detected."}
            val exact=encodeOfflineTestScope(commands)
            check(gate.review("Enable exact automatic local test scope?",commands.joinToString("\n\n")+"\nRuns only after changed saved eligible source while this screen is open and idle. Gradle uses exact installed pinned distribution directly, no wrapper bootstrap. Trusted tests can have local or network side effects. Disable at any time.","Enable"))
            val baseline=OfflineTestBaseline.from(sources)
            check(OfflineTestBaseline.from(readSources())==baseline&&testWatchAllowed(exact,exact)){"Source or permission changed during review"}
            val next=mapOf("enabled" to "yes","scope" to exact,"phase" to "READY","time" to System.currentTimeMillis().toString())
            withContext(Dispatchers.IO){records.save("offline-test-watch-baseline",baseline.hashes);records.save(offlineTestWatchSlot,next)}
            settings=next
            "Automatic local test scope enabled."
        }
    }
}
