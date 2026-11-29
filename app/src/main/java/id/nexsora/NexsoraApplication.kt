package id.nexsora

import android.app.Application
import id.nexsora.di.AppContainer

class NexsoraApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
