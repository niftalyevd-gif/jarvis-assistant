
package com.user.jarvis

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.core.graphics.ColorUtils

object ThemeUtil {

    fun apply(view: View, accent: Int) {
        when (view.tag) {
            "accent" -> {
                if (view is ImageView) {
                    view.setColorFilter(accent)
                } else if (view is TextView) {
                    view.setTextColor(accent)
                }
            }

            "stroke2" -> setStroke(view, 2, accent)

            "stroke1" -> setStroke(
                view,
                2,
                ColorUtils.setAlphaComponent(accent, 0xCC)
            )

            "glow" -> {
                val bg = view.background?.mutate()
                if (bg is GradientDrawable) {
                    bg.setColor(
                        ColorUtils.setAlphaComponent(accent, 0x66)
                    )
                }
            }

            "switch" -> if (view is Switch) {
                tintSwitch(view, accent)
            }

            "seek" -> if (view is SeekBar) {
                tintSeek(view, accent)
            }
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                apply(view.getChildAt(i), accent)
            }
        }
    }

    private fun setStroke(
        view: View,
        widthDp: Int,
        color: Int
    ) {
        val bg = view.background?.mutate()

        if (bg is GradientDrawable) {
            bg.setStroke(
                (widthDp * view.resources.displayMetrics.density).toInt(),
                color
            )
        }
    }

    fun tintSwitch(sw: Switch, accent: Int) {
        val checked = intArrayOf(android.R.attr.state_checked)
        val other = intArrayOf()

        sw.thumbTintList = ColorStateList(
            arrayOf(checked, other),
            intArrayOf(accent, 0xFFB0BEC5.toInt())
        )

        sw.trackTintList = ColorStateList(
            arrayOf(checked, other),
            intArrayOf(
                ColorUtils.setAlphaComponent(accent, 0x88),
                0x44FFFFFF
            )
        )
    }

    fun tintSeek(seek: SeekBar, accent: Int) {
        seek.progressTintList = ColorStateList.valueOf(accent)
        seek.thumbTintList = ColorStateList.valueOf(accent)

        seek.progressBackgroundTintList =
            ColorStateList.valueOf(0x44FFFFFF)
    }
}
