package com.astracode.app

import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

@Composable
internal fun Bench.remoteEmulatorPage(serial:String,pkg:String,ready:Boolean) {
    var frame by remember(serial,pkg){mutableStateOf<RemoteFrame?>(null)}
    SectionHeading("Remote Android emulator viewer")
    Note("Interact with an already provisioned and authorized ADB-connected Android emulator, including a remote host reached through your existing ADB tunnel/pairing. This does not create a cloud emulator. Checks emulator identity and exact foreground test app, captures an actual PNG privately, and maps taps/swipes to real screen pixels. No AI upload or permanent screenshot file.")
    Button({
        action("Capture authorized emulator frame") {
            check(gate.review("Read actual emulator screen?","Selected "+serial+" · foreground test app "+pkg+
                ". Captures private screenshot to a temporary local file, decodes in memory, deletes file. No model upload.","Capture frame"))
            frame=captureRemoteFrame(serial,pkg)
            "Captured actual emulator screen "+requireNotNull(frame).width+" × "+requireNotNull(frame).height
        }
    },enabled=idle && ready){Text("Review and capture frame")}
    frame?.let { current->
        fun send(from:RemotePixel,to:RemotePixel?=null) {
            action("Reviewed emulator input") {
                val result=remoteEmulatorInput(current,from,to)
                frame=result.frame
                result.message
            }
        }
        Note(current.serial+" · "+current.appId+" · "+current.width+" × "+current.height+" · SHA "+current.sha.take(16))
        Note("Tap the displayed frame or use a bounded swipe. Before input, a fresh exact screenshot must match; changed or stale screens are refreshed before retry.")
        Image(current.bitmap.asImageBitmap(),"Actual authorized emulator screenshot",
            Modifier.fillMaxWidth().aspectRatio(current.width.toFloat()/current.height).pointerInput(current.sha,idle,ready) {
                if(idle && ready)detectTapGestures{offset->
                    send(remotePixel(offset.x,offset.y,size.width,size.height,current.width,current.height))
                }
            },contentScale=ContentScale.Fit)
        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            TextButton({
                send(RemotePixel(current.width/2,current.height*3/4),RemotePixel(current.width/2,current.height/4))
            },enabled=idle && ready){Text("Swipe up")}
            TextButton({
                send(RemotePixel(current.width/2,current.height/4),RemotePixel(current.width/2,current.height*3/4))
            },enabled=idle && ready){Text("Swipe down")}
            TextButton({frame=null},enabled=idle){Text("Clear frame")}
        }
    }
}
