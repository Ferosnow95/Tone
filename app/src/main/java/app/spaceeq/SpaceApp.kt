package app.spaceeq

import android.app.Application
import app.spaceeq.core.Engine
import app.spaceeq.core.FxRepo
import app.spaceeq.core.Shell
import org.lsposed.hiddenapibypass.HiddenApiBypass

class SpaceApp : Application() {
    override fun onCreate() {
        super.onCreate()
        runCatching { HiddenApiBypass.addHiddenApiExemptions("L") }
        Shell.init(this)
        FxRepo.init(this)
        Engine.init(this)
    }
}
