package io.github.chamukalabs.ekigere.ui.capture

import android.view.KeyEvent

/** MainActivity forwards key events here so the volume keys fire the shutter while the camera is open. */
class CameraKeys {
    private var shutter: (() -> Unit)? = null

    fun attach(onShutter: () -> Unit) { shutter = onShutter }

    fun detach(onShutter: () -> Unit) { if (shutter === onShutter) shutter = null }

    /** Returns true when the key was used, so the volume does not change. */
    fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val fire = shutter ?: return false
        if (!isShutterKey(keyCode)) return false
        // A held key repeats; one press is one photo.
        if (event.repeatCount == 0) fire()
        return true
    }

    fun onKeyUp(keyCode: Int): Boolean = shutter != null && isShutterKey(keyCode)

    private fun isShutterKey(keyCode: Int) =
        keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_CAMERA
}
