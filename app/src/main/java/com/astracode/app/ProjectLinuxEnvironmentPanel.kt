package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.*

@Composable
internal fun Bench.isolatedLinuxPanel(){
    var open by remember{mutableStateOf(false)}
    var dialect by remember(run.workspace){mutableStateOf<LinuxEnvironmentDialect?>(null)}
    var checked by remember(run.workspace){mutableStateOf("")}
    var arch by remember(run.workspace){mutableStateOf("")}
    var commandDraft by remember(run.workspace){mutableStateOf("")}
    var bind by remember(run.workspace){mutableStateOf(false)}
    var snapshots by remember(run.workspace){mutableStateOf<List<LinuxEnvironmentSnapshot>>(emptyList())}
    var selected by remember(run.workspace){mutableStateOf<LinuxEnvironmentSnapshot?>(null)}
    val alias=cfg["linuxEnvironmentAlias"] ?:workspaceLinuxAlias(run.workspace)
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Close isolated Linux environment" else "Project isolated Linux environment")}
    if(!open)return
    Note("Manage a compatible local PRoot-Distro Debian userspace scoped to this workspace, rather than a shared global shell. Separate root filesystem and isolated login omit standard host bindings; not a VM or OS security sandbox. Requires authorized local Termux-compatible proot-distro runtime and native device architecture. No root, arbitrary external account access or automatic package install. Optional explicitly reviewed project bind gives guest command access to current project files.")
    Note("Workspace alias "+alias+if(arch.isNotBlank())" · last observed "+arch else "")
    task("Detect supported PRoot-Distro commands"){
        val result=command("proot-distro install --help",privateOutput=true)
        check(result.ok)
        dialect=linuxDialect(result.text)
        checked=if(dialect==null)"No recognized install mode" else "Observed "+dialect!!.name+" install mode"
        checked
    }
    if(checked.isNotBlank())Note(checked)
    task("Review create project Linux environment",dialect!=null){
        val mode=requireNotNull(dialect)
        require(alias==workspaceLinuxAlias(workspace)){"Recovered environment is already selected; do not replace it."}
        check(gate.review("Install project-scoped Debian userspace?",
            "Create new local alias "+alias+" using "+mode.name+" supported install mode. Downloads a compatible Linux filesystem, consumes storage, does not replace an existing alias. Isolated userspace is not a kernel sandbox.","Install environment"))
        val result=commandOnline(linuxInstallCommand(alias,mode),privateOutput=true)
        check(result.ok){"Installation or isolated probe failed; inspect local runtime before retrying."}
        arch=linuxArchitecture(result.text)
        configureBench(mapOf("linuxEnvironmentAlias" to alias))
        "Observed isolated Linux userspace for "+alias+" · "+arch
    }
    task("Probe selected isolated environment"){
        val result=command(linuxProbeCommand(alias),privateOutput=true)
        check(result.ok)
        arch=linuxArchitecture(result.text)
        "Observed Linux userspace "+arch+" at "+alias
    }
    OutlinedTextField(commandDraft,{commandDraft=it.take(1200)},label={Text("Trusted guest command")},enabled=idle,modifier=Modifier.fillMaxWidth())
    Row{
        Checkbox(bind,{bind=it},enabled=idle)
        Text("Bind current project at /workspace (guest can change files)")
    }
    task("Review run in isolated Linux",commandDraft.isNotBlank() && arch.isNotBlank()){
        check(!dirty() && !pending)
        val exact=commandDraft;val exactBind=bind
        val scope=if(exactBind)"Explicit current project bind at /workspace; command may alter project files." else "No explicit project bind."
        check(gate.review("Run trusted command in workspace Linux environment?",
            "Alias "+alias+" · "+scope+"\n"+exact,"Run guest command"))
        val result=command(linuxProjectCommand(alias,exact,exactBind))
        check(result.ok)
        result.text.take(12000)
    }
    SectionHeading("Environment snapshots")
    Note("Modern PRoot-Distro can archive the actual local container as a private OCI snapshot and later install a verified copy under a fresh alias. Stop guest sessions before capture. Archive may include credentials or shell history you put in the guest: remove them first; do not share the archive. Stored in local private runtime home, not uploaded or automatically encrypted. Restore does not overwrite an existing environment.")
    task("Review capture actual environment snapshot",arch.isNotBlank()){
        val help=command("proot-distro backup --help",privateOutput=true)
        check(help.ok && "--type" in help.text && "oci" in help.text){"Compatible OCI backup mode required."}
        val prior=withContext(Dispatchers.IO){records.read("linux-environment-snapshots")}
        require(prior.size<12){"This workspace already records 12 local snapshots."}
        val id=java.util.UUID.randomUUID().toString().replace("-","")
        val probe=command(linuxProbeCommand(alias),privateOutput=true);check(probe.ok)
        val actual=linuxArchitecture(probe.text)
        check(gate.review("Capture private Linux environment snapshot?",
            "Alias "+alias+" · architecture "+actual+" · snapshot "+id+". Stop guest work before capture and remove any credentials/history. This creates a possibly large private local archive; no external transfer.","Capture local snapshot"))
        val result=command(linuxSnapshotCommand(alias,id),privateOutput=true)
        check(result.ok){"Snapshot failed or active sessions detected."}
        val snapshot=parseLinuxSnapshot(result.text,id,alias,actual)
        withContext(Dispatchers.IO){records.save("linux-environment-snapshots",prior+(id to snapshot.encode()))}
        selected=snapshot
        "Saved actual OCI archive receipt: "+snapshot.bytes+" bytes · SHA "+snapshot.hash
    }
    task("List saved snapshot receipts"){
        snapshots=withContext(Dispatchers.IO){records.read("linux-environment-snapshots").values.map{LinuxEnvironmentSnapshot.decode(it)}}
        "Loaded "+snapshots.size+" snapshot receipts."
    }
    snapshots.forEach{entry->TextButton({selected=entry},enabled=idle){Text(entry.id.take(12)+" · "+entry.architecture+" · "+entry.bytes+" bytes")}}
    selected?.let{snapshot->
        Note("Snapshot SHA "+snapshot.hash+" · "+snapshot.bytes+" bytes")
        task("Review restore as new Linux environment"){
            val help=command("proot-distro install --help",privateOutput=true)
            check(help.ok && linuxDialect(help.text)==LinuxEnvironmentDialect.MODERN){"Compatible modern install mode required."}
            val target=workspaceLinuxAlias(workspace)+"-"+java.util.UUID.randomUUID().toString().take(8)
            check(gate.review("Restore verified snapshot into fresh alias?",
                "Snapshot "+snapshot.id+" · SHA "+snapshot.hash+"\nNew alias "+target+". Verify local archive bytes and matching native architecture. Original environment stays intact. On success select new alias for future commands.","Restore new environment"))
            val result=command(linuxRestoreCommand(snapshot,target),privateOutput=true)
            check(result.ok){"Restore failed or archive/platform mismatch; original remains unchanged."}
            val actual=linuxArchitecture(result.text);require(actual==snapshot.architecture){"Restored architecture differs; alias not selected."}
            configureBench(mapOf("linuxEnvironmentAlias" to target))
            arch=actual
            "Verified restored local environment copy "+target+". Original alias retained."
        }
        task("Select original environment alias",alias!=snapshot.sourceAlias){
            val result=command(linuxProbeCommand(snapshot.sourceAlias),privateOutput=true)
            check(result.ok)
            val actual=linuxArchitecture(result.text)
            check(gate.review("Switch workspace environment?","Select original "+snapshot.sourceAlias+" · "+actual+". No container deleted or replaced.","Select original"))
            configureBench(mapOf("linuxEnvironmentAlias" to snapshot.sourceAlias));arch=actual
            "Selected original environment."
        }
    }
}
