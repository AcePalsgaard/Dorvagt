package dk.rhea.callerid

import android.app.Application

/** Writes uncaught crashes to the app log (see AppLog), then lets Android handle them as usual. */
class CallerIdApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            AppLog.crash(this, t, e)
            previous?.uncaughtException(t, e)
        }
    }
}
