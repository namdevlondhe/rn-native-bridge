package dev.namdev.nativebridge.example

import android.view.KeyEvent
import com.facebook.react.ReactActivity
import com.facebook.react.ReactActivityDelegate
import com.facebook.react.defaults.DefaultReactActivityDelegate
import dev.namdev.nativebridge.HardwareBridge

class MainActivity : ReactActivity() {

    override fun getMainComponentName(): String = "HardwareBridgeExample"

    override fun createReactActivityDelegate(): ReactActivityDelegate =
        DefaultReactActivityDelegate(this, mainComponentName)

    /** The library's one manual step: keyboard-wedge scanners are read here, before views see the keys. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        HardwareBridge.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
}
