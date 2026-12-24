package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class NativeWorkspaceSaveGuardTest {
    @Test fun cleanBufferDuringPostSaveSyncStillBlocksNativeMutation(){
        // The write and local baseline update finished; savingEditorPath is
        // null but the save coroutine still owns linked propagation.
        assertTrue(nativeSaveOrRecoveryBlocksMutation(false,1,null,false,false))
        assertTrue(nativeSaveOrRecoveryBlocksMutation(false,2,null,false,false))
        assertFalse(nativeSaveOrRecoveryBlocksMutation(false,0,null,false,false))
    }
    @Test fun recoveryActiveSaveAutosaveAndExternalDocumentSaveEachBlock(){
        assertTrue(nativeSaveOrRecoveryBlocksMutation(true,0,null,false,false))
        assertTrue(nativeSaveOrRecoveryBlocksMutation(false,0,"src/Main.kt",false,false))
        assertTrue(nativeSaveOrRecoveryBlocksMutation(false,0,null,true,false))
        assertTrue(nativeSaveOrRecoveryBlocksMutation(false,0,null,false,true))
        // Fail closed even if an invalid save counter were ever observed.
        assertTrue(nativeSaveOrRecoveryBlocksMutation(false,-1,null,false,false))
    }
}
