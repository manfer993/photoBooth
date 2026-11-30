package com.manugrafias.photobooth.poc

import android.app.Application

class PocApplication : Application() {
    lateinit var graph: PocGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = PocGraph(this)
        graph.log.log("APP", "started, output=${graph.outputRoot.absolutePath}")
    }
}
