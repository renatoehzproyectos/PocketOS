package com.pocketos.desktop

import android.app.Presentation
import android.os.Bundle
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.pocketos.core.input.Pointer

/**
 * Muestra el escritorio en la pantalla externa SIN lanzar una Activity allí, así que no pasa
 * por launchDisplayId (que Android 17 deniega incluso al shell en esta pantalla).
 */
class DesktopPresentation(private val host: ComponentActivity, display: Display) : Presentation(host, display) {
    private var content: ComposeView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val decor = window!!.decorView
        decor.setViewTreeLifecycleOwner(host)
        decor.setViewTreeSavedStateRegistryOwner(host)
        decor.setViewTreeViewModelStoreOwner(host)
        val cv = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent { DesktopRoot(secondary = true) }
        }
        content = cv
        setContentView(cv)
        Pointer.attach(cv, display.displayId)
        Pointer.desktopFocused = true
    }

    override fun onStop() {
        content?.let { Pointer.detach(it) }
        super.onStop()
    }
}
