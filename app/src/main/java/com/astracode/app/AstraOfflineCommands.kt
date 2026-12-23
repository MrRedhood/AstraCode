package com.astracode.app

import com.astracode.connectors.AstraOfflineNetwork

/** App-generated external package, SSH, deployment and remote-worker invocations are gated separately from trusted user shell scripts. */
internal suspend fun DevelopmentRun.commandOnline(script:String,privateOutput:Boolean=false):ToolOutcome =
    AstraOfflineNetwork.beginExternal().use { command(script,privateOutput) }
