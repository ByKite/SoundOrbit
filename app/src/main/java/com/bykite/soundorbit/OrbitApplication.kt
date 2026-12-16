package com.bykite.soundorbit

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.*
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.*
import android.util.Log
import com.pico.spatial.ui.foundation.dsl.launch

class OrbitApplication : Application(), Application.ActivityLifecycleCallbacks {
    val studio by lazy { Studio(this) }
    private var started = 0
    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(this)
        studio.init()
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) installProbe()
        launch(::mainApp)
    }

    override fun onActivityStarted(activity: Activity) {
        if (++started == 1) studio.foreground()
    }

    override fun onActivityStopped(activity: Activity) {
        if (--started == 0) studio.background()
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}

    private fun installProbe() {
        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = with(studio) {
                if (recorded.any { it }) return@with
                when (intent.getStringExtra("cmd")) {
                    "play" -> if (!playing) toggle()
                    "pause" -> stop()
                    "next" -> connect(0,if (score.reply == 2) 1 else 2, emptyList())
                    "undo" -> undo()
                    "mode" -> toggleMode()
                    "beat" -> hit(4)
                    "preview" -> preview()
                    "library" -> OrbitWindows.toggleLibrary?.invoke()
                    "demo" -> connect(0,2,listOf(score.positions[0],Point(-.3f,.12f,.2f), Point(.2f,-.4f,.3f),score.positions[2]))
                    "export" -> if (loop != null && !ioBusy) export()
                }
                Log.e("SoundOrbit","state ready=$ready playing=$playing mode=${audio.mode} frame=${audio.frame} ${audio.diagnostic} pair=${score.call}>${score.reply} library=${OrbitWindows.libraryOpen}")
            }
        }, IntentFilter("com.bykite.soundorbit.PROBE"), Manifest.permission.DUMP, Handler(mainLooper), RECEIVER_EXPORTED)
    }
}

class PermissionActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state == null) requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) {
            (application as OrbitApplication).studio.permission(grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED)
            finish()
        }
    }
}
