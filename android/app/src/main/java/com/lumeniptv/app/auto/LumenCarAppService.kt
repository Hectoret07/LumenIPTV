package com.lumeniptv.app.auto

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

class LumenCarAppService : CarAppService() {

    override fun createHostValidator(): HostValidator {
        return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    }

    override fun onCreateSession(): Session {
        return LumenCarSession()
    }
}

class LumenCarSession : Session() {
    private var repo: CarRepository? = null

    override fun onCreateScreen(intent: Intent): Screen {
        val repository = CarRepository(carContext).also {
            repo = it
            it.reloadActivePlaylist()
        }

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                repo?.shutdown()
                repo = null
            }
        })

        return CarHomeScreen(carContext, repository)
    }
}
