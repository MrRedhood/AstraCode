package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ScheduledAuditAndroidTest{
    @Test fun actualManagedWorkspaceAuditReceiptAndRevocation()=runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val id="managed-"+UUID.randomUUID().toString()
        val registry=context.getSharedPreferences("astracode_workspace",Context.MODE_PRIVATE)
        val prior=registry.getString("named_workspaces",null)
        val rows=if(prior==null)JSONArray()else JSONArray(prior)
        rows.put(JSONObject().put("id",id).put("name","Audit fixture"))
        registry.edit().putString("named_workspaces",rows.toString()).commit()
        val root=File(context.filesDir,"named-workspaces/"+id)
        require(root.mkdirs())
        val prefs=context.getSharedPreferences("scheduled-audit-fixture",Context.MODE_PRIVATE)
        val records=ProjectRecords(context,id)
        val config=ScheduledAuditSettings(127654,15,true,true)
        val resources:(Context,File)->SafeAuditResource={_,_->SafeAuditResource(false,false,100,0,Long.MAX_VALUE)}
        try{
            val job=makeScheduledAuditJob(context,id,config)
            assertTrue(job.isPeriodic);assertTrue(job.isRequireBatteryNotLow);assertTrue(job.isRequireStorageNotLow);assertTrue(job.isRequireCharging)
            assertEquals(id,job.extras.getString("workspace"))
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("a.py","print('fixture')")
                storage.writeText("invalid.json","{bad")
            }
            prefs.edit().putStringSet("chat-tools-"+id,setOf(ChatTool.READ.name)).commit()
            records.save(scheduledAuditSlot,config.encode())
            assertEquals("Completed",runSafeScheduledAudit(context,id,config.job,prefs,resources))
            val receipt=records.read(scheduledAuditReceipt)
            assertTrue(receipt.getValue("report").contains("invalid.json"))
            assertFalse(receipt.getValue("report").contains("{bad"))
            assertEquals("print('fixture')",File(root,"a.py").readText())
            prefs.edit().putStringSet("chat-tools-"+id,emptySet()).commit()
            assertEquals("Permission revoked",runSafeScheduledAudit(context,id,config.job,prefs,resources))
            assertFalse(ScheduledAuditSettings.decode(records.read(scheduledAuditSlot))!!.enabled)
            assertEquals(receipt,records.read(scheduledAuditReceipt))
        }finally{
            records.save(scheduledAuditSlot,emptyMap());records.save(scheduledAuditReceipt,emptyMap())
            prefs.edit().clear().apply()
            if(prior==null)registry.edit().remove("named_workspaces").commit()else registry.edit().putString("named_workspaces",prior).commit()
            root.deleteRecursively()
        }
    }
}
