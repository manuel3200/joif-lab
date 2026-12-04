package com.joif.lab

import android.app.Application
import com.joif.lab.logging.LabLogger

class JoifLabApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        LabLogger.i("App", "JOIF Lab iniciado (${BuildConfig.VERSION_NAME})")
    }
}
