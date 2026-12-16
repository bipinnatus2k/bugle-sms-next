package dev.bipinnatus.messaging.arch

import android.app.Application

class ValidationApp : Application() {
    lateinit var graph: AppGraph

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}
