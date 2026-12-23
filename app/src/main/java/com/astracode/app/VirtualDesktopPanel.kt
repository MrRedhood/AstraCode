package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

@Composable
internal fun Bench.virtualDesktopPage() {
    val context=LocalContext.current
    var open by remember{mutableStateOf(false)}
    var remote by remember{mutableStateOf("")}
    val companion=PhoneRuntime.installed(context) && PhoneRuntime.granted(context)
    OutlinedButton({open=!open},enabled=idle){Text(if(open)"Close virtual desktop" else "Virtual Linux development desktop")}
    if(!open)return
    Note("Use a real XFCE Linux desktop through TigerVNC and noVNC on an existing compatible Termux Debian userspace. Install once with your consent, then start a private loopback desktop and interact using the mobile browser. No root, kernel VM or public VNC port; device architecture, storage and Android background limits apply.")
    if(!companion)Note("Enable and authorize the optional Termux companion under Tools and create Debian first. Local graphical runtime is unavailable until those prerequisites are set up.")
    TextButton({
        action("Open reviewed Debian desktop setup") {
            require(ChatTool.TERMINAL in enabled())
            check(gate.review("Install Linux graphical desktop packages?",
                "Existing Debian userspace, internet/downloads and substantial storage required. Exact interactive command:\n"+DESKTOP_SETUP_COMMAND+
                    "\nReview package manager prompts; this does not run automatically in the background.","Open setup terminal"))
            PhoneRuntime.desktopSession(context,true)
            "Opened interactive Debian setup. Finish package manager prompts; installation has not been independently verified."
        }
    },enabled=idle && companion){Text("Review install desktop packages")}
    TextButton({
        action("Open reviewed local Linux desktop") {
            require(ChatTool.TERMINAL in enabled())
            check(gate.review("Start local graphical Linux desktop?",
                "Private display :9, VNC 127.0.0.1:5909, noVNC 127.0.0.1:6089. Uses a unique password from the interactive terminal; no VNC credentials saved by AstraCode. Stops only the session it starts on Ctrl+C. Exact script:\n"+desktopStartScript,
                "Start desktop session"))
            PhoneRuntime.desktopSession(context,false)
            "Opened interactive VNC desktop session. Wait for noVNC startup and finish any password prompt. Ctrl+C in that terminal stops this session."
        }
    },enabled=idle && companion){Text("Review start desktop")}
    TextButton({
        action("Check fixed local noVNC page") {
            val reachable=withContext(Dispatchers.IO){
                runCatching{
                    val client=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).callTimeout(3,TimeUnit.SECONDS).build()
                    client.newCall(Request.Builder().url("http://127.0.0.1:6089/vnc.html").get().build()).execute().use{response->
                        if(!response.isSuccessful)false else {
                            val source=requireNotNull(response.body).source()
                            val prefix=if(source.request(16384))source.readUtf8(16384) else source.readUtf8()
                            prefix.contains("noVNC",ignoreCase=true)
                        }
                    }
                }.getOrDefault(false)
            }
            if(reachable)"Local noVNC page responded. Actual VNC login/display still needs browser." else "Local page not verified. Check the interactive terminal and Android local network policy."
        }
    },enabled=idle && companion){Text("Check local desktop page")}
    TextButton({
        runCatching{context.openBrowser(DESKTOP_LOCAL_URL)}.onFailure{report="No compatible browser opened."}
    },enabled=idle && companion){Text("Open local desktop in browser")}
    SectionHeading("Authorized remote desktop")
    Note("If you already operate a secure HTTPS noVNC or compatible graphical desktop, open its exact address in your mobile browser. Sign in directly there. AstraCode does not provision the server, capture credentials, bypass certificates or expose your phone to the network.")
    OutlinedTextField(remote,{remote=it.take(1200)},label={Text("Authorized HTTPS desktop page")},singleLine=true,enabled=idle)
    OutlinedButton({
        val raw=remote
        action("Open reviewed remote desktop page"){
            require(ChatTool.WEB in enabled())
            val address=trustedDesktopUrl(raw)
            check(gate.review("Open authorized remote desktop?",address+"\nThe mobile browser opens this exact HTTPS page. Enter credentials only on the trusted service.","Open page"))
            context.openBrowser(address)
            "Opened the reviewed desktop URL; session login and connectivity are in the browser."
        }
    },enabled=idle && remote.isNotBlank()){Text("Review and open remote desktop")}
}
