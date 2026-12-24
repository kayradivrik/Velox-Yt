package com.velox.studio.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Lightweight, zero-crash tactile feedback helper for flagship physical feel.
 * Never throws on custom OEM ROMs or when system haptics are disabled.
 */
object VeloxHaptics {

    /** Crisp micro-tick for Play/Pause, Next/Prev, Sort, Queue reorder, Sleep timer. */
    fun tick(view: View) {
        runCatching {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    /** Satisfying positive tap for Heart/Like, Save, and Cache Clear confirmation. */
    fun confirm(view: View) {
        runCatching {
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.VIRTUAL_KEY
            }
            view.performHapticFeedback(code)
        }
    }

    /** Subtle firm pulse for Swipe-to-Remove and Delete actions. */
    fun remove(view: View) {
        runCatching {
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.REJECT
            } else {
                HapticFeedbackConstants.LONG_PRESS
            }
            view.performHapticFeedback(code)
        }
    }
}
