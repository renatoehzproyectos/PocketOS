package com.pocketos.core.display

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewTreeLifecycleOwner
import androidx.savedstate.ViewTreeSavedStateRegistryOwner
import androidx.lifecycle.ViewTreeViewModelStoreOwner
import androidx.datastore.preferences.core.emptyPreferences
import com.pocketos.core.input.Pointer
import com.pocketos.core.storage.Keys
import com.pocketos.core.storage.store
import com.pocketos.desktop.CursorOverlay
import com.pocketos.desktop.Desktop
import com.pocketos.design.Accents
import com.pocketos.design.PocketTheme
import com.pocketos.vd.VdHost
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Registro visible en Diagnóstico para saber qué pasó al detectar la TV. */
object Diag {
    val log = androidx.compose.runtime.mutableStateListOf<String>()
    fun d(msg: String) {
        val t = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
        log.add(0, "$t $msg")
        while (log.size > 40) log.removeAt(log.lastIndex)
    }
}

fun externalDisplay(ctx: Context): Display? =
    ctx.getSystemService(DisplayManager::class.java).displays
        .firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.isValid }

private var presentation: DesktopPresentation? = null
private var lastLaunch = 0L

/**
 * Renderiza el shell dentro de una Presentation. No crea una Activity en el display HDMI,
 * por lo que evita el permiso de lanzamiento entre displays que Android puede denegar.
 */
private class DesktopPresentation(
    activity: ComponentActivity,
    display: Display,
) : Presentation(activity, display) {
    private val host = activity

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        window?.let {
            WindowCompat.setDecorFitsSystemWindows(it, false)
            WindowInsetsControllerCompat(it, it.decorView).hide(WindowInsetsCompat.Type.systemBars())
        }
        val compose = ComposeView(context)
        compose.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        ViewTreeLifecycleOwner.set(compose, host)
        ViewTreeSavedStateRegistryOwner.set(compose, host)
        ViewTreeViewModelStoreOwner.set(compose, host)
        val prefsFlow = host.applicationContext.store.data
        compose.setContent {
            val prefs by prefsFlow.collectAsState(initial = emptyPreferences())
            val dm = resources.displayMetrics
            val scale = (maxOf(dm.widthPixels, dm.heightPixels) / 1920f).coerceIn(0.5f, 4f)
            PocketTheme(Color(prefs[Keys.ACCENT] ?: Accents[0])) {
                CompositionLocalProvider(LocalDensity provides Density(scale, 1f)) {
                    Box(Modifier.fillMaxSize().onSizeChanged {
                        Pointer.w = it.width.toFloat()
                        Pointer.h = it.height.toFloat()
                    }) {
                        Desktop(prefs)
                        if (!Pointer.overlayOn) CursorOverlay()
                    }
                }
            }
        }
        setContentView(compose)
    }

    override fun onStart() {
        super.onStart()
        window?.decorView?.let { Pointer.attach(it, display.displayId) }
        Pointer.desktopFocused = true
        Diag.d("Presentation activa en pantalla ${display.displayId}")
    }

    override fun onStop() {
        Pointer.desktopFocused = false
        window?.decorView?.let { Pointer.detach(it) }
        super.onStop()
    }
}

fun resetLaunchAttempts() { lastLaunch = 0L }

fun launchDesktopOnExternal(ctx: Context, force: Boolean = false): Boolean {
    val d = externalDisplay(ctx) ?: return false
    if (!force && Pointer.active && presentation != null) return true
    val now = SystemClock.uptimeMillis()
    if (!force && now - lastLaunch < 1500) return true
    lastLaunch = now
    val activity = ctx as? ComponentActivity
    if (activity == null) {
        Diag.d("No se puede abrir Presentation: se necesita contexto Activity.")
        return false
    }
    return try {
        if (presentation?.isShowing == true && presentation?.display?.displayId == d.displayId) {
            return true
        }
        try { presentation?.dismiss() } catch (_: Throwable) {}
        val p = DesktopPresentation(activity, d)
        p.show()
        presentation = p
        Diag.d("Escritorio Presentation mostrado en '${d.name}' (${d.displayId}); sin am start --display")
        true
    } catch (e: Throwable) {
        presentation = null
        Pointer.active = false
        Diag.d("Error Presentation: ${e.javaClass.simpleName}: ${e.message?.take(120)}")
        false
    }
}

fun closeExternalDesktop() {
    try { presentation?.dismiss() } catch (_: Throwable) {}
    presentation = null
    Pointer.active = false
    Pointer.desktopFocused = false
}
