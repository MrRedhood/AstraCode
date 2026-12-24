package com.astracode.app

import android.app.Application
import com.astracode.connectors.AstraOfflineNetwork

/** Loads the persistent app-managed network policy before Activities and services. */
class AstraApplication:Application(){
    override fun onCreate(){
        super.onCreate()
        AstraOfflineNetwork.initialize(this)
        ManagedAdbDevelopmentSessions.initialize(this)
    }
}
