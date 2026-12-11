package com.pocketos.core.input

import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.MotionEvent
import kotlin.math.hypot

/**
 * Ratón externo (USB/Bluetooth) conectado al teléfono -> controla el cursor de PocketOS.
 * Recibe los eventos relativos de "pointer capture" que activa TouchpadActivity.
 *
 *  - Botón izquierdo: clic / arrastrar        - Botón derecho: atrás
 *  - Botón central: menú de aplicaciones      - Rueda: scroll
 */
object MouseInput {
    /** Velocidad base del cursor (1 = movimiento 1:1 del ratón). */
    var speed = 1.6f
    /** Aceleración: los movimientos rápidos recorren más pantalla. */
    var accel = true

    private var buttons = 0
    private val main = Handler(Looper.getMainLooper())
    private val flushScroll = Runnable { Pointer.scrollDone() }

    /** Hay algún ratón físico conectado. */
    fun present(): Boolean = InputDevice.getDeviceIds().any { id ->
        InputDevice.getDevice(id)?.let { !it.isVirtual && it.supportsSource(InputDevice.SOURCE_MOUSE) } == true
    }

    /** Suelta cualquier botón que haya quedado pulsado (p.ej. si se pierde el foco). */
    fun reset() {
        if (buttons and MotionEvent.BUTTON_PRIMARY != 0) Pointer.up()
        buttons = 0
    }

    fun onCaptured(e: MotionEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_MOUSE) && !e.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)) return false
        // 1) movimiento (con pointer capture x/y son incrementos relativos)
        val dx = e.x
        val dy = e.y
        if (dx != 0f || dy != 0f) {
            val g = if (accel) speed * (1f + (hypot(dx, dy) / 25f).coerceAtMost(1.2f)) else speed
            Pointer.moveRaw(dx * g, dy * g)
            if (buttons and MotionEvent.BUTTON_PRIMARY != 0) Pointer.dragMove()
        }
        // 2) botones: se detectan por cambio de estado, sea cual sea la acción del evento
        val now = e.buttonState
        val changed = now xor buttons
        if (changed != 0) {
            buttons = now
            if (changed and MotionEvent.BUTTON_PRIMARY != 0) {
                if (now and MotionEvent.BUTTON_PRIMARY != 0) Pointer.down() else Pointer.up()
            }
            if (changed and MotionEvent.BUTTON_SECONDARY != 0 && now and MotionEvent.BUTTON_SECONDARY != 0) Remote.send("back")
            if (changed and MotionEvent.BUTTON_TERTIARY != 0 && now and MotionEvent.BUTTON_TERTIARY != 0) Remote.send("menu")
        }
        // 3) rueda
        if (e.actionMasked == MotionEvent.ACTION_SCROLL) {
            val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (v != 0f) {
                Pointer.scroll(v)
                main.removeCallbacks(flushScroll)
                main.postDelayed(flushScroll, 120)
            }
        }
        return true
    }
}
