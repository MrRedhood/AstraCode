package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.app.storage.EncryptedProjectBackup
import com.astracode.filesystem.FileManagementSystem
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class ProjectTransferUiTest {
    @Test fun authenticatedPeerMovesActualEncryptedBackupIntoDifferentWorkspace() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val sourceRoot=Files.createTempDirectory(context.cacheDir.toPath(),"peer-sender-")
        val targetRoot=Files.createTempDirectory(context.cacheDir.toPath(),"peer-receiver-")
        val server=ProjectTransferServer("127.0.0.1",true)
        val executor=Executors.newSingleThreadExecutor()
        val receiverInvite=ProjectTransferInvite.parse(server.invite.encode(),true)
        val senderPassword=server.invite.passphrase()
        val receiverPassword=receiverInvite.passphrase()
        try {
            FileManagementSystem(sourceRoot).use { source ->
                FileManagementSystem(targetRoot).use { target ->
                    source.writeBytes("Example.bin",byteArrayOf(1,2,3,0,-1))
                    val backup=EncryptedProjectBackup.create(source,senderPassword)
                    val sent=executor.submit{server.serve(backup.encrypted,15)}
                    val received=ProjectTransferReceiver(receiverInvite,true).receive()
                    assertEquals(listOf("received/Example.bin"),EncryptedProjectBackup.restore(target,received,receiverPassword,"received"))
                    assertArrayEquals(byteArrayOf(1,2,3,0,-1),target.readBytes("received/Example.bin"))
                    assertArrayEquals(byteArrayOf(1,2,3,0,-1),source.readBytes("Example.bin"))
                    sent.get(5,TimeUnit.SECONDS)
                }
            }
        } finally {
            server.close();server.invite.destroy();receiverInvite.destroy();senderPassword.fill('\u0000');receiverPassword.fill('\u0000')
            executor.shutdownNow();sourceRoot.toFile().deleteRecursively();targetRoot.toFile().deleteRecursively()
        }
    }
}
