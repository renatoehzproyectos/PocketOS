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

    /** true mientras TouchpadActivity tiene la captura del puntero (entonces se ignora la lectura directa). */
    @Volatile var captured = false

    private var listener: com.pocketos.vd.IMouseListener.Stub? = null

    /** Lectura directa de /dev/input vía Shizuku: sigue funcionando cuando el teléfono pierde el foco. */
    fun startRaw() {
        val svc = com.pocketos.vd.VdHost.service ?: return
        val l = object : com.pocketos.vd.IMouseListener.Stub() {
            override fun onMouse(dx: Int, dy: Int, buttons: Int, wheel: Int) {
                main.post { if (!captured) apply(dx.toFloat(), dy.toFloat(), buttons, wheel.toFloat()) }
            }
        }
        listener = l
        try { svc.setMouseListener(l) } catch (_: Throwable) {}
    }

    fun stopRaw() {
        listener = null
        try { com.pocketos.vd.VdHost.service?.setMouseListener(null) } catch (_: Throwable) {}
    }

    /** Llamado cuando Shizuku acaba de conectar. */
    fun onServiceReady() { if (present()) startRaw() }

    fun onCaptured(e: MotionEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_MOUSE) && !e.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)) return false
        val wheel = if (e.actionMasked == MotionEvent.ACTION_SCROLL) e.getAxisValue(MotionEvent.AXIS_VSCROLL) else 0f
        apply(e.x, e.y, e.buttonState, wheel) // con pointer capture x/y son incrementos relativos
        return true
    }

    private fun apply(dx: Float, dy: Float, now: Int, wheel: Float) {
        if (dx != 0f || dy != 0f) {
            val g = if (accel) speed * (1f + (hypot(dx, dy) / 25f).coerceAtMost(1.2f)) else speed
            Pointer.moveRaw(dx * g, dy * g)
            if (buttons and MotionEvent.BUTTON_PRIMARY != 0) Pointer.dragMove()
        }
        val changed = now xor buttons
        if (changed != 0) {
            buttons = now
            if (changed and MotionEvent.BUTTON_PRIMARY != 0) {
                if (now and MotionEvent.BUTTON_PRIMARY != 0) Pointer.down() else Pointer.up()
            }
            if (changed and MotionEvent.BUTTON_SECONDARY != 0 && now and MotionEvent.BUTTON_SECONDARY != 0) Remote.send("back")
            if (changed and MotionEvent.BUTTON_TERTIARY != 0 && now and MotionEvent.BUTTON_TERTIARY != 0) Remote.send("menu")
        }
        if (wheel != 0f) {
            Pointer.scroll(wheel)
            main.removeCallbacks(flushScroll)
            main.postDelayed(flushScroll, 120)
        }
    }
}
