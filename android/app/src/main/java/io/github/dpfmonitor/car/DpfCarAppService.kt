package io.github.dpfmonitor.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import io.github.dpfmonitor.DpfRepo
import io.github.dpfmonitor.DpfService

class DpfCarAppService : CarAppService() {
    // Private app, installed outside the Play Store: accept the Android Auto host.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onCreateSession(): Session = DpfSession()
}

class DpfSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        try {
            DpfService.start(carContext)
        } catch (e: Exception) {
            DpfRepo.log("Android Auto: nu pot porni serviciul: ${e.message}")
        }
        return DpfScreen(carContext)
    }
}
