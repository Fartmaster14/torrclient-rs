package com.torrclient.rs

import android.app.Application
import com.torrclient.rs.di.AppContainer

class App : Application() {

    lateinit var appContainer: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        appContainer = AppContainer(applicationContext)
    }
}
