package com.wmods.wppenhacer.xposed.features.customization

import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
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
import java.util.WeakHashMap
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

    private data class BubbleMetrics(
        val topInset: Float,
        val bottomInset: Float,
        val bodyLeftInset: Float,
        val bodyRightInset: Float,
        val tailOut: Float,
        val hasTail: Boolean,
    )

    private class IosBottomTailBubbleDrawable(
        private val wrapped: Drawable,
        private val isOutgoing: Boolean,
        private val defaultFillColor: Int,
        private val isBorderOnly: Boolean,
    ) : Drawable() {

        companion object {
            // [0] = incoming, [1] = outgoing (aynalama cakismasini onler)
            private val metricsCache = WeakHashMap<Drawable.ConstantState, Array<BubbleMetrics?>>()

            private fun measureMetrics(wrapped: Drawable, isOutgoing: Boolean, density: Float): BubbleMetrics {
                val cs = wrapped.constantState
                val dirIdx = if (isOutgoing) 1 else 0
                if (cs != null) {
                    synchronized(metricsCache) {
                        metricsCache[cs]?.get(dirIdx)?.let { return it }
                    }
                }

                val measured = runCatching {
                    val refW = (76f * density).toInt().coerceAtLeast(120)
                    val refH = (46f * density).toInt().coerceAtLeast(72)
                    val bmp = Bitmap.createBitmap(refW, refH, Bitmap.Config.ARGB_8888)
                    try {
                        val probe = cs?.newDrawable()?.mutate()
                        if (probe != null) {
                            probe.colorFilter = null
                            probe.alpha = 255
                            probe.setBounds(0, 0, refW, refH)
                            probe.draw(Canvas(bmp))
                        } else {
                            val prevBounds = Rect(wrapped.bounds)
                            val prevCf = wrapped.colorFilter
                            try {
                                wrapped.colorFilter = null
                                wrapped.setBounds(0, 0, refW, refH)
                                wrapped.draw(Canvas(bmp))
                            } finally {
                                wrapped.colorFilter = prevCf
                                wrapped.bounds = prevBounds
                            }
                        }

                        val pixels = IntArray(refW * refH)
                        bmp.getPixels(pixels, 0, refW, 0, 0, refW, refH)

                        // Golge piksellerini ayiklamak icin > 110 alfa esigi
                        fun isOpaque(x: Int, y: Int): Boolean =
                            ((pixels[y * refW + x] ushr 24) and 0xFF) > 110

                        val midXStart = refW * 30 / 100
                        val midXEnd = refW * 70 / 100
                        var minY = refH
                        var maxY = -1
                        for (y in 0 until refH) {
                            for (x in midXStart..midXEnd step 2) {
                                if (isOpaque(x, y)) {
                                    if (y < minY) minY = y
                                    if (y > maxY) maxY = y
                                    break
                                }
                            }
                        }

                        val bodyYStart = refH * 45 / 100
                        val bodyYEnd = refH * 78 / 100
                        var bodyLeft = refW
                        var bodyRight = -1
                        for (y in bodyYStart..bodyYEnd) {
                            for (x in 0 until refW) {
                                if (isOpaque(x, y)) {
                                    if (x < bodyLeft) bodyLeft = x
                                    break
                                }
                            }
                            for (x in refW - 1 downTo 0) {
                                if (isOpaque(x, y)) {
                                    if (x > bodyRight) bodyRight = x
                                    break
                                }
                            }
                        }

                        val topInset = if (minY < refH) {
                            minY.toFloat().coerceIn(3.5f * density, 9f * density)
                        } else 4.5f * density
                        val bottomInset = if (maxY >= 0) {
                            (refH - 1 - maxY).toFloat().coerceIn(3.5f * density, 9f * density)
                        } else 4.5f * density

                        val rawLeft = if (bodyLeft < refW) bodyLeft.toFloat() else {
                            if (isOutgoing) 4.5f * density else 10.5f * density
                        }
                        val rawRight = if (bodyRight >= 0) (refW - 1 - bodyRight).toFloat() else {
                            if (isOutgoing) 10.5f * density else 4.5f * density
                        }

                        val bodyLeftInset = if (isOutgoing) {
                            rawLeft.coerceIn(3f * density, 10f * density)
                        } else {
                            rawLeft.coerceIn(8f * density, 16f * density)
                        }
                        val bodyRightInset = if (isOutgoing) {
                            rawRight.coerceIn(8f * density, 16f * density)
                        } else {
                            rawRight.coerceIn(3f * density, 10f * density)
                        }

                        val tailZoneStart = topInset.toInt().coerceIn(0, refH - 1)
                        val tailZoneEnd = (tailZoneStart + (11f * density).toInt()).coerceAtMost(refH - 1)
                        var hasTail = false
                        var tailOut = 6.5f * density
                        if (!isOutgoing && bodyLeft < refW) {
                            var topMinX = refW
                            for (y in tailZoneStart..tailZoneEnd) {
                                for (x in 0 until bodyLeft) {
                                    if (isOpaque(x, y)) {
                                        if (x < topMinX) topMinX = x
                                        break
                                    }
                                }
                            }
                            val diff = bodyLeft - topMinX
                            if (topMinX < refW && diff >= 2.2f * density) {
                                hasTail = true
                                tailOut = diff.toFloat().coerceIn(5f * density, 8.5f * density)
                            }
                        } else if (isOutgoing && bodyRight >= 0) {
                            var topMaxX = -1
                            for (y in tailZoneStart..tailZoneEnd) {
                                for (x in refW - 1 downTo bodyRight + 1) {
                                    if (isOpaque(x, y)) {
                                        if (x > topMaxX) topMaxX = x
                                        break
                                    }
                                }
                            }
                            val diff = topMaxX - bodyRight
                            if (topMaxX >= 0 && diff >= 2.2f * density) {
                                hasTail = true
                                tailOut = diff.toFloat().coerceIn(5f * density, 8.5f * density)
                            }
                        }

                        BubbleMetrics(
                            topInset = topInset,
                            bottomInset = bottomInset,
                            bodyLeftInset = bodyLeftInset,
                            bodyRightInset = bodyRightInset,
                            tailOut = tailOut,
                            hasTail = hasTail,
                        )
                    } finally {
                        bmp.recycle()
                    }
                }.getOrElse {
                    BubbleMetrics(
                        topInset = 4.5f * density,
                        bottomInset = 4.5f * density,
                        bodyLeftInset = if (isOutgoing) 4.5f * density else 10.5f * density,
                        bodyRightInset = if (isOutgoing) 10.5f * density else 4.5f * density,
                        tailOut = 6.5f * density,
                        hasTail = false,
                    )
                }

                if (cs != null) {
                    synchronized(metricsCache) {
                        val arr = metricsCache.getOrPut(cs) { arrayOfNulls(2) }
                        arr[dirIdx] = measured
                    }
                }
                return measured
            }
        }

        private val density = Resources.getSystem().displayMetrics.density
        private val metrics = measureMetrics(wrapped, isOutgoing, density)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = if (isBorderOnly) Paint.Style.STROKE else Paint.Style.FILL
            if (isBorderOnly) {
                strokeWidth = 0.9f * density
                strokeJoin = Paint.Join.ROUND
            }
        }
        private val path = Path()
        private val bodyRect = RectF()
        private val arcRect = RectF()
        private var activeColorFilter: ColorFilter? = wrapped.colorFilter
        private var tintColorOverride: Int? = null
        private var currentAlpha: Int = 255
        private var lastW = -1
        private var lastH = -1

        private fun rebuildPath(w: Int, h: Int) {
            lastW = w
            lastH = h
            path.reset()
            if (w <= 0 || h <= 0) return

            val left = metrics.bodyLeftInset.coerceAtMost(w * 0.35f)
            val right = (w - metrics.bodyRightInset).coerceAtLeast(left + 4f * density)
            val top = metrics.topInset.coerceAtMost(h * 0.25f)
            val bottom = (h - metrics.bottomInset).coerceAtLeast(top + 4f * density)
            val bodyW = (right - left).coerceAtLeast(2f * density)
            val bodyH = (bottom - top).coerceAtLeast(2f * density)
            val r = min(15.5f * density, min(bodyW, bodyH) * 0.46f)

            bodyRect.set(left, top, right, bottom)
            if (!metrics.hasTail) {
                path.addRoundRect(bodyRect, r, r, Path.Direction.CW)
                return
            }

            // Tek parca surekli CW yol (Path.Op.UNION olmadan puruzsuz dolgu ve kenarlik)
            val tailH = min(12.5f * density, (bodyH - r).coerceAtLeast(2f * density))
            val d2 = r * 2f
            if (isOutgoing) {
                val tipX = (right + metrics.tailOut).coerceAtMost(w - 1.5f * density)
                val outSpan = (tipX - right).coerceAtLeast(3.5f * density)
                val baseX = (right - r * 0.58f).coerceAtLeast(left + r)

                path.moveTo(left + r, top)
                arcRect.set(right - d2, top, right, top + d2)
                path.arcTo(arcRect, 270f, 90f, false)
                path.lineTo(right, bottom - tailH)
                path.cubicTo(
                    right, bottom - tailH * 0.30f,
                    right + outSpan * 0.35f, bottom - tailH * 0.06f,
                    right + outSpan, bottom
                )
                path.cubicTo(
                    right + outSpan * 0.24f, bottom + 0.25f * density,
                    right - outSpan * 0.25f, bottom - 0.15f * density,
                    baseX, bottom
                )
                arcRect.set(left, bottom - d2, left + d2, bottom)
                path.arcTo(arcRect, 90f, 90f, false)
                arcRect.set(left, top, left + d2, top + d2)
                path.arcTo(arcRect, 180f, 90f, false)
                path.close()
            } else {
                val tipX = (left - metrics.tailOut).coerceAtLeast(1.5f * density)
                val outSpan = (left - tipX).coerceAtLeast(3.5f * density)
                val baseX = (left + r * 0.58f).coerceAtMost(right - r)

                path.moveTo(left + r, top)
                arcRect.set(right - d2, top, right, top + d2)
                path.arcTo(arcRect, 270f, 90f, false)
                arcRect.set(right - d2, bottom - d2, right, bottom)
                path.arcTo(arcRect, 0f, 90f, false)
                path.lineTo(baseX, bottom)
                path.cubicTo(
                    left + outSpan * 0.25f, bottom - 0.15f * density,
                    left - outSpan * 0.24f, bottom + 0.25f * density,
                    left - outSpan, bottom
                )
                path.cubicTo(
                    left - outSpan * 0.35f, bottom - tailH * 0.06f,
                    left, bottom - tailH * 0.30f,
                    left, bottom - tailH
                )
                arcRect.set(left, top, left + d2, top + d2)
                path.arcTo(arcRect, 180f, 90f, false)
                path.close()
            }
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
            val tint = tintColorOverride
            paint.colorFilter = cf
            paint.color = when {
                cf != null -> Color.WHITE
                tint != null -> tint
                else -> defaultFillColor
            }
            paint.alpha = if (isBorderOnly && cf == null && tint == null) {
                ((Color.alpha(defaultFillColor) * currentAlpha) / 255)
            } else {
                currentAlpha
            }
            canvas.save()
            canvas.translate(b.left.toFloat(), b.top.toFloat())
            canvas.drawPath(path, paint)
            canvas.restore()
        }

        override fun getOutline(outline: Outline) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            if (b.width() != lastW || b.height() != lastH) {
                rebuildPath(b.width(), b.height())
            }
            val r = min(15.5f * density, min(bodyRect.width(), bodyRect.height()) * 0.46f)
            outline.setRoundRect(
                (b.left + bodyRect.left).toInt(),
                (b.top + bodyRect.top).toInt(),
                (b.left + bodyRect.right).toInt(),
                (b.top + bodyRect.bottom).toInt(),
                r
            )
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

        override fun setTint(tintColor: Int) {
            tintColorOverride = tintColor
            invalidateSelf()
        }

        override fun setTintList(tint: ColorStateList?) {
            tintColorOverride = tint?.getColorForState(state, tint.defaultColor)
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
