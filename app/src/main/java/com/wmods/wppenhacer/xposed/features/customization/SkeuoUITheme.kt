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
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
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
            activity.window?.decorView?.postDelayed({
                runCatching {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        styleActivity(activity, tactileUi, wallpaperActive)
                    }
                }
            }, 220L)
        }

        ViewHookDispatcher.onAttachedToWindow(this) { view ->
            runCatching { onViewAttached(view, tactileUi, wallpaperActive) }
        }
    }

    private fun resolveAccent(ctx: Context, dark: Boolean): Int {
        return when (xprefs.getString("skeuoui_accent_mode", "green") ?: "green") {
            "blue" -> if (dark) 0xFF3E88DC.toInt() else 0xFF2E6DA4.toInt()
            "silver" -> if (dark) 0xFF9EA8B5.toInt() else 0xFF7D8794.toInt()
            "monet" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    ContextCompat.getColor(
                        ctx,
                        if (dark) android.R.color.system_accent1_300 else android.R.color.system_accent1_600
                    )
                }.getOrDefault(0xFF2EC852.toInt())
            } else {
                0xFF2EC852.toInt()
            }
            else -> 0xFF2EC852.toInt()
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

            // Style all FABs directly in the activity tree
            for (fabRes in FAB_RESOURCE_NAMES) {
                val fid = Utils.getID(fabRes, "id")
                if (fid > 0) {
                    activity.findViewById<View>(fid)?.let { applyBrushedMetalFab(it, dark) }
                }
            }
            walkViews(root, 0, 12) { v ->
                val n = idName(v).orEmpty()
                if (isFabView(v, n)) applyBrushedMetalFab(v, dark)
            }
        }

        if (wallpaperActive && isHomeActivity(activity)) {
            walkViews(root, 0, 10) { v ->
                if (v is TextView) enhanceWallpaperText(v, dark)
            }
        }
    }

    private fun onViewAttached(view: View, tactileUi: Boolean, wallpaperActive: Boolean) {
        val name = idName(view).orEmpty()
        val dark = (view.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val d = view.resources.displayMetrics.density

        if (tactileUi && isFabView(view, name)) {
            applyBrushedMetalFab(view, dark)
            view.post { runCatching { applyBrushedMetalFab(view, dark) } }
            return
        }

        if (!styledViews.add(view)) return

        if (wallpaperActive && view is TextView && isReadableRowText(name)) {
            enhanceWallpaperText(view, dark)
        }

        if (!tactileUi) return

        when {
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

    private fun applyBrushedMetalFab(view: View, dark: Boolean) {
        val d = view.resources.displayMetrics.density
        val accent = resolveAccent(view.context, dark)
        val existing = readRealBackground(view) as? BrushedMetalFabDrawable
        val fabDrawable = if (existing != null && existing.accentColor == accent) {
            existing
        } else {
            BrushedMetalFabDrawable(accent, getBrushedShader(), d)
        }

        forceSetBackground(view, fabDrawable)
        view.elevation = 8f * d
        view.outlineProvider = ViewOutlineProvider.BACKGROUND
        view.clipToOutline = false

        if (view is ImageView) {
            val lum = ColorUtils.calculateLuminance(accent)
            val iconTint = if (lum > 0.24) 0xFF151916.toInt() else 0xFFF4F7FB.toInt()
            view.imageTintList = ColorStateList.valueOf(iconTint)
        }

        if (view.getTag(TAG_FAB_GUARD) == null) {
            view.setTag(TAG_FAB_GUARD, true)
            view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                val cur = readRealBackground(v)
                if (cur !is BrushedMetalFabDrawable) {
                    v.post { runCatching { applyBrushedMetalFab(v, dark) } }
                }
            }
        }
    }

    private fun readRealBackground(view: View): Drawable? {
        return view.background ?: runCatching {
            val f = View::class.java.getDeclaredField("mBackground").apply { isAccessible = true }
            f.get(view) as? Drawable
        }.getOrNull()
    }

    private fun forceSetBackground(view: View, drawable: Drawable) {
        view.backgroundTintList = null
        view.background = drawable
        if (view.background !== drawable) {
            runCatching {
                val bgField = View::class.java.getDeclaredField("mBackground").apply { isAccessible = true }
                val oldBg = bgField.get(view) as? Drawable
                if (oldBg !== drawable) {
                    oldBg?.callback = null
                    drawable.callback = view
                    bgField.set(view, drawable)
                    runCatching {
                        val szField = View::class.java.getDeclaredField("mBackgroundSizeChanged").apply { isAccessible = true }
                        szField.setBoolean(view, true)
                    }
                    if (view.width > 0 && view.height > 0) {
                        drawable.setBounds(0, 0, view.width, view.height)
                    }
                    view.invalidate()
                }
            }
        }
    }

    private fun isFabView(view: View, name: String): Boolean {
        val cls = view.javaClass.name
        if ("FloatingActionButton" in cls || cls.endsWith("WDSFab")) return true
        return name in FAB_RESOURCE_NAMES || name.endsWith("_fab")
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

    private fun getBrushedShader(): BitmapShader {
        brushedShader?.let { return it }
        val w = 128
        val h = 64
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * h)
        var seed = 0x534B4555
        for (y in 0 until h) {
            seed = seed * 1664525 + 1013904223
            val rowTone = ((seed ushr 24) and 0xFF) - 128
            for (x in 0 until w) {
                seed = seed * 1664525 + 1013904223
                val streak = ((seed ushr 24) and 0x1F) - 16
                val v = (rowTone * 0.55f + streak * 1.4f).toInt()
                pixels[y * w + x] = if (v >= 0) {
                    Color.argb((v * 0.52f).toInt().coerceIn(0, 48), 255, 255, 255)
                } else {
                    Color.argb((-v * 0.58f).toInt().coerceIn(0, 56), 0, 0, 0)
                }
            }
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
            brushedShader = it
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

    private class BrushedMetalFabDrawable(
        val accentColor: Int,
        private val brushedShader: BitmapShader,
        private val density: Float,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val brushPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = brushedShader
            alpha = 185
        }
        private val outerRect = RectF()
        private val innerRect = RectF()
        private val clipPath = Path()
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

        override fun getOutline(outline: Outline) {
            val b = bounds
            if (!b.isEmpty) {
                val r = kotlin.math.min(b.width(), b.height()) * 0.28f
                outline.setRoundRect(b, r)
            }
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val size = kotlin.math.min(b.width(), b.height()).toFloat()
            val outerR = size * 0.28f
            val bezelPx = 2.3f * density
            val innerR = (outerR - bezelPx * 0.85f).coerceAtLeast(4f * density)

            outerRect.set(b.left + 0.8f * density, b.top + 0.8f * density, b.right - 0.8f * density, b.bottom - 0.8f * density)
            innerRect.set(
                outerRect.left + bezelPx,
                outerRect.top + bezelPx,
                outerRect.right - bezelPx,
                outerRect.bottom - bezelPx,
            )

            // 1. Metallic polished chrome outer casing
            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                outerRect.left, outerRect.top, outerRect.right, outerRect.bottom,
                intArrayOf(
                    0xFFFFFFFF.toInt(),
                    0xFFC8D0D8.toInt(),
                    0xFF282F37.toInt(),
                    0xFF9EA8B4.toInt(),
                    0xFFF0F5FA.toInt(),
                ),
                floatArrayOf(0f, 0.22f, 0.50f, 0.78f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(outerRect, outerR, outerR, paint)

            // Outer dark contour hairline
            paint.shader = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1f * density
            paint.color = 0xAA000000.toInt()
            canvas.drawRoundRect(outerRect, outerR, outerR, paint)

            // 2. Brushed colored anodized metal slab clipped inside chrome bezel
            clipPath.reset()
            clipPath.addRoundRect(innerRect, innerR, innerR, Path.Direction.CW)
            val save = canvas.save()
            canvas.clipPath(clipPath)

            val hi = ColorUtils.blendARGB(accentColor, Color.WHITE, if (pressed) 0.16f else 0.40f)
            val mid = if (pressed) ColorUtils.blendARGB(accentColor, Color.BLACK, 0.18f) else accentColor
            val deep = ColorUtils.blendARGB(accentColor, Color.BLACK, if (pressed) 0.52f else 0.42f)

            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                innerRect.left, innerRect.top, innerRect.right, innerRect.bottom,
                intArrayOf(hi, mid, ColorUtils.blendARGB(mid, deep, 0.45f), deep),
                floatArrayOf(0f, 0.36f, 0.74f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(innerRect, paint)

            // Horizontal fine brushed metal streaks
            canvas.drawRect(innerRect, brushPaint)

            // Top-left intense specular bloom (pillow metal sheen)
            paint.shader = RadialGradient(
                innerRect.left + innerRect.width() * 0.18f,
                innerRect.top + innerRect.height() * 0.14f,
                size * 0.62f,
                intArrayOf(
                    if (pressed) 0x55FFFFFF else 0xB8FFFFFF.toInt(),
                    0x44FFFFFF,
                    0x00FFFFFF,
                ),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(innerRect, paint)

            // Bottom-right secondary rim reflection
            paint.shader = RadialGradient(
                innerRect.right - innerRect.width() * 0.12f,
                innerRect.bottom - innerRect.height() * 0.12f,
                size * 0.42f,
                intArrayOf(0x70FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(innerRect, paint)

            // Subtle convex inner edge shading (bottom/right shadow + top/left highlight)
            paint.shader = LinearGradient(
                0f, innerRect.top, 0f, innerRect.bottom,
                intArrayOf(0x48FFFFFF, 0x00000000, 0x00000000, 0x55000000),
                floatArrayOf(0f, 0.18f, 0.78f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(innerRect, paint)

            canvas.restoreToCount(save)

            // 3. Inner beveled rim highlight + recessed groove between chrome & green body
            paint.shader = LinearGradient(
                innerRect.left, innerRect.top, innerRect.right, innerRect.bottom,
                intArrayOf(0xCCFFFFFF.toInt(), 0x33FFFFFF, 0x88000000.toInt()),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP,
            )
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.15f * density
            canvas.drawRoundRect(innerRect, innerR, innerR, paint)

            paint.shader = null
            paint.strokeWidth = 0.85f * density
            paint.color = 0xCC061008.toInt()
            canvas.drawRoundRect(
                RectF(
                    innerRect.left - 0.5f * density,
                    innerRect.top - 0.5f * density,
                    innerRect.right + 0.5f * density,
                    innerRect.bottom + 0.5f * density,
                ),
                innerR + 0.5f * density,
                innerR + 0.5f * density,
                paint,
            )
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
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
            paint.color = 0x66FFFFFF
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
            paint.color = if (pressed) 0x88000000.toInt() else if (dark || accentColor != 0) 0x66FFFFFF else 0xCCFFFFFF.toInt()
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
            paint.color = if (dark) 0x66000000 else 0x44000000
            canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    companion object {
        private const val TAG_FAB_GUARD = 0x534B4642
        private val FAB_RESOURCE_NAMES = setOf(
            "fab", "fab_aux", "fab_second", "new_chat_fab", "floating_action_button",
        )
    }
}
