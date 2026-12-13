package com.freshtrack.ocr

import android.app.Activity
import android.app.Application
import android.os.Bundle

class FreshTrackApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppTheme.applySavedTheme(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                ScreenInsets.prepare(activity)
                AppTheme.applySystemBars(activity)
            }
            override fun onActivityResumed(activity: Activity) {
                AppTheme.applySystemBars(activity)
            }
            override fun onActivityStarted(activity: Activity) {
                ScreenInsets.apply(activity)
            }
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
