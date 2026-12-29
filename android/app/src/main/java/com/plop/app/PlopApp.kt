package com.plop.app

import android.app.Application
import androidx.work.Configuration
import com.plop.app.data.worker.PlopWorkerFactory

class PlopApp : Application(), Configuration.Provider {
    lateinit var container: PlopContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = PlopContainer(this)
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(PlopWorkerFactory(container.repository))
            .build()
}
