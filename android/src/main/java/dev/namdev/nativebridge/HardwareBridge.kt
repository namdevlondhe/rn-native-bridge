package dev.namdev.nativebridge

import android.view.KeyEvent
import androidx.annotation.MainThread

/**
 * The one hook a host app adds by hand. Keyboard-wedge scanners type into whatever has focus, so their keys must
 * be seen before React Native's views get them:
 *
 * ```kotlin
 * override fun dispatchKeyEvent(event: KeyEvent): Boolean =
 *     HardwareBridge.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)
 * ```
 *
 * While no scanner is running, every key passes through untouched.
 */
object HardwareBridge {

    @Volatile
    internal var keyHandler: ((KeyEvent) -> Boolean)? = null

    /** True if a running scanner took the key. */
    @JvmStatic
    @MainThread
    fun dispatchKeyEvent(event: KeyEvent): Boolean = keyHandler?.invoke(event) ?: false
}
