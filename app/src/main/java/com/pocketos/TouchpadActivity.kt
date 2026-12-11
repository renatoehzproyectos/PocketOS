package com.pocketos

import android.content.Intent
import android.hardware.input.InputManager
import android.view.View
import android.view.ViewGroup
import com.pocketos.core.input.MouseInput
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import com.pocketos.core.display.Diag
import com.pocketos.core.display.externalDisplay
import com.pocketos.core.display.launchDesktopOnExternal
import com.pocketos.core.display.resetLaunchAttempts
import com.pocketos.core.input.Pointer
import com.pocketos.core.input.Remote
import com.pocketos.design.Breeze
import com.pocketos.design.PocketTheme
import com.pocketos.shell.TouchpadScreen
import com.pocketos.system.PocketAccessibilityService
import kotlinx.coroutines.delay

class TouchpadActivity : ComponentActivity() {
    private var extName by mutableStateOf<String?>(null)
    private var a11yOn by mutableStateOf(false)
    private var mouseOn by mutableStateOf(false)
    private lateinit var captureView: View

    private val inputListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = updateMouse()
        override fun onInputDeviceRemoved(deviceId: Int) = updateMouse()
        override fun onInputDeviceChanged(deviceId: Int) {}
    }

    /** Activa/desactiva la captura del puntero según haya o no un ratón externo. */
    private fun updateMouse() {
        val has = MouseInput.present()
        if (has == mouseOn) { if (has) grabMouse(); return }
        mouseOn = has
        if (has) {
            Diag.d("Ratón externo detectado: controla el cursor de PocketOS")
            grabMouse()
            MouseInput.startRaw() // también funciona si otra ventana se lleva el foco
        } else {
            Diag.d("Ratón externo desconectado")
            MouseInput.reset(); MouseInput.stopRaw(); captureView.releasePointerCapture()
        }
    }

    private fun grabMouse() {
        if (!mouseOn || !window.decorView.hasWindowFocus()) return
        captureView.requestFocus()
        captureView.requestPointerCapture()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) grabMouse() else MouseInput.reset()
    }

    override fun onPointerCaptureChanged(hasCapture: Boolean) {
        super.onPointerCaptureChanged(hasCapture)
        MouseInput.captured = hasCapture
        MouseInput.reset()
    }

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            Diag.d("Pantalla añadida: id $displayId")
            resetLaunchAttempts()
            refresh()
            launchDesktopOnExternal(this@TouchpadActivity)
        }
        override fun onDisplayRemoved(displayId: Int) {
            Diag.d("Pantalla quitada: id $displayId")
            refresh()
        }
        override fun onDisplayChanged(displayId: Int) {}
    }

    private fun refresh() {
        extName = externalDisplay(this)?.name
        a11yOn = PocketAccessibilityService.instance != null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.pocketos.vd.VdHost.init(applicationContext)
        com.pocketos.core.display.registerPresentationHost(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        getSystemService(DisplayManager::class.java)
            .registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        refresh()
        setContent {
            LaunchedEffect(Unit) {
                while (true) {
                    refresh()
                    if (extName != null) launchDesktopOnExternal(this@TouchpadActivity)
                    delay(3000)
                }
            }
            PocketTheme(Breeze.Blue) {
                TouchpadScreen(
                    extName = extName,
                    a11yOn = a11yOn,
                    mouseOn = mouseOn,
                    onDesktopHere = { startActivity(Intent(this, DesktopActivity::class.java)) },
                    onRelaunch = { launchDesktopOnExternal(this, force = true) },
                    onHome = {
                        if (Pointer.desktopFocused || !Pointer.active) Remote.send("home")
                        else launchDesktopOnExternal(this, force = true)
                    },
                    onOpenA11y = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    onClose = { finish() },
                )
            }
        }
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        captureView = View(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            setOnCapturedPointerListener { _, e -> MouseInput.onCaptured(e) }
        }
        addContentView(captureView, ViewGroup.LayoutParams(1, 1))
        // Mantiene el foco en la vista que recibe el ratón, salvo que se esté escribiendo en un campo de texto.
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, new ->
            if (mouseOn && new != null && new !== captureView && !new.onCheckIsTextEditor()) captureView.post { grabMouse() }
        }
        getSystemService(InputManager::class.java).registerInputDeviceListener(inputListener, Handler(Looper.getMainLooper()))
        updateMouse()
    }

    override fun onResume() {
        super.onResume()
        refresh()
        launchDesktopOnExternal(this)
    }

    override fun onDestroy() {
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(listener)
        getSystemService(InputManager::class.java).unregisterInputDeviceListener(inputListener)
        MouseInput.reset()
        com.pocketos.core.display.registerPresentationHost(null)
        com.pocketos.core.display.dismissDesktopPresentation()
        super.onDestroy()
    }
}
