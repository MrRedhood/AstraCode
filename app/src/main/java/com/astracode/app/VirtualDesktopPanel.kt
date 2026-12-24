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
    var localStatus by remember{mutableStateOf("Not checked")}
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
                "Private display :9, VNC 127.0.0.1:5909, noVNC 127.0.0.1:6089. Uses a unique password from the interactive terminal; no VNC credentials saved by AstraCode. Tracks the owned VNC/display/browser processes and stops only that session. Use AstraCode Stop or Ctrl+C. Exact script:\n"+desktopStartScript,
                "Start desktop session"))
            PhoneRuntime.desktopSession(context,false)
            "Opened interactive VNC desktop session. Finish any password prompt; then check the owned process and endpoint status here. Ctrl+C in that terminal or AstraCode Stop ends it."
        }
    },enabled=idle && companion){Text("Review start desktop")}
    Note("Owned desktop · "+localStatus)
    TextButton({
        action("Check owned local desktop") {
            require(ChatTool.TERMINAL in enabled())
            localStatus=inspectLocalDesktop(context)
            localStatus
        }
    },enabled=idle && companion){Text("Check desktop status")}
    TextButton({
        action("Open owned desktop in browser"){
            require(ChatTool.TERMINAL in enabled())
            localStatus=inspectLocalDesktop(context)
            require(localStatus==DESKTOP_VERIFIED){"No verified AstraCode desktop; check the terminal."}
            context.openBrowser(DESKTOP_LOCAL_URL)
            "Opened verified owned loopback desktop. Actual VNC login and graphical session remain under your control."
        }
    },enabled=idle && companion){Text("Open local desktop in browser")}
    TextButton({
        action("Stop owned desktop"){
            require(ChatTool.TERMINAL in enabled())
            check(gate.review("Stop the owned AstraCode desktop?","Only the currently verified owning process is signaled; it terminates its exact VNC, desktop and noVNC processes. Unsaved graphical app changes may be lost. No unrelated display is killed.","Stop desktop"))
            val reply=PhoneRuntime.desktopControl(context,true)
            require(reply.lines().any{it.trim()=="ASTRA_DESKTOP_STOPPED"}){"Desktop stop not confirmed."}
            localStatus="Owned desktop stopped"
            localStatus
        }
    },enabled=idle && companion){Text("Review stop desktop")}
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

private const val DESKTOP_VERIFIED="Owned VNC, XFCE and noVNC processes plus both loopback endpoints verified"
private suspend fun inspectLocalDesktop(context:android.content.Context):String{
    val owned=PhoneRuntime.desktopControl(context,false).lines().any{it.trim()=="ASTRA_DESKTOP_OWNED"}
    if(!owned)return "No matching owned desktop processes"
    val reachable=withContext(Dispatchers.IO){
        runCatching{
            val rfb=java.net.Socket(java.net.Proxy.NO_PROXY).use{socket->
                socket.connect(java.net.InetSocketAddress(java.net.InetAddress.getByAddress(byteArrayOf(127,0,0,1)),5909),2000);socket.soTimeout=2000
                val bytes=ByteArray(4);java.io.DataInputStream(socket.getInputStream()).readFully(bytes);bytes.toString(Charsets.US_ASCII)=="RFB "
            }
            val client=OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false).callTimeout(3,TimeUnit.SECONDS).build()
            val web=client.newCall(Request.Builder().url("http://127.0.0.1:6089/vnc.html").get().build()).execute().use{response->
                if(!response.isSuccessful)false else{
                    val source=requireNotNull(response.body).source()
                    val prefix=if(source.request(16384))source.readUtf8(16384) else source.readUtf8()
                    prefix.contains("noVNC",ignoreCase=true)
                }
            }
            rfb&&web
        }.getOrDefault(false)
    }
    return if(reachable)DESKTOP_VERIFIED else "Owned processes found, but one or both loopback endpoints did not verify"
}
