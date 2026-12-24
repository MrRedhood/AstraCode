package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Composable
internal fun Bench.offlinePackPanel(){
    var open by remember{mutableStateOf(false)}
    var chosen by remember(run.workspace){mutableStateOf<Set<String>>(emptySet())}
    var pack by remember(run.workspace){mutableStateOf<OfflineRuntimePack?>(null)}
    var savedPacks by remember(run.workspace){mutableStateOf<List<OfflineRuntimePack>>(emptyList())}
    var fetching by remember(run.workspace){mutableStateOf(false)}
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Close offline packs" else "Offline development packs")}
    if(!open)return
    Note("Download exact missing supported package groups and all newly required dependencies while online, into a private APT environment pack. Offline installation is supported only on the unchanged package-manager baseline (architecture and installed package state); no upgrades, removals, repository refresh or download during installation. This is not a full Android SDK/Gradle artifact mirror. Choose toolchain packages that are not installed. Requires an authorized compatible local APT runtime and enough storage.")
    PhoneRuntime.packages.filter{group->group.packages.split(' ').all{it in offlinePackageNames()}}.forEach{group->
        val names=group.packages.split(' ').toSet()
        Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
            Checkbox(names.all{it in chosen},{checked->if(!checked)chosen=chosen-names else if((chosen+names).size<=12)chosen=chosen+names},enabled=idle)
            ToolIcon(group.label)
            Text(group.label+" · "+group.packages)
        }
    }
    if(fetching&&run.active){
        OpaqueToolProgress("Downloading offline pack","APT exact-package pack staging does not expose an aggregate total. Cancel discards the active request; retry requires another exact-plan review.")
        TextButton(run::cancel){Text("Cancel pack download")}
    }
    task("Review and download offline pack",chosen.isNotEmpty()){
        val wanted=chosen
        val prior=withContext(Dispatchers.IO){records.read("offline-runtime-packs")}
        require(prior.size<20){"This workspace already records 20 packs. Manage existing local pack files first."}
        check(gate.review("Inspect local package plan?","Simulate selected missing packages: "+wanted.sorted().joinToString()+"; no package installation or repository update.","Inspect"))
        val observed=command(offlineProbe(wanted),privateOutput=true)
        check(observed.ok)
        val baseline=offlineBaseline(observed.text)
        val plan=parseOfflinePlan(wanted,observed.text)
        val id=java.util.UUID.randomUUID().toString().replace("-","")
        check(gate.review("Download exact offline runtime pack?",
            "Writes private APT runtime pack "+id+" to ~/.astracode-offline-packs. Downloads verified repository packages and exact dependencies; may consume substantial storage. No packages installed. Baseline "+baseline+"\n"+plan.toSortedMap().entries.joinToString("\n"){it.key+"="+it.value},"Download pack"))
        val again=command(offlineProbe(wanted),privateOutput=true)
        check(again.ok && offlineBaseline(again.text)==baseline && parseOfflinePlan(wanted,again.text)==plan){"Package baseline or plan changed; download stopped."}
        fetching=true
        val downloaded=try{commandOnline(offlineDownload(id,baseline,plan),privateOutput=true)}finally{fetching=false}
        check(downloaded.ok){"Download or package identity verification failed."}
        val exact=OfflineRuntimePack(id,baseline,offlineManifest(downloaded.text),plan)
        withContext(Dispatchers.IO){records.save("offline-runtime-packs",prior+(id to exact.encode()))}
        pack=exact
        "Downloaded and validated "+plan.size+" package files. Pack ID "+id+". Keep the package-manager baseline unchanged until installing offline."
    }
    task("List saved offline packs"){
        val saved=withContext(Dispatchers.IO){records.read("offline-runtime-packs")}
        savedPacks=saved.values.map{OfflineRuntimePack.decode(it)}
        if(savedPacks.isEmpty())"No recorded pack in this workspace." else "Choose a saved pack receipt; validate against local runtime before use."
    }
    savedPacks.forEach{item->TextButton({pack=item},enabled=idle){Text(item.id.take(12)+" · "+item.packages.keys.sorted().joinToString().take(120))}}
    pack?.let{exact->
        Note("Pack "+exact.id+" · "+exact.packages.size+" files\nBaseline "+exact.baseline+"\nSHA manifest "+exact.manifest)
        Note(exact.packages.toSortedMap().entries.joinToString("\n"){it.key+"="+it.value})
        task("Verify offline installation plan"){
            val simulated=command(offlineInstall(exact,true),privateOutput=true)
            check(simulated.ok){"Pack missing, modified or baseline differs."}
            require(parseAptRecipePlan(exact.packages,simulated.text)==exact.packages){"Offline solver plan differs."}
            "Local package files and exact baseline verified; offline solver selects only the recorded package set. Not installed."
        }
        task("Review and install offline pack"){
            val simulated=command(offlineInstall(exact,true),privateOutput=true)
            check(simulated.ok){"Pack missing, modified or baseline differs."}
            require(parseAptRecipePlan(exact.packages,simulated.text)==exact.packages)
            check(gate.review("Install verified offline package files?",
                "This changes the local APT package-manager environment, not just the project. Exact recorded baseline and file hashes are rechecked; no downloads, upgrades or removals. Package installation is not automatically reversible.\n"+exact.packages.toSortedMap().entries.joinToString("\n"){it.key+"="+it.value},"Install offline"))
            val again=command(offlineInstall(exact,true),privateOutput=true)
            check(again.ok && parseAptRecipePlan(exact.packages,again.text)==exact.packages){"Offline plan changed."}
            val installed=command(offlineInstall(exact,false),privateOutput=true)
            check(installed.ok){"Offline install failed. Check package-manager status; partial external effects may exist."}
            val checkScript="set -eu\n"+exact.packages.toSortedMap().entries.joinToString("\n"){(name,version)->
                "test \"$(dpkg-query -W -f='${'$'}{Version}' "+shellQuote(name)+")\" = "+shellQuote(version)+"; test \"$(dpkg-query -W -f='${'$'}{Status}' "+shellQuote(name)+")\" = 'install ok installed'"
            }
            val verified=command(checkScript,privateOutput=true)
            check(verified.ok){"Install returned success but exact installed package status not verified."}
            "Verified installed exact versions for all "+exact.packages.size+" recorded packages. Test your actual toolchain and project next."
        }
    }
}
