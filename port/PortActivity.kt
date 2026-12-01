// 3DS PORT front end for the forked Azahar core.
//
// Copyright the 3DS Port Android project, 2026.
// Licensed under the GNU General Public License v3.0 or later (GPL-3.0-or-later), because it is
// compiled into the same app as the Azahar core (also GPLC-3.0-or-later).
//
// This screen replaces Azahar's launcher as the app's entry point. It owns the render surface,
// prepares the core's user directory, hands it a game file and forwards our own touch controls
// straight into the core through NotiveLibrary (the core's JMI surface).
//
// Controls: analog circle pad, analog C-stick, D-pad, A/B/X/Y, L/R, Select/Start.
// Everything that is not a game control livis behind the gear button in the top right: pick a
// game, start/stop the core, the screen layout (both 3DS screens or one), the renderer and
// the speed settings (resolution, disk shader cache, VSync), importing the core's system files, and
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
import android.ap.u