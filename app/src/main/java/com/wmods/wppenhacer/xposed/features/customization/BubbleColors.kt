package com.wmods.wppenhacer.xposed.features.customization

import android.content.SharedPreferences
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.Drawable
import androidx.core.graphics.toColorInt
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator.loadBallonBorderDrawable
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator.loadBallonDateDrawable
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator.loadBubbleDrawableMethod
import com.wmods.wppenhacer.xposed.utils.DesignUtils
import com.wmods.wppenhacer.xposed.utils.Utils

class BubbleColors(loader: ClassLoader, preferences: SharedPreferences) :
    Feature(loader, preferences) {

    override fun doHook() {
        val properties = Utils.getProperties(xprefs, "custom_css", "custom_filters")
        val isIos27 = ThemeCoordinator.isIos27(xprefs)
        val isMiuix = ThemeCoordinator.isMiuix(xprefs)
        val isSkeuo = ThemeCoordinator.isSkeuoUi(xprefs)
        val ios27Bubbles = isIos27 && xprefs.getBoolean("ios27_bubbles", true)
        val miuixBubbles = isMiuix && xprefs.getBoolean("miuix_bubbles", true)
        val skeuoBubbles = isSkeuo && xprefs.getBoolean("skeuoui_bubbles", true)
        val miuixGreen = xprefs.getString("miuix_accent_mode", "blue") == "green"
        val bubbleColor = !isIos27 && !isMiuix && !isSkeuo && xprefs.getBoolean("bubble_color", false)
        val propEnabled = !isIos27 && !isMiuix && !isSkeuo && properties.getProperty("bubble_colors") == "true"

        val monetEnabled = !isIos27 && !isMiuix && !isSkeuo && DesignUtils.shouldUseMonetColors(xprefs)

        if (!ios27Bubbles && !miuixBubbles && !skeuoBubbles && !bubbleColor && !propEnabled && !monetEnabled) return

        val manualColors = if (bubbleColor) BubbleColorSettings.Colors(
            xprefs.getInt("bubble_left", 0), xprefs.getInt("bubble_right", 0)
        ) else null
        val palettes = HashMap<Boolean, BubbleColorSettings.Colors>()
        fun currentColors(): BubbleColorSettings.Colors? {
            if (!bubbleColor && !propEnabled && !monetEnabled) return null
            val nightMode = DesignUtils.isNightMode()
            return palettes.getOrPut(nightMode) {
                BubbleColorSettings.resolve(
                    manualColors, properties, monetEnabled, nightMode
                ) { color ->
                    val resolved = DesignUtils.checkSystemColor(color)
                    if (DesignUtils.isValidColor(resolved)) resolved.toColorInt() else 0
                } ?: BubbleColorSettings.Colors(0, 0)
            }
        }

        fun resolveRightColor(): Int = when {
            skeuoBubbles -> if (DesignUtils.isNightMode()) 0xFF2B6B22.toInt() else 0xFFA2E65C.toInt()
            ios27Bubbles -> if (DesignUtils.isNightMode()) 0xFF005C4B.toInt() else 0xFFD9FDD3.toInt()
            miuixBubbles -> if (miuixGreen) {
                if (DesignUtils.isNightMode()) 0xFF145C3E.toInt() else 0xFFD9FBE3.toInt()
            } else {
                if (DesignUtils.isNightMode()) 0xFF134886.toInt() else 0xFFDCEBFF.toInt()
            }
            else -> currentColors()?.right ?: 0
        }

        fun resolveLeftColor(): Int = when {
            skeuoBubbles -> if (DesignUtils.isNightMode()) 0xFF2D323B.toInt() else 0xFFECEFF4.toInt()
            ios27Bubbles -> if (DesignUtils.isNightMode()) 0xFF202224.toInt() else 0xFFFFFFFF.toInt()
            miuixBubbles -> if (DesignUtils.isNightMode()) 0xFF222428.toInt() else 0xFFF4F6FA.toInt()
            else -> currentColors()?.left ?: 0
        }
        }

        val dateWrapper = loadBallonDateDrawable(classLoader)
        dateWrapper.hook {
            after {
                val drawable = result as? Drawable ?: return@after
                val position = args[0] as Int
                val color = if (position == 3) resolveRightColor() else resolveLeftColor()
                if (color == 0) return@after
                drawable.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            }
        }

        val babblon = loadBallonBorderDrawable(classLoader)
        babblon.hook {
            after {
                val drawable = result as? Drawable ?: return@after
                val position = args[1] as Int
                val color = if (position == 3) resolveRightColor() else resolveLeftColor()
                if (color == 0) return@after
                drawable.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            }
        }

        val bubbleDrawableMethod = loadBubbleDrawableMethod(classLoader)
        bubbleDrawableMethod.hook {
            after {
                val position = args[0] as Int
                val draw = result as? Drawable ?: return@after
                val color = if (position == 3) resolveRightColor() else resolveLeftColor()
                if (color == 0) return@after
                draw.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            }
        }
    }

    override fun getPluginName(): String = "Bubble Colors"
}
