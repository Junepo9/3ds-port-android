// 3DS PORT front end for the forked Azahar core.
//
// Copyright the 3DS Port Android project, 2026.
// Licensed under the GNU General Public License v3.0 or later (GPL-3.0-or-later), because it is
// compiled into the same app as the Azahar core (also GPL-3.0-or-later).
//
// This screen replaces Azahar's launcher as the app's entry point. It owns the render surface,
// prepares the core's user directory, hands it a game file and forwards our own touch controls
// straight into the core through NativeLibrary (the core's JNI surface).
//
// Controls: analog circle pad, analog C-stick, D-pad, A/B/X/Y, L/R, Select/Start.
// Everything that is not a game control lives behind the gear button in the top right: pick a
// game, start/stop the core, the screen layout (both 3DS screens or one), the renderer and the
// speed settings (resolution, disk shader cache, VSync), importing the core's system files, and
// the log — which the app shows by itself when a boot does not get anywhere.

package com.junepo9.ports3ds

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.BufferedInputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.hypot
import org.citra.citra_emu.NativeLibrary

class PortActivity : Activity(), SurfaceHolder.Callback {
    private companion object {
        const val REQ_GAME = 1002
        const val REQ_SYSDATA = 1003

        /** How much of each log the log screen loads; the files themselves are untouched. */
        const val LOG_TAIL_LINES = 400

        // Settings::LayoutOption as the core's Android build sees it (see jni/default_ini.h).
        const val LAYOUT_DUAL = 0   // both screens, stacked vertically
        const val LAYOUT_SINGLE = 1 // one screen at a time

        // Settings::GraphicsAPI: 1 = OpenGL ES, 2 = Vulkan (the core's own default).
        const val GPU_OPENGL = 1
        const val GPU_VULKAN = 2

        val TEAL = 0xFF26C4A0.toInt()
        val PANEL = 0xF0101418.toInt()
        val DIMMED = 0x5526C4A0.toInt()
    }

    private val ui = Handler(Looper.getMainLooper())

    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var perf: TextView
    private lateinit var surfaceView: SurfaceView
    private lateinit var dualButton: TextView
    private lateinit var singleButton: TextView
    private lateinit var gearButton: TextView
    private lateinit var gpuButton: TextView
    private lateinit var resButton: TextView
    private lateinit var cacheButton: TextView
    private lateinit var vsyncButton: TextView
    private lateinit var settingsOverlay: FrameLayout
    private lateinit var logOverlay: FrameLayout
    private lateinit var logText: TextView
    private var surface: Surface? = null

    private var gamePath: String? = null
    private var coreStarted = false
    private var storageReady = false
    private var userDir: File? = null
    private var layoutMode = LAYOUT_DUAL
    private var screensSwapped = false

    // Performance settings, written into the core as defaults on every boot. They are the ones
    // that decide whether this phone holds the 3DS's own 30 fps: the renderer, the resolution it
    // draws at, and whether compiled shaders are kept on disk instead of being rebuilt (which is
    // what stutters) every time the game shows something new.
    private var gpuApi = GPU_VULKAN
    private var resScale = 1
    private var shaderCache = true
    private var vsync = false
    private var fpsPoll: Runnable? = null

    /** The core only has an input handler between boot and shutdown; guard every event with it. */
    private val inputReady: Boolean
        get() = try {
            NativeLibrary.isRunning()
        } catch (_: Throwable) {
            false
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        prepareStorage()
    }

    // ---------------------------------------------------------------- UI

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }

        // ---- status line, and the gear that holds every non-game control
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply { setColor(PANEL) }
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        status = TextView(this).apply {
            text = "3DS PORT · starting"
            setTextColor(TEAL)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        topRow.addView(status, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        gearButton = TextView(this).apply {
            text = "\u2699"
            setTextColor(Color.WHITE)
            textSize = 19f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(DIMMED)
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { toggleSettings() }
        }
        topRow.addView(gearButton, LinearLayout.LayoutParams(dp(38), dp(38)))
        bar.addView(topRow)

        detail = TextView(this).apply {
            text = "loading the native core…"
            setTextColor(Color.LTGRAY)
            textSize = 10f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        bar.addView(detail)

        perf = TextView(this).apply {
            text = ""
            setTextColor(TEAL)
            textSize = 10f
            typeface = Typeface.MONOSPACE
            maxLines = 1
        }
        bar.addView(perf)

        content.addView(bar, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- the emulator viewport with the controls on top of it
        val viewport = FrameLayout(this).apply { isMotionEventSplittingEnabled = true }

        surfaceView = SurfaceView(this)
        surfaceView.holder.addCallback(this)
        viewport.addView(surfaceView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        viewport.addView(leftCluster(), bottomStart())
        viewport.addView(rightCluster(), bottomEnd())
        viewport.addView(startSelect(), bottomCenter())

        content.addView(viewport, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(content, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        settingsOverlay = buildSettingsOverlay().apply { visibility = View.GONE }
        root.addView(settingsOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        logOverlay = buildLogOverlay().apply { visibility = View.GONE }
        root.addView(logOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        setContentView(root)
        updateModeButtons()
        updatePerfButtons()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun actionButton(label: String, onClick: () -> Unit): TextView {
        val view = TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply { setColor(TEAL); cornerRadius = dp(8).toFloat() }
            setOnClickListener { onClick() }
        }
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.setMargins(0, dp(6), dp(6), 0)
        view.layoutParams = params
        return view
    }

    private fun row(vararg views: View): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isMotionEventSplittingEnabled = true
            views.forEach { addView(it) }
        }

    // ------------------------------------------------------- settings overlay

    private fun panel(title: String): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(8))
            isClickable = true
            background = GradientDrawable().apply {
                setColor(PANEL)
                cornerRadius = dp(12).toFloat()
            }
        }
        box.addView(TextView(this).apply {
            text = title
            setTextColor(TEAL)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
        })
        return box
    }

    private fun buildSettingsOverlay(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(0xCC000000.toInt())
            isClickable = true
            setOnClickListener { hideSettings() }
        }

        val box = panel("settings")

        dualButton = actionButton("Dual") { setLayoutMode(LAYOUT_DUAL) }
        singleButton = actionButton("Single") { setLayoutMode(LAYOUT_SINGLE) }

        box.addView(row(
            actionButton("Game") { hideSettings(); pickGame() },
            actionButton("Start") { hideSettings(); startCore() },
            actionButton("Stop") { hideSettings(); stopCore() }
        ))
        box.addView(row(
            dualButton,
            singleButton,
            actionButton("Swap") { toggleSwap() }
        ))

        // Speed: the three settings that decide whether the phone holds 30 fps.
        gpuButton = actionButton("GPU: Vulkan") { toggleGpu() }
        resButton = actionButton("Res: 1x") { toggleResolution() }
        cacheButton = actionButton("Cache: on") { toggleShaderCache() }
        box.addView(row(gpuButton, resButton, cacheButton))

        vsyncButton = actionButton("Vsync: off") { toggleVsync() }
        box.addView(row(
            vsyncButton,
            actionButton("Sysdata") { hideSettings(); pickSysdata() },
            actionButton("Clear cache") { clearShaderCache() }
        ))

        box.addView(row(
            actionButton("Log") { showLog() },
            actionButton("Share") { shareLog() },
            actionButton("Close") { hideSettings() }
        ))

        overlay.addView(box, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.CENTER
            setMargins(dp(8), dp(8), dp(8), dp(8))
        })
        return overlay
    }

    private fun buildLogOverlay(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(0xDD000000.toInt())
            isClickable = true
            setOnClickListener { hideLog() }
        }

        val box = panel("core log")
        logText = TextView(this).apply {
            setTextColor(0xFFB9C6C2.toInt())
            textSize = 9f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setText("press Reload")
        }
        val scroller = ScrollView(this).apply {
            addView(logText)
            setPadding(0, dp(6), 0, dp(6))
        }
        box.addView(scroller, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        box.addView(row(
            actionButton("Share") { shareLog() },
            actionButton("Reload") { logText.text = readLog(LOG_TAIL_LINES) },
            actionButton("Close") { hideLog() }
        ))

        overlay.addView(box, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ).apply { setMargins(dp(10), dp(8), dp(10), dp(8)) })
        return overlay
    }

    private fun toggleSettings() {
        if (settingsOverlay.visibility == View.VISIBLE) {
            hideSettings()
        } else {
            logOverlay.visibility = View.GONE
            updateModeButtons()
            updatePerfButtons()
            settingsOverlay.visibility = View.VISIBLE
        }
    }

    private fun hideSettings() {
        settingsOverlay.visibility = View.GONE
    }

    private fun showLog() {
        logText.text = readLog(LOG_TAIL_LINES)
        settingsOverlay.visibility = View.GONE
        logOverlay.visibility = View.VISIBLE
    }

    private fun hideLog() {
        logOverlay.visibility = View.GONE
    }

    // ------------------------------------------------------------ speed settings

    /**
     * These settings are handed to the core as defaults, so they also survive a restart of the
     * app and are re-applied on the next boot.
     */
    private fun applySetting(key: String, value: String) {
        try {
            NativeLibrary.addDefaultSetting(key, value)
            NativeLibrary.reloadSettings()
        } catch (t: Throwable) {
            portLog("setting $key=$value failed: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun toggleGpu() {
        gpuApi = if (gpuApi == GPU_VULKAN) GPU_OPENGL else GPU_VULKAN
        applySetting("graphics_api", gpuApi.toString())
        updatePerfButtons()
        setDetail(
            if (gpuApi == GPU_VULKAN) "Vulkan renderer · press Stop then Start to use it"
            else "OpenGL ES renderer · press Stop then Start to use it"
        )
    }

    private fun toggleResolution() {
        resScale = when (resScale) {
            1 -> 2
            2 -> 3
            else -> 1
        }
        applySetting("resolution_factor", resScale.toString())
        updatePerfButtons()
        setDetail(
            if (resScale == 1) "native 400×240 · the fastest, and what keeps 30 fps"
            else "${resScale}× upscaled · sharper, heavier on the GPU"
        )
    }

    private fun toggleShaderCache() {
        shaderCache = !shaderCache
        applySetting("use_disk_shader_cache", if (shaderCache) "1" else "0")
        updatePerfButtons()
        setDetail(
            if (shaderCache) "disk shader cache on · compiled shaders are kept, so the game stops stuttering"
            else "disk shader cache off · expect stutter when new effects appear"
        )
    }

    private fun toggleVsync() {
        vsync = !vsync
        applySetting("use_vsync", if (vsync) "1" else "0")
        updatePerfButtons()
        setDetail(if (vsync) "VSync on · no tearing, a little more input delay" else "VSync off · lowest input delay")
    }

    private fun updatePerfButtons() {
        ui.post {
            if (::gpuButton.isInitialized) {
                gpuButton.text = "GPU: " + if (gpuApi == GPU_VULKAN) "Vulkan" else "OpenGL"
            }
            if (::resButton.isInitialized) resButton.text = "Res: ${resScale}x"
            if (::cacheButton.isInitialized) {
                cacheButton.text = "Cache: " + if (shaderCache) "on" else "off"
            }
            if (::vsyncButton.isInitialized) {
                vsyncButton.text = "Vsync: " + if (vsync) "on" else "off"
            }
        }
    }

    /** Every compiled shader the core has stored for this game, thrown away on request. */
    private fun clearShaderCache() {
        val dir = File(userDir ?: return, "shader")
        val freed = dirSize(dir)
        deleteTree(dir)
        portLog("cleared the shader cache: ${freed / 1024} KB")
        setDetail("shader cache cleared · ${freed / 1024} KB · it builds up again as you play")
    }

    private fun dirSize(file: File): Long =
        if (file.isDirectory) {
            (file.listFiles() ?: emptyArray<File>()).sumOf { dirSize(it) }
        } else {
            file.length()
        }

    private fun deleteTree(file: File) {
        if (file.isDirectory) {
            file.listFiles()?.forEach { deleteTree(it) }
        }
        file.delete()
    }

    // ------------------------------------------------------------- fps readout

    private fun startFpsPoll() {
        stopFpsPoll()
        val tick = object : Runnable {
            override fun run() {
                if (!coreStarted) {
                    perf.text = ""
                    return
                }
                val line = try {
                    val stats = NativeLibrary.getPerfStats()
                    if (stats.size >= 3 && stats[1] > 0.0) {
                        String.format(
                            Locale.US, "%.0f fps · %.0f%% speed · %s · %dx",
                            stats[1], stats[2] * 100.0,
                            if (gpuApi == GPU_VULKAN) "Vulkan" else "OpenGL", resScale
                        )
                    } else {
                        ""
                    }
                } catch (_: Throwable) {
                    ""
                }
                perf.text = line
                ui.postDelayed(this, 1000L)
            }
        }
        fpsPoll = tick
        ui.postDelayed(tick, 1000L)
    }

    private fun stopFpsPoll() {
        fpsPoll?.let { ui.removeCallbacks(it) }
        fpsPoll = null
        perf.text = ""
    }

    // --------------------------------------------------------------- core log

    /**
     * Two files live in `<user dir>/log`: the core's own `azahar_log.txt`, and `port_log.txt`,
     * which this screen writes so there is always a record of what the app asked the core to do
     * even when the core dies before it writes anything itself.
     */
    private fun coreLogFile(): File? {
        val dir = userDir ?: return null
        return File(dir, "log/azahar_log.txt")
    }

    private fun portLogFile(): File = File(userDir ?: filesDir, "log/port_log.txt")

    private fun portLog(line: String) {
        if (userDir == null) return
        try {
            val file = portLogFile()
            file.parentFile?.mkdirs()
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            file.appendText("$stamp $line\n")
        } catch (_: Throwable) {
        }
    }

    private fun tailOf(file: File?, maxLines: Int): String {
        if (file == null || !file.isFile) return ""
        val lines = try {
            file.readLines()
        } catch (t: Throwable) {
            return "could not read ${file.absolutePath}: ${t.javaClass.simpleName}: ${t.message}"
        }
        if (lines.isEmpty()) return "${file.name} is empty (0 bytes)"
        val tail = lines.takeLast(maxLines)
        return "${file.name} · ${lines.size} lines · last ${tail.size}\n" + tail.joinToString("\n")
    }

    private fun readLog(maxLines: Int): String {
        val base = userDir ?: return "the app has not prepared its storage yet"
        val logDir = File(base, "log")
        val listing = try {
            (logDir.listFiles() ?: emptyArray<File>())
                .sortedBy { it.name }
                .joinToString("\n") { "  ${it.name} · ${it.length()} B" }
        } catch (_: Throwable) {
            ""
        }
        val header = "user dir: ${base.absolutePath}\n" +
            "${logDir.absolutePath}\n" +
            if (listing.isEmpty()) "  (no files in it yet)" else listing

        val port = tailOf(File(logDir, "port_log.txt"), maxLines)
        val core = tailOf(File(logDir, "azahar_log.txt"), maxLines)

        val parts = mutableListOf(header)
        parts += if (port.isEmpty()) "port_log.txt: not written yet" else "port log\n$port"
        parts += if (core.isEmpty()) {
            "azahar_log.txt: not written yet"
        } else {
            "core log\n$core"
        }
        return parts.joinToString("\n\n")
    }

    /** The last line that names a failure, so the status bar can say why the boot stopped. */
    private fun lastErrorLine(): String? {
        val lines = try {
            coreLogFile()?.takeIf { it.isFile }?.readLines() ?: return null
        } catch (_: Throwable) {
            return null
        }
        return lines.lastOrNull { line ->
            line.contains("ERROR") || line.contains("CRITICAL") || line.contains("Fatal")
        }?.takeLast(170)
    }

    private fun shareLog() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "3DS PORT core log")
            putExtra(Intent.EXTRA_TEXT, readLog(LOG_TAIL_LINES))
        }
        try {
            startActivity(Intent.createChooser(send, "share the core log"))
        } catch (t: Throwable) {
            setDetail("no share sheet on this device: ${t.message}")
        }
    }

    private fun padButton(
        label: String,
        buttonId: Int,
        width: Int,
        height: Int,
        textSize: Float
    ): TextView {
        val view = TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            this.textSize = textSize
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(DIMMED)
                cornerRadius = minOf(width, height) / 2f
            }
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        sendButton(buttonId, true); v.alpha = 0.6f
                    }
                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL -> {
                        sendButton(buttonId, false); v.alpha = 1f
                    }
                }
                true
            }
        }
        val params = LinearLayout.LayoutParams(width, height)
        params.setMargins(dp(3), dp(3), dp(3), dp(3))
        view.layoutParams = params
        return view
    }

    /** Analog stick: drag anywhere on the pad, the knob follows and the core gets -1…1 on both axes. */
    private inner class StickView(
        context: Context,
        private val caption: String,
        private val axisId: Int
    ) : View(context) {
        private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1A26C4A0 }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
            color = 0x66FFFFFF
        }
        private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC26C4A0.toInt() }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x88FFFFFF.toInt()
            textSize = dp(9).toFloat()
            textAlign = Paint.Align.CENTER
        }

        private var centerX = 0f
        private var centerY = 0f
        private var radius = 1f
        private var knobX = 0f
        private var knobY = 0f

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            centerX = w / 2f
            centerY = h / 2f
            radius = minOf(w, h) / 2f - dp(5)
            knobX = centerX
            knobY = centerY
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawCircle(centerX, centerY, radius, discPaint)
            canvas.drawCircle(centerX, centerY, radius, ringPaint)
            canvas.drawCircle(knobX, knobY, radius * 0.40f, knobPaint)
            canvas.drawText(caption, centerX, centerY + radius - dp(4), textPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> track(event.x, event.y)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    knobX = centerX
                    knobY = centerY
                    sendAxis(0f, 0f)
                    invalidate()
                }
            }
            return true
        }

        private fun track(x: Float, y: Float) {
            var dx = x - centerX
            var dy = y - centerY
            val length = hypot(dx, dy)
            if (length > radius) {
                dx = dx / length * radius
                dy = dy / length * radius
            }
            knobX = centerX + dx
            knobY = centerY + dy
            sendAxis(dx / radius, dy / radius)
            invalidate()
        }

        private fun sendAxis(x: Float, y: Float) {
            if (!inputReady) return
            try {
                NativeLibrary.onGamePadMoveEvent(NativeLibrary.TOUCHSCREEN_DEVICE, axisId, x, y)
            } catch (_: Throwable) {
            }
        }
    }

    private fun leftCluster(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isMotionEventSplittingEnabled = true
        }
        column.addView(padButton("L", NativeLibrary.ButtonType.TRIGGER_L, dp(64), dp(28), 13f))
        column.addView(stick("circle pad", NativeLibrary.ButtonType.STICK_LEFT, dp(140)))
        column.addView(dpad())
        return column
    }

    private fun rightCluster(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isMotionEventSplittingEnabled = true
        }
        column.addView(padButton("R", NativeLibrary.ButtonType.TRIGGER_R, dp(64), dp(28), 13f))
        column.addView(stick("c-stick", NativeLibrary.ButtonType.STICK_C, dp(120)))
        column.addView(faceButtons())
        return column
    }

    private fun stick(caption: String, axisId: Int, size: Int): View {
        val view = StickView(this, caption, axisId)
        val params = LinearLayout.LayoutParams(size, size)
        params.setMargins(dp(4), dp(4), dp(4), dp(4))
        view.layoutParams = params
        return view
    }

    private fun dpad(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isMotionEventSplittingEnabled = true
        }
        column.addView(centeredRow(padButton("\u25B2", NativeLibrary.ButtonType.DPAD_UP, dp(42), dp(42), 13f)))
        val middle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isMotionEventSplittingEnabled = true
        }
        middle.addView(padButton("\u25C0", NativeLibrary.ButtonType.DPAD_LEFT, dp(42), dp(42), 13f))
        middle.addView(padButton("\u25BC", NativeLibrary.ButtonType.DPAD_DOWN, dp(42), dp(42), 13f))
        middle.addView(padButton("\u25B6", NativeLibrary.ButtonType.DPAD_RIGHT, dp(42), dp(42), 13f))
        column.addView(centeredRow(middle))
        return column
    }

    private fun faceButtons(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isMotionEventSplittingEnabled = true
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isMotionEventSplittingEnabled = true
        }
        topRow.addView(padButton("X", NativeLibrary.ButtonType.BUTTON_X, dp(46), dp(46), 14f))
        topRow.addView(padButton("Y", NativeLibrary.ButtonType.BUTTON_Y, dp(46), dp(46), 14f))
        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isMotionEventSplittingEnabled = true
        }
        bottomRow.addView(padButton("A", NativeLibrary.ButtonType.BUTTON_A, dp(46), dp(46), 14f))
        bottomRow.addView(padButton("B", NativeLibrary.ButtonType.BUTTON_B, dp(46), dp(46), 14f))
        column.addView(centeredRow(topRow))
        column.addView(centeredRow(bottomRow))
        return column
    }

    private fun startSelect(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isMotionEventSplittingEnabled = true
        }
        row.addView(padButton("SEL", NativeLibrary.ButtonType.BUTTON_SELECT, dp(58), dp(40), 11f))
        row.addView(padButton("STA", NativeLibrary.ButtonType.BUTTON_START, dp(58), dp(40), 11f))
        return row
    }

    private fun centeredRow(child: View): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            isMotionEventSplittingEnabled = true
        }
        row.addView(child)
        return row
    }

    private fun bottomStart(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            setMargins(dp(12), 0, 0, dp(8))
        }

    private fun bottomEnd(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(0, 0, dp(12), dp(8))
        }

    private fun bottomCenter(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            setMargins(0, 0, 0, dp(4))
        }

    private fun updateModeButtons() {
        ui.post {
            if (!::dualButton.isInitialized) return@post
            dualButton.background = GradientDrawable().apply {
                setColor(if (layoutMode == LAYOUT_DUAL) TEAL else 0x5533FFFF.toInt())
                cornerRadius = dp(8).toFloat()
            }
            singleButton.background = GradientDrawable().apply {
                setColor(if (layoutMode == LAYOUT_SINGLE) TEAL else 0x5533FFFF.toInt())
                cornerRadius = dp(8).toFloat()
            }
        }
    }

    // --------------------------------------------------------- core plumbing

    private fun setStatus(line: String) {
        ui.post { status.text = line }
    }

    private fun setDetail(line: String) {
        ui.post { detail.text = line }
    }

    /**
     * The core stores config, logs, shaders, system files and saves in a user directory we own.
     * `setUserDirectory` is what makes the core resolve all of those inside it — without it the
     * core falls back to "/" on Android and silently writes nothing anywhere.
     */
    private fun prepareStorage() {
        Thread({
            try {
                val base = getExternalFilesDir(null) ?: filesDir
                val dir = File(base, "citra").apply { mkdirs() }
                userDir = dir
                NativeLibrary.setUserDirectory(dir.absolutePath)
                NativeLibrary.createLogFile()

                // Render layout: the core's own Android default is a big top screen with a small
                // bottom one, which hides the second screen in a phone corner.
                NativeLibrary.addDefaultSetting("layout_option", layoutMode.toString())

                // Speed defaults: native resolution, hardware shaders with the fast multiply,
                // the disk shader cache on (compiled shaders persist between boots, which is what
                // removes the stutter), VSync off and the frame limiter at the 3DS's own 100%.
                NativeLibrary.addDefaultSetting("graphics_api", gpuApi.toString())
                NativeLibrary.addDefaultSetting("resolution_factor", resScale.toString())
                NativeLibrary.addDefaultSetting("use_hw_shader", "1")
                NativeLibrary.addDefaultSetting("use_shader_jit", "1")
                NativeLibrary.addDefaultSetting("shaders_accurate_mul", "0")
                NativeLibrary.addDefaultSetting("use_disk_shader_cache", "1")
                NativeLibrary.addDefaultSetting("async_shader_compilation", "1")
                NativeLibrary.addDefaultSetting("disable_spirv_optimizer", "1")
                NativeLibrary.addDefaultSetting("use_skip_duplicate_frames", "1")
                NativeLibrary.addDefaultSetting("texture_sampling", "0")
                NativeLibrary.addDefaultSetting("texture_filter", "0")
                NativeLibrary.addDefaultSetting("use_vsync", "0")
                NativeLibrary.addDefaultSetting("use_frame_limit", "1")
                NativeLibrary.addDefaultSetting("frame_limit", "100")
                NativeLibrary.addDefaultSetting("cpu_clock_percentage", "100")

                NativeLibrary.createConfigFile()
                NativeLibrary.reloadSettings()

                // A game copied in an earlier session is still there; no need to pick it again.
                val games = File(dir, "games").apply { mkdirs() }
                gamePath = games.listFiles()
                    ?.filter { it.isFile }
                    ?.maxByOrNull { it.lastModified() }
                    ?.absolutePath

                storageReady = true
                portLog("storage ready · user dir ${dir.absolutePath}")
                portLog(
                    "settings · gpu=$gpuApi res=${resScale}x shader-cache=1 vsync=0 " +
                        "frame-limit=100"
                )
                gamePath?.let { portLog("game found on start: $it") }

                setStatus("3DS PORT · core ready")
                val missing = missingSysdataFiles()
                setDetail(
                    if (gamePath == null) {
                        "native core linked · press the gear, then Game, to pick your .3ds"
                    } else if (missing.contains("shared_font.bin")) {
                        "${File(gamePath!!).name} · ${File(gamePath!!).length() / (1024 * 1024)} MB · " +
                            "MISSING: ${missing.joinToString(", ")} · press Sysdata"
                    } else {
                        "${File(gamePath!!).name} · ${File(gamePath!!).length() / (1024 * 1024)} MB"
                    }
                )
                if (gamePath != null && surface != null) startCore()
            } catch (t: Throwable) {
                setStatus("3DS PORT · core failed")
                setDetail("${t.javaClass.simpleName}: ${t.message}")
            }
        }, "PortStorage").start()
    }

    private fun pickGame() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, REQ_GAME)
    }

    /**
     * The core's system files (`sysdata`: shared font and friends) cannot be dropped into
     * `Android/data/…` from a file manager on modern Android, so they are imported here from a
     * zip instead. A game that needs them stops at the boot screen without them.
     */
    private fun pickSysdata() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(intent, REQ_SYSDATA)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        when (requestCode) {
            REQ_GAME -> {
                setStatus("3DS PORT · file selected")
                setDetail("copying the game into app storage…")
                Thread({ copyGame(uri) }, "PortCopy").start()
            }
            REQ_SYSDATA -> {
                setDetail("importing system files…")
                Thread({ importSysdata(uri) }, "PortSysdata").start()
            }
        }
    }

    private fun copyGame(uri: Uri) {
        var name = "game.3ds"
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0) }
        } catch (_: Throwable) {
        }
        name = name.replace('/', '_')
        val target = File(File(userDir ?: filesDir, "games").apply { mkdirs() }, name)
        try {
            target.outputStream().use { out ->
                contentResolver.openInputStream(uri)?.use { input -> input.copyTo(out, 1 shl 20) }
            }
            gamePath = target.absolutePath
            portLog("game copied to ${target.absolutePath} · ${target.length()} bytes")
            setStatus("3DS PORT · game ready")
            setDetail("${target.name} · ${target.length() / (1024 * 1024)} MB\nbooting it now")
            startCore()
        } catch (t: Throwable) {
            portLog("game copy failed: ${t.javaClass.simpleName}: ${t.message}")
            setStatus("3DS PORT · could not read that file")
            setDetail("${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun importSysdata(uri: Uri) {
        val base = userDir
        if (base == null) {
            setDetail("storage is still starting up…")
            return
        }
        val target = File(base, "sysdata").apply { mkdirs() }
        var files = 0
        try {
            contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (!entry.isDirectory) {
                            // Accept a zip of the sysdata folder itself or of its contents.
                            // Flatten any subfolder so known files (shared_font.bin, keys.txt) land
                            // directly in sysdata/ where the core looks for them.
                            val relative = entry.name.replace('\\', '/').substringAfterLast('/')
                            val out = File(target, relative)
                            if (out.canonicalPath.startsWith(target.canonicalPath + File.separator)) {
                                out.parentFile?.mkdirs()
                                out.outputStream().use { zip.copyTo(it, 1 shl 16) }
                                files++
                            }
                        }
                        zip.closeEntry()
                    }
                }
            }
        } catch (t: Throwable) {
            portLog("sysdata import failed: ${t.javaClass.simpleName}: ${t.message}")
            setDetail("could not read that zip: ${t.message}")
            return
        }
        portLog("imported $files system file(s) into ${target.absolutePath}")
        setStatus("3DS PORT · system files added")
        setDetail("$files file(s) added to sysdata · now press Start")
    }

    /**
     * The core needs its `sysdata` folder to boot a game: at least `shared_font.bin`
     * (the 3DS system font), and `keys.txt` for encrypted dumps. Returns the names of the
     * ones that are missing (empty when everything is present).
     */
    private fun missingSysdataFiles(): List<String> {
        val base = userDir ?: return listOf("shared_font.bin", "keys.txt")
        val dir = File(base, "sysdata")
        val needed = listOf("shared_font.bin", "keys.txt")
        // Recover files that an earlier import dropped into a subfolder by moving
        // them to the top level where the core actually looks for them.
        for (name in needed) {
            if (File(dir, name).isFile) continue
            val found = dir.walkTopDown().firstOrNull { it.isFile && it.name == name }
            if (found != null) {
                try { found.copyTo(File(dir, name), overwrite = true); found.delete() } catch (_: Throwable) { }
            }
        }
        return needed.filter { !File(dir, it).isFile }
    }

    private fun startCore() {
        val path = gamePath
        if (path == null) {
            setDetail("press Game and pick the .3ds image you dumped from your own cartridge")
            return
        }
        if (!File(path).isFile) {
            gamePath = null
            setDetail("that game file is gone · press Game to pick it again")
            return
        }
        if (surface == null) {
            setDetail("waiting for the render surface…")
            return
        }
        if (coreStarted) {
            setDetail("already running · press Stop to end it")
            return
        }
        if (!storageReady) {
            setDetail("storage is still starting up…")
            return
        }
        val missing = missingSysdataFiles()
        if (missing.contains("shared_font.bin")) {
            setStatus("3DS PORT · missing system files")
            setDetail(
                "missing: ${missing.joinToString(", ")} · " +
                    "press Sysdata to import a zip of your sysdata folder"
            )
            portLog("boot blocked · missing ${missing.joinToString(", ")}")
            return
        }
        if (missing.isNotEmpty()) {
            setDetail(
                "warning: ${missing.joinToString(", ")} missing " +
                    "(only needed for encrypted dumps) · booting anyway"
            )
            portLog("booting with missing ${missing.joinToString(", ")}")
        }
        coreStarted = true
        setStatus("3DS PORT · booting")
        setDetail(File(path).name)
        portLog("boot · $path · ${File(path).length()} bytes · gpu=$gpuApi")
        NativeLibrary.surfaceChanged(surface!!)
        startFpsPoll()
        Thread({
            val startedAt = System.currentTimeMillis()
            try {
                NativeLibrary.run(path)
            } catch (t: Throwable) {
                setStatus("3DS PORT · core stopped")
                setDetail("${t.javaClass.simpleName}: ${t.message}")
                portLog("core threw: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                coreStarted = false
                stopFpsPoll()
                val ran = System.currentTimeMillis() - startedAt
                portLog("core returned after $ran ms")
                val coreLogSize = coreLogFile()?.length() ?: 0L
                if (ran < 4000L) {
                    // A boot that gives up this fast always leaves a reason somewhere; show it
                    // instead of making the user dig through the file system for it.
                    setStatus("3DS PORT · boot did not finish")
                    setDetail(
                        "core returned in ${ran} ms · core log $coreLogSize bytes · " +
                            (lastErrorLine() ?: "press Log")
                    )
                    ui.post { showLog() }
                } else {
                    setStatus("3DS PORT · game closed")
                    setDetail("press Start to boot again")
                }
            }
        }, "PortEmulation").start()
    }

    private fun stopCore() {
        try {
            NativeLibrary.stopEmulation()
        } catch (_: Throwable) {
        }
        coreStarted = false
        stopFpsPoll()
        portLog("stopped by the user")
        setStatus("3DS PORT · stopped")
        setDetail("press Start to boot again")
    }

    private fun sendButton(buttonId: Int, pressed: Boolean) {
        if (!inputReady) return
        try {
            NativeLibrary.onGamePadEvent(
                NativeLibrary.TOUCHSCREEN_DEVICE,
                buttonId,
                if (pressed) NativeLibrary.ButtonState.PRESSED else NativeLibrary.ButtonState.RELEASED
            )
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------ screen modes

    /**
     * Both 3DS screens stacked, or a single full-size screen. The value lands in the core's
     * config as a default, so it also survives a reboot of the app.
     */
    private fun setLayoutMode(mode: Int) {
        layoutMode = mode
        try {
            NativeLibrary.addDefaultSetting("layout_option", mode.toString())
            NativeLibrary.reloadSettings()
            NativeLibrary.updateFramebuffer(false)
        } catch (_: Throwable) {
        }
        updateModeButtons()
        setDetail(
            if (mode == LAYOUT_SINGLE) "single screen · Swap shows the other one"
            else "dual screen · top and bottom together"
        )
    }

    private fun toggleSwap() {
        screensSwapped = !screensSwapped
        try {
            NativeLibrary.swapScreens(screensSwapped, displayRotation())
        } catch (_: Throwable) {
        }
        setDetail(if (screensSwapped) "screens swapped" else "screens back to normal")
    }

    private fun displayRotation(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.rotation ?: Surface.ROTATION_0
        } else {
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.rotation
        }

    // --------------------------------------------------------- surface events

    override fun surfaceCreated(holder: SurfaceHolder) {
        surface = holder.surface
        if (gamePath != null && storageReady) startCore()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surface = holder.surface
        try {
            NativeLibrary.updateFramebuffer(false)
        } catch (_: Throwable) {
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        surface = null
        try {
            NativeLibrary.surfaceDestroyed()
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        stopFpsPoll()
        try {
            NativeLibrary.stopEmulation()
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}
