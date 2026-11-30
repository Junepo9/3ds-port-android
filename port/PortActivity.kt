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
// game, start/stop the core, the screen layout (both 3DS screens or one), and the core's log —
// which the app shows by itself when a boot does not get anywhere, and can share out of the app.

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
import java.io.File
import kotlin.math.hypot
import org.citra.citra_emu.NativeLibrary

class PortActivity : Activity(), SurfaceHolder.Callback {
    private companion object {
        const val REQ_GAME = 1002

        /** How much of the core log the log screen loads; the file itself is untouched. */
        const val LOG_TAIL_LINES = 400

        // Settings::LayoutOption as the core's Android build sees it (see jni/default_ini.h).
        const val LAYOUT_DUAL = 0   // both screens, stacked vertically
        const val LAYOUT_SINGLE = 1 // one screen at a time

        val TEAL = 0xFF26C4A0.toInt()
        val PANEL = 0xF0101418.toInt()
        val DIMMED = 0x5526C4A0.toInt()
    }

    private val ui = Handler(Looper.getMainLooper())

    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var surfaceView: SurfaceView
    private lateinit var dualButton: TextView
    private lateinit var singleButton: TextView
    private lateinit var gearButton: TextView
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

    private fun buttonRow(first: View, second: View, third: View): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isMotionEventSplittingEnabled = true
            addView(first)
            addView(second)
            addView(third)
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

        box.addView(buttonRow(
            actionButton("Game") { hideSettings(); pickGame() },
            actionButton("Start") { hideSettings(); startCore() },
            actionButton("Stop") { hideSettings(); stopCore() }
        ))
        box.addView(buttonRow(
            dualButton,
            singleButton,
            actionButton("Swap") { toggleSwap() }
        ))
        box.addView(buttonRow(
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

        val box = panel("core log · azahar_log.txt")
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
        box.addView(buttonRow(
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

    // --------------------------------------------------------------- core log

    private fun logFile(): File? {
        val dir = File(userDir ?: return null, "log")
        val files = dir.listFiles() ?: return null
        return files.firstOrNull { it.name == "azahar_log.txt" }
            ?: files.maxByOrNull { it.lastModified() }
    }

    /** The tail of the core's own log, unchanged — that is what the core wrote during the boot. */
    private fun readLog(maxLines: Int): String {
        val dir = userDir?.absolutePath?.let { "$it/log" } ?: "(no user directory yet)"
        val file = logFile() ?: return "no log file yet in $dir"
        val lines = try {
            file.readLines()
        } catch (t: Throwable) {
            return "could not read ${file.absolutePath}: ${t.javaClass.simpleName}: ${t.message}"
        }
        if (lines.isEmpty()) return "${file.name} is empty"
        val tail = lines.takeLast(maxLines)
        return "${file.name} · ${lines.size} lines · last ${tail.size}\n\n" +
            tail.joinToString("\n")
    }

    /** The last line that names a failure, so the status bar can say why the boot stopped. */
    private fun lastErrorLine(): String? {
        val file = logFile() ?: return null
        val lines = try {
            file.readLines()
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

    /** The core stores config, saves and system data in a user directory we own. */
    private fun prepareStorage() {
        Thread({
            try {
                val base = getExternalFilesDir(null) ?: filesDir
                val dir = File(base, "citra").apply { mkdirs() }
                userDir = dir
                NativeLibrary.setUserDirectory(dir.absolutePath)
                NativeLibrary.createLogFile()
                // Our defaults for the render layout: the core's own Android default is a big top
                // screen with a small bottom one, which hides the second screen in a phone corner.
                NativeLibrary.addDefaultSetting("layout_option", layoutMode.toString())
                NativeLibrary.createConfigFile()
                NativeLibrary.reloadSettings()
                storageReady = true
                setStatus("3DS PORT · core ready")
                setDetail(
                    "native core linked · user dir: ${dir.absolutePath}\n" +
                        "put system files in ${dir.absolutePath}/sysdata, then Game"
                )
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

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_GAME || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        setStatus("3DS PORT · file selected")
        setDetail("copying the game into app storage…")
        Thread({ copyGame(uri) }, "PortCopy").start()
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
            setStatus("3DS PORT · game ready")
            setDetail("${target.name} · ${target.length() / (1024 * 1024)} MB\nbooting it now")
            startCore()
        } catch (t: Throwable) {
            setStatus("3DS PORT · could not read that file")
            setDetail("${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun startCore() {
        val path = gamePath
        if (path == null) {
            setDetail("pick the .3ds image you dumped from your own cartridge first")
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
        coreStarted = true
        setStatus("3DS PORT · booting")
        setDetail(File(path).name)
        NativeLibrary.surfaceChanged(surface!!)
        Thread({
            val startedAt = System.currentTimeMillis()
            try {
                NativeLibrary.run(path)
            } catch (t: Throwable) {
                setStatus("3DS PORT · core stopped")
                setDetail("${t.javaClass.simpleName}: ${t.message}")
            } finally {
                coreStarted = false
                val ran = System.currentTimeMillis() - startedAt
                if (ran < 4000L) {
                    // A boot that gives up this fast always leaves a reason in the log; show it
                    // instead of making the user dig through the file system for it.
                    setStatus("3DS PORT · boot did not finish")
                    setDetail(
                        "core returned in ${ran} ms · " +
                            (lastErrorLine() ?: "its log is open now")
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
        if (gamePath != null) startCore()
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
        try {
            NativeLibrary.stopEmulation()
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}
