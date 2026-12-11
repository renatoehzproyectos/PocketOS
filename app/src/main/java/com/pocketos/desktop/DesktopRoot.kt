package com.pocketos.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.emptyPreferences
import com.pocketos.core.input.Pointer
import com.pocketos.core.storage.Keys
import com.pocketos.core.storage.store
import com.pocketos.design.Accents
import com.pocketos.design.PocketTheme

/** Contenido del escritorio, compartido por DesktopActivity y por la Presentation de la TV. */
@Composable
fun DesktopRoot(secondary: Boolean) {
    val prefs by LocalContext.current.store.data.collectAsState(initial = emptyPreferences())
    // Lay the shell out like the 1920px-wide Plasma reference on every display.
    val dm = LocalContext.current.resources.displayMetrics
    val scale = (maxOf(dm.widthPixels, dm.heightPixels) / 1920f).coerceIn(0.5f, 4f)
    PocketTheme(Color(prefs[Keys.ACCENT] ?: Accents[0])) {
        CompositionLocalProvider(LocalDensity provides Density(scale, 1f)) {
            Box(Modifier.fillMaxSize().onSizeChanged {
                if (secondary) { Pointer.w = it.width.toFloat(); Pointer.h = it.height.toFloat() }
            }) {
                Desktop(prefs)
                if (secondary && !Pointer.overlayOn) CursorOverlay()
            }
        }
    }
}
