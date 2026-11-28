package com.wmods.wppenhacer.xposed.features.customization

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.ViewHookDispatcher
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.utils.Utils
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

class SkeuoUITheme(loader: ClassLoader, preferences: SharedPreferences) :
    Feature(loader, preferences) {

    private val idNameCache = ConcurrentHashMap<Int, String>()
    private val styledViews = Collections.newSetFromMap(WeakHashMap<View, Boolean>())

    @Volatile private var linenShader: BitmapShader? = null
    @Volatile private var brushedShader: BitmapShader? = null

    override fun getPluginName(): String = "SkeuoUITheme"

    override fun doHook() {
        if (!ThemeCoordinator.isSkeuoUi(xprefs)) return

        val tactileUi = xprefs.getBoolean("skeuoui_tactile_ui", true)
        val wallpaperActive = ThemeCoordinator.isSkeuoUiWallpaperActive(xprefs)

        WppCore.addListenerActivity { activity, state ->
            if (state != WppCore.ActivityChangeState.ChangeType.RESUMED &&
                state != WppCore.ActivityChangeState.ChangeType.STARTED
            ) return@addListenerActivity
            if (isExcludedActivity(activity)) return@addListenerActivity
            activity.runOnUiThread {
                runCatching { styleActivity(activity, tactileUi, wallpaperActive) }
            }
        }

        if (tactileUi) {
            ViewHookDispatcher.onAttachedToWindow(this) { view ->
                runCatching { onViewAttached(view) }
            }
        }
    }

    private fun styleActivity(activity: Activity, tactileUi: Boolean, wallpaperActive: Boolean) {
        val dark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val root = activity.window?.decorView ?: return

        if (!wallpaperActive) {
            root.background = ProceduralSurfaceDrawable(getLinenShader(dark), dark)
        }

        if (!tactileUi) return

        val toolbarId = Utils.getID("toolbar", "id")
        val toolbar = if (toolbarId > 0) activity.findViewById<View>(toolbarId) else null
        if (toolbar != null) {
            toolbar.backgroundTintList = null
            toolbar.background = GlossyNavBarDrawable(dark, activity.resources.displayMetrics.density)
            if (toolbar is ViewGroup) {
                walkViews(toolbar, 0, 4) { v ->
                    if (v is TextView) {
                        v.setTextColor(0xFFFFFFFF.toInt())
                        v.setShadowLayer(1.5f, 0f, -1.5f, 0xCC000000.toInt())
                    }
                }
            }
        }
    }

    private fun onViewAttached(view: View) {
        if (!styledViews.add(view)) return
        val name = idName(view) ?: return
        val dark = (view.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val d = view.resources.displayMetrics.density

        when {
            name == "fab" || name == "fab_aux" || name.endsWith("_fab") -> {
                view.backgroundTintList = null
                view.background = MetallicBevelDrawable(
                    cornerPx = 14f * d,
                    accent = true,
                    dark = dark,
                    density = d,
                )
                view.elevation = 6f * d
            }
            name.contains("filter_chip") || name.contains("inbox_filter") -> {
                view.backgroundTintList = null
                view.background = StateListDrawable().apply {
                    addState(
                        intArrayOf(android.R.attr.state_selected),
                        MetallicBevelDrawable(18f * d, accent = false, dark = dark, density = d, activeLed = true),
                    )
                    addState(
                        intArrayOf(android.R.attr.state_checked),
                        MetallicBevelDrawable(18f * d, accent = false, dark = dark, density = d, activeLed = true),
                    )
                    addState(
                        intArrayOf(),
                        MetallicBevelDrawable(18f * d, accent = false, dark = dark, density = d, activeLed = false),
                    )
                }
                if (view is TextView) {
                    view.setShadowLayer(1f, 0f, if (dark) -1f else 1f, if (dark) 0xBB000000.toInt() else 0xAAFFFFFF.toInt())
                }
            }
            name == "input_layout_content" || name == "entry" || name == "my_search_bar" -> {
                view.backgroundTintList = null
                view.background = RecessedWellDrawable(18f * d, dark, d)
            }
        }
    }

    private fun getLinenShader(dark: Boolean): BitmapShader {
        linenShader?.let { return it }
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val base = if (dark) 0xFF282C33.toInt() else 0xFF9EA5AE.toInt()
        val r0 = Color.red(base)
        val g0 = Color.green(base)
        val b0 = Color.blue(base)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val hThread = if (y % 2 == 0) 6 else -5
                val vThread = if (x % 3 == 0) 4 else -3
                val grain = ((x * 37 + y * 17) % 11) - 5
                val delta = (hThread + vThread + grain) / 2
                pixels[y * size + x] = Color.rgb(
                    (r0 + delta).coerceIn(0, 255),
                    (g0 + delta).coerceIn(0, 255),
                    (b0 + delta).coerceIn(0, 255),
                )
            }
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
            linenShader = it
        }
    }

    private fun idName(v: View): String? {
        val id = v.id
        if (id == View.NO_ID || id <= 0) return null
        return idNameCache.computeIfAbsent(id) {
            runCatching { v.resources.getResourceEntryName(it) }.getOrDefault("")
        }.ifEmpty { null }
    }

    private fun walkViews(v: View, depth: Int, maxDepth: Int, fn: (View) -> Unit) {
        if (depth > maxDepth) return
        fn(v)
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) walkViews(v.getChildAt(i), depth + 1, maxDepth, fn)
        }
    }

    private fun isExcludedActivity(activity: Activity): Boolean {
        val name = activity.javaClass.name
        return name.contains("Camera", true) || name.contains("MediaView", true) || name.contains("Call", true)
    }

    private class ProceduralSurfaceDrawable(
        private val shader: BitmapShader,
        private val dark: Boolean,
    ) : Drawable() {
        private val paint = Paint()
        private val vigPaint = Paint()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            paint.shader = shader
            canvas.drawRect(b, paint)
            vigPaint.shader = LinearGradient(
                0f, b.top.toFloat(), 0f, b.bottom.toFloat(),
                intArrayOf(
                    if (dark) 0x55000000 else 0x26000000,
                    0x00000000,
                    if (dark) 0x66000000 else 0x38000000,
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(b, vigPaint)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    private class GlossyNavBarDrawable(
        private val dark: Boolean,
        private val density: Float,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val colors = if (dark) {
                intArrayOf(0xFF4F5661.toInt(), 0xFF333942.toInt(), 0xFF1E2229.toInt(), 0xFF282D36.toInt())
            } else {
                intArrayOf(0xFF9EB0C7.toInt(), 0xFF778DA9.toInt(), 0xFF5D7596.toInt(), 0xFF6B84A6.toInt())
            }
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                0f, b.top.toFloat(), 0f, b.bottom.toFloat(),
                colors,
                floatArrayOf(0f, 0.495f, 0.505f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(b, paint)

            paint.shader = null
            paint.strokeWidth = 1f * density
            paint.color = 0x66FFFFFF.toInt()
            canvas.drawLine(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.top.toFloat(), paint)
            paint.color = 0xCC000000.toInt()
            canvas.drawLine(b.left.toFloat(), b.bottom - 0.5f * density, b.right.toFloat(), b.bottom - 0.5f * density, paint)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    private class MetallicBevelDrawable(
        private val cornerPx: Float,
        private val accent: Boolean,
        private val dark: Boolean,
        private val density: Float,
        private val activeLed: Boolean = false,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private var pressed = false

        override fun isStateful(): Boolean = true

        override fun onStateChange(state: IntArray): Boolean {
            val now = state.contains(android.R.attr.state_pressed)
            if (now != pressed) {
                pressed = now
                invalidateSelf()
                return true
            }
            return false
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val inset = 1f * density
            rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)

            val grad = when {
                accent && pressed -> intArrayOf(0xFF1F4E8C.toInt(), 0xFF2B67B0.toInt())
                accent -> intArrayOf(0xFF5CA4F2.toInt(), 0xFF2B6CB8.toInt(), 0xFF1D4F8E.toInt())
                dark && pressed -> intArrayOf(0xFF22262C.toInt(), 0xFF333942.toInt())
                dark -> intArrayOf(0xFF4D545F.toInt(), 0xFF353B44.toInt(), 0xFF262B32.toInt())
                pressed -> intArrayOf(0xFFB4BCC6.toInt(), 0xFFD6DCE4.toInt())
                else -> intArrayOf(0xFFF3F6FA.toInt(), 0xFFD2D8E0.toInt(), 0xFFB8C0CA.toInt())
            }
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, grad, null, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)

            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.1f * density
            paint.color = if (pressed) 0x88000000.toInt() else if (dark) 0x55FFFFFF.toInt() else 0xCCFFFFFF.toInt()
            canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)

            if (activeLed) {
                val cx = rect.left + 8f * density
                val cy = rect.centerY()
                paint.style = Paint.Style.FILL
                paint.color = 0x5500F0D4.toInt()
                canvas.drawCircle(cx, cy, 4.5f * density, paint)
                paint.color = 0xFF00F0D4.toInt()
                canvas.drawCircle(cx, cy, 2.2f * density, paint)
            }
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class RecessedWellDrawable(
        private val cornerPx: Float,
        private val dark: Boolean,
        private val density: Float,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val inset = 1f * density
            rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)

            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                0f, rect.top, 0f, rect.bottom,
                if (dark) intArrayOf(0xFF14171C.toInt(), 0xFF1F242C.toInt())
                else intArrayOf(0xFFD5DBE3.toInt(), 0xFFF7F9FC.toInt()),
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)

            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f * density
            paint.color = if (dark) 0x55000000.toInt() else 0x44000000.toInt()
            canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
