package com.pocketos.vd

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.input.InputManager
import android.os.Build
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Shizuku user service: runs in a separate process with shell privileges. It creates TRUSTED
 * virtual displays (so any app may be launched on them), starts apps there and injects input.
 */
class VdService(private val base: Context) : IVdService.Stub() {
    private val fake = FakeContext(base)
    private val displays = HashMap<Int, VirtualDisplay>()
    private var err = ""

    private val dm: DisplayManager by lazy {
        val c = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
        c.isAccessible = true
        c.newInstance(fake)
    }

    private val input: InputManager? by lazy {
        try { base.getSystemService(Context.INPUT_SERVICE) as InputManager }
        catch (_: Throwable) {
            try { InputManager::class.java.getDeclaredMethod("getInstance").invoke(null) as InputManager }
            catch (_: Throwable) { null }
        }
    }
    private val injectMethod by lazy {
        InputManager::class.java.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
    }
    private val setDisplayId by lazy {
        InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
    }

    private fun flags(): Int {
        val PUBLIC = 1; val OWN_CONTENT_ONLY = 1 shl 3; val SUPPORTS_TOUCH = 1 shl 6
        val DESTROY_ON_REMOVAL = 1 shl 8; val TRUSTED = 1 shl 10; val OWN_DISPLAY_GROUP = 1 shl 11
        val ALWAYS_UNLOCKED = 1 shl 12; val TOUCH_FEEDBACK_DISABLED = 1 shl 13
        val OWN_FOCUS = 1 shl 14; val DEVICE_DISPLAY_GROUP = 1 shl 15
        var f = PUBLIC or OWN_CONTENT_ONLY or SUPPORTS_TOUCH or DESTROY_ON_REMOVAL
        if (Build.VERSION.SDK_INT >= 33) f = f or TRUSTED or OWN_DISPLAY_GROUP or ALWAYS_UNLOCKED or TOUCH_FEEDBACK_DISABLED
        if (Build.VERSION.SDK_INT >= 34) f = f or OWN_FOCUS or DEVICE_DISPLAY_GROUP
        return f
    }

    override fun destroy() {
        displays.values.forEach { try { it.release() } catch (_: Throwable) {} }
        displays.clear()
        exitProcess(0)
    }

    override fun createDisplay(surface: Surface?, width: Int, height: Int, dpi: Int, name: String): Int = try {
        val vd = dm.createVirtualDisplay(name, width, height, dpi, surface, flags())
            ?: throw IllegalStateException("createVirtualDisplay returned null")
        val id = vd.display.displayId
        displays[id] = vd
        id
    } catch (t: Throwable) {
        err = "${t.javaClass.simpleName}: ${t.message}"
        -1
    }

    override fun resizeDisplay(displayId: Int, width: Int, height: Int, dpi: Int) {
        try { displays[displayId]?.resize(width, height, dpi) } catch (t: Throwable) { err = "resize: ${t.message}" }
    }

    override fun releaseDisplay(displayId: Int) {
        try { displays.remove(displayId)?.release() } catch (t: Throwable) { err = "release: ${t.message}" }
    }

    override fun startActivity(displayId: Int, component: String): String = try {
        val p = ProcessBuilder(
            "/system/bin/am", "start", "--display", displayId.toString(), "-n", component,
        ).redirectErrorStream(true).start()
        p.waitFor(6, TimeUnit.SECONDS)
        val txt = p.inputStream.bufferedReader().readText().trim()
        val key = txt.lines().filter {
            it.contains("Denial") || it.contains("Exception") || it.contains("Error") || it.contains("Warning")
        }.take(3).joinToString(" | ") { it.trim().take(300) }
        key.ifBlank { txt.lines().lastOrNull { it.isNotBlank() } ?: "ok" }
    } catch (t: Throwable) { "startActivity failed: ${t.message}" }

    override fun lastError(): String = err

    // --- Ratón físico leído directamente de /dev/input (funciona aunque el teléfono pierda el foco) ---
    @Volatile private var mouseGen = 0
    @Volatile private var mouseCb: IMouseListener? = null

    override fun setMouseListener(listener: IMouseListener?) {
        mouseCb = listener
        val gen = ++mouseGen
        if (listener == null) return
        for (path in mouseDevices()) {
            Thread({ readMouse(path, gen) }, "vd-mouse").apply { isDaemon = true; start() }
        }
    }

    /** Dispositivos con handler "mouse" y ejes REL_X/REL_Y (excluye pantallas táctiles). */
    private fun mouseDevices(): List<String> {
        val out = ArrayList<String>()
        try {
            for (blk in java.io.File("/proc/bus/input/devices").readText().split("\n\n")) {
                val ev = Regex("Handlers=.*\\bmouse\\d+.*\\b(event\\d+)|Handlers=.*\\b(event\\d+).*\\bmouse\\d+")
                    .find(blk)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() } ?: continue
                val rel = Regex("B: REL=([0-9a-fA-F ]+)").find(blk)?.groupValues?.get(1)
                    ?.trim()?.split(" ")?.last()?.toLongOrNull(16) ?: continue
                if ((rel and 3L) == 3L) out += "/dev/input/$ev"
            }
        } catch (t: Throwable) { err = "mouse list: ${t.message}" }
        return out
    }

    private fun readMouse(path: String, gen: Int) {
        try {
            java.io.FileInputStream(path).use { ins ->
                val buf = ByteArray(24) // struct input_event en arm64: timeval(16) + type(2) + code(2) + value(4)
                val bb = java.nio.ByteBuffer.wrap(buf).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                var dx = 0; var dy = 0; var wheel = 0; var btn = 0; var sent = 0
                while (gen == mouseGen) {
                    var n = 0
                    while (n < 24) { val r = ins.read(buf, n, 24 - n); if (r < 0) return; n += r }
                    val type = bb.getShort(16).toInt() and 0xffff
                    val code = bb.getShort(18).toInt() and 0xffff
                    val value = bb.getInt(20)
                    when (type) {
                        2 -> when (code) { 0 -> dx += value; 1 -> dy += value; 8 -> wheel += value }
                        1 -> {
                            val bit = when (code) { 0x110 -> 1; 0x111 -> 2; 0x112 -> 4; else -> 0 } // PRIMARY/SECONDARY/TERTIARY
                            if (bit != 0) btn = if (value != 0) btn or bit else btn and bit.inv()
                        }
                        0 -> if (code == 0 && (dx != 0 || dy != 0 || wheel != 0 || btn != sent)) {
                            try { mouseCb?.onMouse(dx, dy, btn, wheel) } catch (t: Throwable) { err = "mouse cb: ${t.message}" }
                            dx = 0; dy = 0; wheel = 0; sent = btn
                        }
                    }
                }
            }
        } catch (t: Throwable) { err = "mouse $path: ${t.message}" }
    }

    override fun injectMotion(displayId: Int, event: MotionEvent) {
        try {
            setDisplayId.invoke(event, displayId)
            injectMethod.invoke(input, event, 0)
        } catch (t: Throwable) { err = "motion: ${t.message}" } finally { event.recycle() }
    }

    override fun injectKey(displayId: Int, event: KeyEvent) {
        try {
            setDisplayId.invoke(event, displayId)
            injectMethod.invoke(input, event, 0)
        } catch (t: Throwable) { err = "key: ${t.message}" }
    }
}
