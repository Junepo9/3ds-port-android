// 3DS PORT front end for the forked Azahar core.
//
// Copyright the 3DS Port Android project, 2026.
// Licensed under the GNU General Public License v3.0 or later (GPL-3.0-or-later), because it is
// compiled into the same app as the Azahar core (also GPL-3.0-or-later).
//
// This screen replaces Azahar's launcher as the app's entry point. It owns the render surface,
// prepares the core's user directory, hands it a game file and forwards our own touch controls
// straight into the core through NativeLibrary (the core's JNI surface).

package com.junepo9.ports3ds

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import org.citra.citra_emu.NativeLibrary

class PortActivity : Activity(), SurfaceHolder.Callback {
    private companion object {
        const val REQ_GAME = 1002
        val TEAL = 0xFF26C4A0.toInt()
        val PANEL = 0xCC101418.toInt()
    }

    private val ui = Handler(Looper.getMainLooper())

    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var surfaceView: SurfaceView
    private var surface: Surface? = null

    private var gamePath: String? = null
    private var coreStarted = false
    private var storageReady = false
    private var userDir: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        prepareStorage()
    }

    // ---------------------------------------------------------------- UI

    private fun buildUi() {
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        surfaceView = SurfaceView(this)
        surfaceView.holder.addCallback(this)
        root.addView(surfaceView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val top = LinearLayout(this)
        top.orientation = LinearLayout.VERTICAL
        top.setPadding(dp(16), dp(12), dp(16), dp(12))
        top.background = GradientDrawable().apply { setColor(PANEL); cornerRadius = dp(10).toFloat() }

        status = TextView(this).apply {
            text = "3DS PORT · starting"
            setTextColor(TEAL)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
        }
        detail = TextView(this).apply {
            text = "loading the native core…"
            setTextColor(Color.LTGRAY)
            textSize = 12f
        }
        top.addView(status)
        top.addView(detail)

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(actionButton("Select game") { pickGame() })
        bar.addView(actionButton("Start") { startCore() })
        bar.addView(actionButton("Stop") { stopCore() })
        top.addView(bar)

        val topParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        topParams.gravity = Gravity.TOP
        topParams.setMargins(dp(12), dp(12), dp(12), 0)
        root.addView(top, topParams)

        root.addView(dpad(), bottomStart())
        root.addView(faceButtons(), bottomEnd())
        root.addView(startSelect(), bottomCenter())

        setContentView(root)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun actionButton(label: String, onClick: () -> Unit): TextView {
        val view = TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = GradientDrawable().apply { setColor(TEAL); cornerRadius = dp(8).toFloat() }
            setOnClickListener { onClick() }
        }
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        params.setMargins(0, dp(8), dp(8), 0)
        view.layoutParams = params
        return view
    }

    private fun padButton(label: String, buttonId: Int): TextView {
        val view = TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(0x6626C4A0)
                cornerRadius = dp(22).toFloat()
            }
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        sendButton(buttonId, true); v.alpha = 0.6f
                    }
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        sendButton(buttonId, false); v.alpha = 1f
                    }
                }
                true
            }
        }
        val params = LinearLayout.LayoutParams(dp(46), dp(46))
        params.setMargins(dp(4), dp(4), dp(4), dp(4))
        view.layoutParams = params
        return view
    }

    private fun dpad(): View {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(centeredRow(padButton("▲", NativeLibrary.ButtonType.DPAD_UP)))
        val middle = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        middle.addView(padButton("◀", NativeLibrary.ButtonType.DPAD_LEFT))
        middle.addView(padButton("▼", NativeLibrary.ButtonType.DPAD_DOWN))
        middle.addView(padButton("▶", NativeLibrary.ButtonType.DPAD_RIGHT))
        column.addView(centeredRow(middle))
        return column
    }

    private fun faceButtons(): View {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        topRow.addView(padButton("X", NativeLibrary.ButtonType.BUTTON_X))
        topRow.addView(padButton("Y", NativeLibrary.ButtonType.BUTTON_Y))
        val bottomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottomRow.addView(padButton("A", NativeLibrary.ButtonType.BUTTON_A))
        bottomRow.addView(padButton("B", NativeLibrary.ButtonType.BUTTON_B))
        column.addView(centeredRow(topRow))
        column.addView(centeredRow(bottomRow))
        return column
    }

    private fun startSelect(): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(padButton("SEL", NativeLibrary.ButtonType.BUTTON_SELECT))
        row.addView(padButton("STA", NativeLibrary.ButtonType.BUTTON_START))
        return row
    }

    private fun centeredRow(child: View): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        row.addView(child)
        return row
    }

    private fun bottomStart(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            setMargins(dp(20), 0, 0, dp(24))
        }

    private fun bottomEnd(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            setMargins(0, 0, dp(20), dp(24))
        }

    private fun bottomCenter(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            setMargins(0, 0, 0, dp(20))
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
                NativeLibrary.createConfigFile()
                NativeLibrary.reloadSettings()
                storageReady = true
                setStatus("3DS PORT · core ready")
                setDetail(
                    "native core linked · user dir: ${dir.absolutePath}\n" +
                        "put system files in ${dir.absolutePath}/sysdata, then Select game"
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
            setDetail("${target.name} · ${target.length() / (1024 * 1024)} MB\npress Start to boot it")
            startCore()
        } catch (t: Throwable) {
            setStatus("3DS PORT · could not read that file")
            setDetail("${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun startCore() {
        val path = gamePath
        if (path == null) {
            setDetail("select a game file first (the .3ds image you dumped from your own cartridge)")
            return
        }
        val holder = surfaceView.holder
        if (surface == null) {
            setDetail("waiting for the render surface…")
            return
        }
        if (coreStarted) {
            setDetail("the core is already running · press Stop to end it")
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
            try {
                NativeLibrary.run(path)
            } catch (t: Throwable) {
                setStatus("3DS PORT · core stopped")
                setDetail("${t.javaClass.simpleName}: ${t.message}")
            } finally {
                coreStarted = false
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
        try {
            NativeLibrary.onGamePadEvent(
                NativeLibrary.TOUCHSCREEN_DEVICE,
                buttonId,
                if (pressed) NativeLibrary.ButtonState.PRESSED else NativeLibrary.ButtonState.RELEASED
            )
        } catch (_: Throwable) {
        }
    }

    // --------------------------------------------------------- surface events

    override fun surfaceCreated(holder: SurfaceHolder) {
        surface = holder.surface
        if (gamePath != null) startCore()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surface = holder.surface
        try {
            NativeLibrary.updateFramebuffer(
                resources.configuration.orientation ==
                    android.content.res.Configuration.ORIENTATION_PORTRAIT
            )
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
