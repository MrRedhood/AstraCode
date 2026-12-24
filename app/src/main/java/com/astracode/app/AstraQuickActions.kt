package com.astracode.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.widget.RemoteViews

internal enum class AstraQuickAction(val action:String,val label:String,val detail:String){
    TERMINAL("com.astracode.quick.TERMINAL","Terminal","Open workspace terminal"),
    BUILD("com.astracode.quick.BUILD","Build tools","Open build and test controls"),
    SEARCH("com.astracode.quick.SEARCH","Local search","Search local workspace"),
    NEW_PROJECT("com.astracode.quick.NEW_PROJECT","New project","Open project setup");
    companion object{
        fun parse(action:String?):AstraQuickAction?=entries.firstOrNull{it.action==action}
    }
}
internal data class AstraQuickRequest(val action:AstraQuickAction,val event:Long)
internal fun astraQuickIntent(context:Context,action:AstraQuickAction):Intent =
    Intent(context,MainActivity::class.java).setAction(action.action).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
internal fun installAstraQuickShortcuts(context:Context):Boolean{
    val manager=context.getSystemService(ShortcutManager::class.java)?:return false
    return runCatching{
        if(manager.isRateLimitingActive)return false
        val previous=manager.dynamicShortcuts
        val own=AstraQuickAction.entries.associateBy{"astra-"+it.name.lowercase()}
        val foreign=previous.count{it.id !in own}
        val available=(manager.maxShortcutCountPerActivity-foreign).coerceIn(0,AstraQuickAction.entries.size)
        if(available==0)return false
        val shortcuts=AstraQuickAction.entries.take(available).map{action->
            ShortcutInfo.Builder(context,"astra-"+action.name.lowercase())
                .setShortLabel(action.label).setLongLabel(action.detail)
                .setIcon(Icon.createWithResource(context,R.mipmap.ic_launcher))
                .setIntent(astraQuickIntent(context,action)).build()
        }
        manager.addDynamicShortcuts(shortcuts)
    }.getOrDefault(false)
}
class AstraQuickWidget:AppWidgetProvider(){
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){
        ids.forEach{id->
            val view=RemoteViews(context.packageName,R.layout.astra_quick_widget)
            listOf(
                R.id.widget_quick_terminal to AstraQuickAction.TERMINAL,
                R.id.widget_quick_build to AstraQuickAction.BUILD,
                R.id.widget_quick_search to AstraQuickAction.SEARCH,
                R.id.widget_quick_new to AstraQuickAction.NEW_PROJECT
            ).forEachIndexed{index,(button,action)->
                val intent=astraQuickIntent(context,action)
                val pending=PendingIntent.getActivity(context,id*8+index,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                view.setOnClickPendingIntent(button,pending)
            }
            manager.updateAppWidget(id,view)
        }
    }
}
