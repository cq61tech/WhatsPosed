package com.wmods.wppenhacer.xposed.features.customization

import android.content.SharedPreferences
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.core.graphics.toColorInt
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator.loadBallonBorderDrawable
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator.loadBallonDateDrawable
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator.loadBubbleDrawableMethod
import com.wmods.wppenhacer.xposed.utils.DesignUtils
import com.wmods.wppenhacer.xposed.utils.Utils
import kotlin.math.min

class BubbleColors(loader: ClassLoader, preferences: SharedPreferences) :
    Feature(loader, preferences) {

    override fun doHook() {
        val properties = Utils.getProperties(xprefs, "custom_css", "custom_filters")
        val isIos27 = ThemeCoordinator.isIos27(xprefs)
        val isMiuix = ThemeCoordinator.isMiuix(xprefs)
        val isSkeuo = ThemeCoordinator.isSkeuoUi(xprefs)
        val ios27Bubbles = isIos27 && xprefs.getBoolean("ios27_bubbles", true)
        val ios27BottomTail = isIos27 && xprefs.getBoolean("ios27_bottom_tail_bubbles", true)
        val miuixBubbles = isMiuix && xprefs.getBoolean("miuix_bubbles", true)
        val skeuoBubbles = isSkeuo && xprefs.getBoolean("skeuoui_bubbles", true)
        val miuixGreen = xprefs.getString("miuix_accent_mode", "blue") == "green"
        val bubbleColor = xprefs.getBoolean("bubble_color", false)
        val propEnabled = properties.getProperty("bubble_colors") == "true"

        if (!ios27Bubbles && !ios27BottomTail && !miuixBubbles && !skeuoBubbles && !bubbleColor && !propEnabled) return

        val manualLeftColor = if (bubbleColor) xprefs.getInt("bubble_left", 0)
        else if (propEnabled) DesignUtils.checkSystemColor(properties.getProperty("bubble_left", "#00000000")).toColorInt()
        else 0

        val manualRightColor = if (bubbleColor) xprefs.getInt("bubble_right", 0)
        else if (propEnabled) DesignUtils.checkSystemColor(properties.getProperty("bubble_right", "#00000000")).toColorInt()
        else 0

        fun resolveRightColor(): Int = when {
            manualRightColor != 0 -> manualRightColor
            skeuoBubbles -> if (DesignUtils.isNightMode()) 0xFF2B6B22.toInt() else 0xFFA2E65C.toInt()
            ios27Bubbles -> if (DesignUtils.isNightMode()) 0xFF005C4B.toInt() else 0xFFD9FDD3.toInt()
            miuixBubbles -> if (miuixGreen) {
                if (DesignUtils.isNightMode()) 0xFF145C3E.toInt() else 0xFFD9FBE3.toInt()
            } else {
                if (DesignUtils.isNightMode()) 0xFF134886.toInt() else 0xFFDCEBFF.toInt()
            }
            else -> 0
        }

        fun resolveLeftColor(): Int = when {
            manualLeftColor != 0 -> manualLeftColor
            skeuoBubbles -> if (DesignUtils.isNightMode()) 0xFF2D323B.toInt() else 0xFFECEFF4.toInt()
            ios27Bubbles -> if (DesignUtils.isNightMode()) 0xFF202224.toInt() else 0xFFFFFFFF.toInt()
            miuixBubbles -> if (DesignUtils.isNightMode()) 0xFF222428.toInt() else 0xFFF4F6FA.toInt()
            else -> 0
        }

        fun fallbackBubbleFill(isOutgoing: Boolean): Int {
            val night = DesignUtils.isNightMode()
            return if (isOutgoing) {
                if (night) 0xFF005C4B.toInt() else 0xFFD9FDD3.toInt()
            } else {
                if (night) 0xFF202224.toInt() else 0xFFFFFFFF.toInt()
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
                val target = if (ios27BottomTail && (position == 2 || position == 3)) {
                    IosBottomTailBubbleDrawable(
                        wrapped = drawable,
                        isOutgoing = position == 3,
                        defaultFillColor = if (DesignUtils.isNightMode()) 0x22FFFFFF else 0x18000000,
                        isBorderOnly = true,
                    ).also { result = it }
                } else {
                    drawable
                }
                val color = if (position == 3) resolveRightColor() else resolveLeftColor()
                if (color == 0) return@after
                if (!ios27BottomTail || (position != 2 && position != 3)) {
                    target.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
                }
            }
        }

        val bubbleDrawableMethod = loadBubbleDrawableMethod(classLoader)
        bubbleDrawableMethod.hook {
            after {
                val position = args[0] as Int
                val draw = result as? Drawable ?: return@after
                val target = if (ios27BottomTail && (position == 2 || position == 3)) {
                    IosBottomTailBubbleDrawable(
                        wrapped = draw,
                        isOutgoing = position == 3,
                        defaultFillColor = fallbackBubbleFill(position == 3),
                        isBorderOnly = false,
                    ).also { result = it }
                } else {
                    draw
                }
                val color = if (position == 3) resolveRightColor() else resolveLeftColor()
                if (color == 0) return@after
                target.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
            }
        }
    }

    override fun getPluginName(): String = "Bubble Colors"

    private class IosBottomTailBubbleDrawable(
        private val wrapped: Drawable,
        private val isOutgoing: Boolean,
        private val defaultFillColor: Int,
        private val isBorderOnly: Boolean,
    ) : Drawable() {

        private val density = Resources.getSystem().displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = if (isBorderOnly) Paint.Style.STROKE else Paint.Style.FILL
            if (isBorderOnly) strokeWidth = 0.9f * density
        }
        private val path = Path()
        private val bodyRect = RectF()
        private val tmpPad = Rect()
        private var activeColorFilter: ColorFilter? = wrapped.colorFilter
        private var currentAlpha: Int = 255
        private var lastW = -1
        private var lastH = -1

        private fun rebuildPath(w: Int, h: Int) {
            lastW = w
            lastH = h
            path.reset()
            if (w <= 0 || h <= 0) return

            tmpPad.setEmpty()
            wrapped.getPadding(tmpPad)
            val asym = if (isOutgoing) (tmpPad.right - tmpPad.left).toFloat() else (tmpPad.left - tmpPad.right).toFloat()
            val tailW = if (asym >= 2f * density) {
                asym.coerceIn(5.5f * density, 9.5f * density)
            } else {
                6.5f * density
            }
            val sideInset = 1.5f * density
            val vInset = 1f * density

            val left = if (isOutgoing) sideInset else tailW
            val right = if (isOutgoing) w - tailW else w - sideInset
            val top = vInset
            val bottom = h - vInset
            val bodyW = (right - left).coerceAtLeast(2f * density)
            val bodyH = (bottom - top).coerceAtLeast(2f * density)
            val r = min(16.5f * density, min(bodyW, bodyH) * 0.48f)

            bodyRect.set(left, top, right, bottom)
            path.addRoundRect(bodyRect, r, r, Path.Direction.CW)

            // iOS alt kose kuyrugu
            val tailH = min(13f * density, bodyH * 0.46f)
            val tipOut = (tailW * 0.88f).coerceAtLeast(4.5f * density)
            val tailPath = Path()
            if (isOutgoing) {
                val baseX = right - r * 0.55f
                tailPath.moveTo(right, bottom - tailH)
                tailPath.cubicTo(
                    right, bottom - tailH * 0.34f,
                    right + tipOut * 0.35f, bottom - tailH * 0.08f,
                    right + tipOut, bottom
                )
                tailPath.cubicTo(
                    right + tipOut * 0.25f, bottom + 0.4f * density,
                    right - tipOut * 0.35f, bottom - 0.6f * density,
                    baseX, bottom - 0.8f * density
                )
                tailPath.lineTo(baseX, bottom - tailH)
                tailPath.close()
            } else {
                val baseX = left + r * 0.55f
                tailPath.moveTo(left, bottom - tailH)
                tailPath.cubicTo(
                    left, bottom - tailH * 0.34f,
                    left - tipOut * 0.35f, bottom - tailH * 0.08f,
                    left - tipOut, bottom
                )
                tailPath.cubicTo(
                    left - tipOut * 0.25f, bottom + 0.4f * density,
                    left + tipOut * 0.35f, bottom - 0.6f * density,
                    baseX, bottom - 0.8f * density
                )
                tailPath.lineTo(baseX, bottom - tailH)
                tailPath.close()
            }
            path.op(tailPath, Path.Op.UNION)
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width()
            val h = b.height()
            if (w <= 0 || h <= 0) return
            if (w != lastW || h != lastH) {
                rebuildPath(w, h)
            }
            val cf = activeColorFilter ?: wrapped.colorFilter
            paint.colorFilter = if (isBorderOnly) null else cf
            paint.color = when {
                isBorderOnly -> defaultFillColor
                cf != null -> Color.WHITE
                else -> defaultFillColor
            }
            paint.alpha = if (isBorderOnly) ((Color.alpha(defaultFillColor) * currentAlpha) / 255) else currentAlpha
            canvas.save()
            canvas.translate(b.left.toFloat(), b.top.toFloat())
            canvas.drawPath(path, paint)
            canvas.restore()
        }

        override fun getPadding(padding: Rect): Boolean = wrapped.getPadding(padding)

        override fun getIntrinsicWidth(): Int = wrapped.intrinsicWidth

        override fun getIntrinsicHeight(): Int = wrapped.intrinsicHeight

        override fun getMinimumWidth(): Int = wrapped.minimumWidth

        override fun getMinimumHeight(): Int = wrapped.minimumHeight

        override fun mutate(): Drawable {
            wrapped.mutate()
            return this
        }

        override fun setAlpha(alpha: Int) {
            currentAlpha = alpha.coerceIn(0, 255)
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            activeColorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
