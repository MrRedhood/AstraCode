package com.astracode.app

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.*

@Composable
internal fun Bench.sharedWheelPoolPanel(stagePython:(String)->Unit){
    var open by remember{mutableStateOf(false)}
    var identity by remember(run.workspace){mutableStateOf<WheelPoolIdentity?>(null)}
    var receipt by remember(run.workspace){mutableStateOf<WheelPoolReceipt?>(null)}
    var environmentPath by remember(run.workspace){mutableStateOf("")}
    var fetching by remember(run.workspace){mutableStateOf(false)}
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Close shared Python dependencies" else "Shared verified dependency pool")}
    if(!open)return
    Note("Reuse immutable verified Python wheels across private projects only when exact hashed requirements.txt and local Python implementation/version/ABI/platform match. Supports fully pinned public wheel requirements with SHA-256 hashes for every package/dependency; no source builds or private registry credentials. Download online once, then install from verified shared local pool offline into a new project-specific venv. Requires compatible installed Python/pip/venv; no sharing arbitrary unverified dependencies.")
    task("Inspect matching dependency pool"){
        require(ChatTool.READ in enabled())
        val raw=requireNotNull(withContext(Dispatchers.IO){projectText(storage,"requirements.txt")}){"Save pinned requirements.txt first."}
        val names=validateWheelRequirements(raw)
        val result=command(wheelPoolProbe(),privateOutput=true);check(result.ok)
        val observed=parseWheelPoolIdentity(result.text)
        require(observed.lock==contentId(raw.toByteArray())){"Lock file changed or local runner differs."}
        identity=observed
        receipt=withContext(Dispatchers.IO){ProjectRecords(app,"astracode-shared-wheel-pool").read("receipts")[observed.key]?.let{WheelPoolReceipt.decode(it)}}
        if(receipt==null)"No shared pool for this exact lock/runtime ("+names.size+" pinned names)." else "Matching private shared pool receipt found."
    }
    if(fetching&&run.active){
        OpaqueToolProgress("Downloading Python dependency wheels","The pinned wheel acquisition script does not expose a single trustworthy total. Cancel the acquisition; retry requires reviewing the exact lock again.")
        TextButton(run::cancel){Text("Cancel wheel download")}
    }
    identity?.let{exact->
        Note("Lock SHA "+exact.lock.take(16)+" · runtime "+exact.runtime.take(16)+" · shared key "+exact.key.take(16))
        if(receipt==null)task("Review download reusable dependency wheels"){
            val raw=requireNotNull(withContext(Dispatchers.IO){projectText(storage,"requirements.txt")})
            validateWheelRequirements(raw);require(contentId(raw.toByteArray())==exact.lock)
            val global=ProjectRecords(app,"astracode-shared-wheel-pool")
            val prior=withContext(Dispatchers.IO){global.read("receipts")}
            require(prior.size<20){"Shared local pool already records 20 compatible sets."}
            check(gate.review("Download verified public Python dependency wheels?",
                "Exact lock SHA "+exact.lock+"\nCompatibility SHA "+exact.runtime+". Download pinned wheel dependency closure from public PyPI; every dependency needs listed exact hashes. Private pool may consume up to 1 GiB. No project files or environment changed.","Download wheels"))
            fetching=true
            val result=try{commandOnline(wheelPoolDownload(exact),privateOutput=true)}finally{fetching=false}
            check(result.ok){"Wheel download failed, source wheels required, hashes missing or pool limit exceeded."}
            val saved=wheelPoolReceipt(result.text,exact,System.currentTimeMillis())
            withContext(Dispatchers.IO){global.save("receipts",prior+(exact.key to saved.encode()))}
            receipt=saved
            "Verified "+saved.count+" wheel files cached in the shared private runtime pool."
        }
    }
    receipt?.let{pool->
        Note(pool.count.toString()+" verified wheel files · SHA inventory "+pool.manifest)
        task("Review create isolated venv offline from pool"){
            val raw=requireNotNull(withContext(Dispatchers.IO){projectText(storage,"requirements.txt")})
            validateWheelRequirements(raw);require(contentId(raw.toByteArray())==pool.identity.lock)
            val observed=command(wheelPoolProbe(),privateOutput=true);check(observed.ok && parseWheelPoolIdentity(observed.text)==pool.identity)
            val env="astra-"+contentId(workspace.toByteArray()).take(16)+"-"+java.util.UUID.randomUUID().toString().take(8)
            check(gate.review("Install from verified shared pool offline?",
                "Create fresh local Python venv "+env+" for this project. Verify inventory/lock/runtime; pip --no-index and --require-hashes, only binary wheels, dependency consistency check. No network package download, no existing environment replaced.","Create offline environment"))
            val result=command(wheelPoolInstall(pool,env),privateOutput=true)
            check(result.ok){"Offline venv creation or dependency check failed; existing projects unchanged."}
            environmentPath=wheelEnvironmentPath(result.text,env)
            configureBench(mapOf("sharedPythonEnvironment" to environmentPath))
            "Created a fresh isolated project venv from verified shared wheel files."
        }
    }
    val available=environmentPath.ifBlank{cfg["sharedPythonEnvironment"].orEmpty()}
    if(available.isNotBlank()){
        Note("Last local venv: "+available)
        task("Review stage project Python environment"){
            check(gate.review("Stage Python profile path?",available+"\nDraft only. Recheck toolchain and run project tests before relying on it.","Stage Python"))
            stagePython(available)
            "Staged Python profile. Apply separately."
        }
    }
}
