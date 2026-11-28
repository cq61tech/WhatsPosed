package com.wmods.wppenhacer.xposed.features.customization

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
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
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.FeatureLoader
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

        ViewHookDispatcher.onAttachedToWindow(this) { view ->
            runCatching { onViewAttached(view, tactileUi, wallpaperActive) }
        }
    }

    private fun resolveAccent(ctx: Context, dark: Boolean): Int {
        return when (xprefs.getString("skeuoui_accent_mode", "green") ?: "green") {
            "blue" -> if (dark) 0xFF4A90E2.toInt() else 0xFF2E6DA4.toInt()
            "silver" -> if (dark) 0xFF8A95A5.toInt() else 0xFF5A6676.toInt()
            "monet" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    ContextCompat.getColor(
                        ctx,
                        if (dark) android.R.color.system_accent1_300 else android.R.color.system_accent1_600
                    )
                }.getOrDefault(if (dark) 0xFF2EC85A.toInt() else 0xFF24A848.toInt())
            } else {
                if (dark) 0xFF2EC85A.toInt() else 0xFF24A848.toInt()
            }
            else -> if (dark) 0xFF2EC85A.toInt() else 0xFF24A848.toInt()
        }
    }

    private fun styleActivity(activity: Activity, tactileUi: Boolean, wallpaperActive: Boolean) {
        val dark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val d = activity.resources.displayMetrics.density
        val root = activity.window?.decorView ?: return

        if (!wallpaperActive) {
            root.background = ProceduralSurfaceDrawable(getLinenShader(dark), dark)
        }

        if (tactileUi) {
            val toolbarId = Utils.getID("toolbar", "id")
            val toolbar = if (toolbarId > 0) activity.findViewById<View>(toolbarId) else null
            if (toolbar != null) {
                toolbar.backgroundTintList = null
                toolbar.background = GlossyNavBarDrawable(dark, wallpaperActive, d)
                if (toolbar is ViewGroup) {
                    walkViews(toolbar, 0, 4) { v ->
                        if (v is TextView) {
                            v.setTextColor(0xFFFFFFFF.toInt())
                            v.setShadowLayer(2f, 0f, -1.5f, 0xCC000000.toInt())
                        }
                    }
                }
            }
        }

        if (wallpaperActive && isHomeActivity(activity)) {
            walkViews(root, 0, 10) { v ->
                if (v is TextView) enhanceWallpaperText(v, dark)
            }
        }
    }

    private fun onViewAttached(view: View, tactileUi: Boolean, wallpaperActive: Boolean) {
        if (!styledViews.add(view)) return
        val name = idName(view).orEmpty()
        val dark = (view.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val d = view.resources.displayMetrics.density

        if (wallpaperActive && view is TextView && isReadableRowText(name)) {
            enhanceWallpaperText(view, dark)
        }

        if (!tactileUi) return

        when {
            isFabView(view, name) -> {
                val accent = resolveAccent(view.context, dark)
                fun applyFab() {
                    view.backgroundTintList = null
                    view.background = MetallicBevelDrawable(
                        cornerPx = 15f * d,
                        accentColor = accent,
                        dark = dark,
                        density = d,
                    )
                    view.elevation = 7f * d
                    if (view is ImageView) {
                        view.imageTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
                    }
                }
                applyFab()
                view.post { runCatching { applyFab() } }
            }
            isFilterChip(view, name) -> {
                val accent = resolveAccent(view.context, dark)
                view.backgroundTintList = null
                view.background = StateListDrawable().apply {
                    addState(
                        intArrayOf(android.R.attr.state_selected),
                        MetallicBevelDrawable(18f * d, accentColor = 0, dark = dark, density = d, activeLedColor = accent),
                    )
                    addState(
                        intArrayOf(android.R.attr.state_checked),
                        MetallicBevelDrawable(18f * d, accentColor = 0, dark = dark, density = d, activeLedColor = accent),
                    )
                    addState(
                        intArrayOf(),
                        MetallicBevelDrawable(18f * d, accentColor = 0, dark = dark, density = d, activeLedColor = 0),
                    )
                }
                if (view is TextView) {
                    view.setShadowLayer(1.5f, 0f, if (dark) -1f else 1f, if (dark) 0xCC000000.toInt() else 0xAAFFFFFF.toInt())
                }
            }
            name == "input_layout_content" || name == "entry" || name == "my_search_bar" || name == "search_bar" -> {
                view.backgroundTintList = null
                view.background = RecessedWellDrawable(20f * d, dark, d)
            }
        }
    }

    private fun isFabView(view: View, name: String): Boolean {
        val cls = view.javaClass.name
        if ("FloatingActionButton" in cls) return true
        return name == "fab" || name == "fab_aux" || name == "new_chat_fab" || name.endsWith("_fab")
    }

    private fun isFilterChip(view: View, name: String): Boolean {
        val cls = view.javaClass.simpleName
        if ("Chip" in cls) return true
        return (view is TextView || view is LinearLayout) &&
            ("filter_chip" in name || "inbox_filter" in name || "chip_button" in name)
    }

    private fun isReadableRowText(name: String): Boolean {
        if (name.isEmpty()) return false
        return name.contains("conversations_row") ||
            name.contains("single_msg") ||
            name.contains("msg_from") ||
            name.contains("contact_name") ||
            name.contains("status") ||
            name.contains("subtitle") ||
            name.contains("date")
    }

    private fun enhanceWallpaperText(tv: TextView, dark: Boolean) {
        if (dark) {
            tv.setShadowLayer(4f, 0f, 1.5f, 0xF0000000.toInt())
            val c = tv.currentTextColor
            val alpha = Color.alpha(c)
            if (alpha > 80) {
                val lum = ColorUtils.calculateLuminance(c)
                val hsv = FloatArray(3)
                Color.colorToHSV(c, hsv)
                // Lift overly-dim neutral gray subtitles/timestamps over busy wallpapers
                if (hsv[1] < 0.18f && lum < 0.55) {
                    tv.setTextColor(0xE8E2E8F0.toInt())
                }
            }
        } else {
            tv.setShadowLayer(3f, 0f, 1f, 0xCCFFFFFF.toInt())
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

    private fun isHomeActivity(activity: Activity): Boolean {
        val n = activity.javaClass.simpleName
        return n.contains("Home", true) || n.contains("Main", true)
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
        private val translucent: Boolean,
        private val density: Float,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val a = if (translucent) 0xB8000000.toInt() else 0xFF000000.toInt()
            val colors = if (dark) {
                intArrayOf(
                    a or 0x4D5562,
                    a or 0x313842,
                    a or 0x1B2028,
                    a or 0x252B34,
                )
            } else {
                intArrayOf(
                    a or 0x9CB0C9,
                    a or 0x768DA9,
                    a or 0x5B7495,
                    a or 0x6A84A6,
                )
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
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class MetallicBevelDrawable(
        private val cornerPx: Float,
        private val accentColor: Int,
        private val dark: Boolean,
        private val density: Float,
        private val activeLedColor: Int = 0,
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

            val grad = if (accentColor != 0) {
                val hi = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.32f)
                val mid = accentColor
                val lo = ColorUtils.blendARGB(accentColor, Color.BLACK, 0.30f)
                if (pressed) intArrayOf(lo, mid) else intArrayOf(hi, mid, lo)
            } else if (dark) {
                if (pressed) intArrayOf(0xDD1E2228.toInt(), 0xDD30363F.toInt())
                else intArrayOf(0xD84B525E.toInt(), 0xD8313741.toInt(), 0xE222272F.toInt())
            } else {
                if (pressed) intArrayOf(0xE0B4BCC6.toInt(), 0xE0D6DCE4.toInt())
                else intArrayOf(0xEEF3F6FA.toInt(), 0xE6D2D8E0.toInt(), 0xE6B8C0CA.toInt())
            }

            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, grad, null, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)

            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.15f * density
            paint.color = if (pressed) 0x88000000.toInt() else if (dark || accentColor != 0) 0x66FFFFFF.toInt() else 0xCCFFFFFF.toInt()
            canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)

            if (activeLedColor != 0) {
                val cx = rect.left + 8f * density
                val cy = rect.centerY()
                paint.style = Paint.Style.FILL
                paint.color = ColorUtils.setAlphaComponent(activeLedColor, 110)
                canvas.drawCircle(cx, cy, 4.5f * density, paint)
                paint.color = ColorUtils.blendARGB(activeLedColor, Color.WHITE, 0.25f)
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
                if (dark) intArrayOf(0xCC12151B.toInt(), 0xB81E232B.toInt())
                else intArrayOf(0xD8D5DBE3.toInt(), 0xE6F7F9FC.toInt()),
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)

            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f * density
            paint.color = if (dark) 0x66000000.toInt() else 0x44000000.toInt()
            canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
