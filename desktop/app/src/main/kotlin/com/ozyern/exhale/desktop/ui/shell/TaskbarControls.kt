package com.ozyern.exhale.desktop.ui.shell

import com.ozyern.exhale.desktop.player.WindowsMediaSession.call
import com.ozyern.exhale.desktop.player.WindowsMediaSession.guid
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import javax.swing.Timer

/** ITaskbarList3 is apartment-bound. Create, update and release it on the Swing event thread. */
internal class TaskbarControls(handle: Long, previous: () -> Unit, toggle: () -> Unit, next: () -> Unit) : AutoCloseable {
    private interface Ole : StdCallLibrary {
        fun CoInitializeEx(reserved: Pointer?, mode: Int): Int
        fun CoUninitialize()
        fun CoCreateInstance(cls: Pointer, outer: Pointer?, context: Int, iid: Pointer, result: PointerByReference): Int
    }

    private interface User : StdCallLibrary {
        fun RegisterWindowMessageW(name: WString): Int
        fun CreateIconFromResourceEx(data: ByteArray, size: Int, icon: Int, version: Int, w: Int, h: Int, flags: Int): Pointer?
        fun DestroyIcon(icon: Pointer): Boolean
    }

    private val ole = Native.load("ole32", Ole::class.java)
    private val user = Native.load("user32", User::class.java)
    private val created = user.RegisterWindowMessageW(WString("TaskbarButtonCreated"))
    private val window = Pointer.createConstant(handle)
    private val actions = listOf(previous, toggle, next)
    private var initialized = false
    private var bar: Pointer? = null
    private var added = false
    private var closed = false
    private var state: Triple<Boolean, Boolean, Boolean>? = null
    private var attempts = 0
    private val retry = Timer(450) { render() }.apply { isRepeats = false }

    // Invoked on the native window thread. Never call the player or COM from this callback.
    fun message(message: Int, wParam: Long): Boolean {
        if (created != 0 && message == created) SwingUtilities.invokeLater {
            if (!closed) {
                release()
                attempts = 0
                render()
            }
        }
        if (message != 0x0111 || (wParam ushr 16 and 0xffff) != 0x1800L) return false
        val index = (wParam.toInt() and 0xffff) - FIRST_ID
        if (index !in actions.indices) return false
        SwingUtilities.invokeLater { if (!closed) actions[index]() }
        return true
    }

    fun update(playing: Boolean, enabled: Boolean, hasNext: Boolean) {
        if (state == Triple(playing, enabled, hasNext)) return
        state = Triple(playing, enabled, hasNext)
        attempts = 0
        render()
    }

    private fun connect(): Pointer? {
        bar?.let { return it }
        if (!initialized) {
            val result = ole.CoInitializeEx(null, 2)
            if (result < 0 && result != 0x80010106.toInt()) return null
            initialized = result >= 0
        }
        val out = PointerByReference()
        val cls = guid("56FDF344-FD6D-11D0-958A-006097C9A090")
        val iid = guid("EA1AFB91-9E28-4B86-90E9-9E9F8A5EEFAF")
        if (ole.CoCreateInstance(cls, null, 1, iid, out) < 0) return null
        if (call(out.value, 3) < 0) {
            call(out.value, 2)
            return null
        }
        bar = out.value
        return bar
    }

    private fun render() {
        val (playing, enabled, hasNext) = state ?: return
        if (closed || Native.POINTER_SIZE != 8) return
        val icons = mutableListOf<Pointer>()
        val ok = runCatching {
            val api = connect() ?: return@runCatching false
            val names = listOf("Previous", if (playing) "Pause" else "Play", "Next")
            // THUMBBUTTON on x64: mask, id, bitmap, aligned HICON, WCHAR[260], flags.
            Memory(3L * STRIDE).use { data ->
                data.clear()
                names.forEachIndexed { index, name ->
                    val offset = index * STRIDE
                    val icon = icon(name) ?: return@runCatching false
                    icons.add(icon)
                    data.setInt(offset, 0x0e)
                    data.setInt(offset + 4, FIRST_ID + index)
                    data.setPointer(offset + 16, icon)
                    data.setWideString(offset + 24, name)
                    data.setInt(offset + 544, if (!enabled || (index == 2 && !hasNext)) 1 else 0)
                }
                // Explorer may have retained the toolbar when restoring a hidden window.
                if (!added) added = call(api, 15, window, 3, data) >= 0
                if (!added || attempts == 0) added = call(api, 16, window, 3, data) >= 0
                added
            }
        }.getOrDefault(false)
        icons.forEach { user.DestroyIcon(it) }
        if (ok) retry.stop() else if (++attempts < 5) retry.restart()
        else println("Sonara taskbar toolbar unavailable")
    }

    private fun icon(name: String): Pointer? {
        val image = BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            if (name == "Previous") {
                g.translate(32, 0)
                g.scale(-1.0, 1.0)
            }
            for (outline in listOf(true, false)) {
                g.color = if (outline) Color(0, 0, 0, 180) else Color.WHITE
                val d = if (outline) 1 else 0
                if (name == "Pause") {
                    for (x in listOf(7, 19)) g.fillRoundRect(x-d, 5-d, 6+2*d, 22+2*d, 2, 2)
                } else {
                    val skip = name != "Play"
                    val x = (if (skip) 5 else 8) - d
                    g.fillPolygon(intArrayOf(x, x, (if (skip) 21 else 26) + d),
                        intArrayOf(5-d, 27+d, 16), 3)
                    if (skip) g.fillRect(22-d, 5-d, 5+2*d, 22+2*d)
                }
            }
        } finally { g.dispose() }
        val png = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
        return user.CreateIconFromResourceEx(png, png.size, 1, 0x30000, 32, 32, 0)
    }

    private fun release() {
        bar?.let { call(it, 2) }
        bar = null
        added = false
        if (initialized) ole.CoUninitialize()
        initialized = false
    }

    override fun close() {
        closed = true
        retry.stop()
        release()
    }

    private companion object {
        const val FIRST_ID = 0x5300
        const val STRIDE = 552L
    }
}
