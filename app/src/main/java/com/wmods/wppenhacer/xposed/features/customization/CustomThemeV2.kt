package com.wmods.wppenhacer.xposed.features.customization

import android.Manifest
import android.R as AndroidR
import android.annotation.SuppressLint
import android.app.Activity
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.BitmapShader
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import com.wmods.wppenhacer.xposed.core.FeatureLoader
import android.widget.ImageView
import android.widget.FrameLayout
import android.graphics.drawable.GradientDrawable
import android.graphics.BitmapFactory
import android.view.Window
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toDrawable
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.highcapable.yukihookapi.extension.kavaref.hookAll
import com.wmods.wppenhacer.utils.ColorReplacement.replaceColors
import com.wmods.wppenhacer.utils.DrawableColors.replaceColor
import com.wmods.wppenhacer.utils.IColors
import com.wmods.wppenhacer.views.WallpaperView
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.ViewHookDispatcher
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import com.wmods.wppenhacer.xposed.utils.DesignUtils
import com.wmods.wppenhacer.xposed.utils.ReflectionUtils
import com.wmods.wppenhacer.xposed.utils.Utils
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.Properties
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

class CustomThemeV2(loader: ClassLoader, preferences: SharedPreferences) :
    Feature(loader, preferences) {

    companion object {
        private val SYSTEM_BAR_BACKGROUNDS =
            intArrayOf(AndroidR.id.statusBarBackground, AndroidR.id.navigationBarBackground)
        private const val FIELD_WALLPAPER_TOOLBAR = "wae_wallpaper_toolbar"
        private const val CONVERSATION_ALLOWED_COLOR = 0xff12181c.toInt()
        private const val ACCENT_MIN_LIGHTNESS = 0.30f
        private const val ACCENT_MAX_LIGHTNESS = 0.52f

        @JvmStatic
        private fun processPrimaryColors(color: String, mapColors: HashMap<String, String>) {
            val primary = runCatching { IColors.parseColor(color) }.getOrNull() ?: return
            val primaryHsl = FloatArray(3).also { ColorUtils.colorToHSL(primary, it) }

            for (key in mapColors.keys.toList()) {
                val normalizedKey = when {
                    key.length == 9 && key.startsWith("#") -> key
                    key.length == 7 && key.startsWith("#") -> "#ff" + key.substring(1)
                    key.length == 6 -> "#ff$key"
                    else -> continue
                }
                val original = runCatching { IColors.parseColor(normalizedKey) }.getOrNull() ?: continue
                val originalHsl = FloatArray(3).also { ColorUtils.colorToHSL(original, it) }
                val lightness = originalHsl[2]
                val rgb = if (lightness in ACCENT_MIN_LIGHTNESS..ACCENT_MAX_LIGHTNESS) {
                    primary
                } else {
                    ColorUtils.HSLToColor(floatArrayOf(primaryHsl[0], primaryHsl[1], lightness))
                }
                val value = mapColors[key]
                val alpha = if (value != null && value.length == 9) {
                    value.substring(1, 3).toIntOrNull(16) ?: 0xff
                } else 0xff
                val replaced = ColorUtils.setAlphaComponent(rgb, alpha)
                mapColors[key] = if (key.length == 6) {
                    String.format("%06x", replaced and 0xffffff)
                } else {
                    IColors.toString(replaced)
                }
            }
        }

        private fun processColors(color: String, mapColors: HashMap<String, String>) {
            val inputColorFull: String = when (color.length) {
                7 -> {
                    "#ff" + color.substring(1)
                }

                9 -> {
                    "#ff" + color.substring(3)
                }

                else -> {
                    return
                }
            }

            val inputR: Int
            val inputG: Int
            val inputB: Int
            try {
                inputR = inputColorFull.substring(3, 5).toInt(16)
                inputG = inputColorFull.substring(5, 7).toInt(16)
                inputB = inputColorFull.substring(7, 9).toInt(16)
            } catch (_: NumberFormatException) {
                return
            }

            for (c in mapColors.keys) {
                val value = mapColors[c]

                if (c.length == 9) {
                    var finalColorStr = inputColorFull

                    if (value != null && value.length == 9 && !value.startsWith("#ff")) {
                        try {
                            val existingAlphaInt = value.substring(1, 3).toInt(16)
                            val alphaFactor = existingAlphaInt / 255.0f

                            var newR = (inputR * alphaFactor + 255 * (1 - alphaFactor)).toInt()
                            var newG = (inputG * alphaFactor + 255 * (1 - alphaFactor)).toInt()
                            var newB = (inputB * alphaFactor + 255 * (1 - alphaFactor)).toInt()

                            newR = newR.coerceIn(0, 255)
                            newG = newG.coerceIn(0, 255)
                            newB = newB.coerceIn(0, 255)

                            finalColorStr = "#ff%02x%02x%02x".format(newR, newG, newB)

                        } catch (_: NumberFormatException) {
                            finalColorStr = inputColorFull
                        }
                    }
                    mapColors[c] = finalColorStr

                } else if (c.length == 7) {
                    mapColors[c] = inputColorFull.substring(3)
                }
            }
        }
    }

    private var wallAlpha: HashMap<String, String>? = null
    private var navAlpha: HashMap<String, String>? = null
    private var toolbarAlpha: HashMap<String, String>? = null
    private var properties: Properties? = null
    private val resolvedColors = ConcurrentHashMap<Int, Int>()

    @Volatile
    private var conversationCheck: ConversationCheck? = null
    private val processedResources = Collections.synchronizedMap(WeakHashMap<Any, Boolean>())

    @Volatile
    private var conversationBackgroundColors: Map<Int, Int> = emptyMap()

    @Volatile
    private var colorsReady = false

    @Throws(Throwable::class)
    override fun doHook() {
        properties = Utils.getProperties(xprefs, "custom_css", "custom_filters")
        hookTheme()
        if ((!ThemeCoordinator.isIos27(xprefs) && !ThemeCoordinator.isMiuix(xprefs) && !ThemeCoordinator.isSkeuoUi(xprefs) && DesignUtils.shouldUseMonetColors(xprefs))) {
            hookChatInfoTheme()
            runCatching { hookDefaultChatWallpaper() }.onFailure {
                log("Default Monet wallpaper unavailable: $it")
            }
        }
        hookThemeSchemes()
        hookWallpaper()
        ReflectionUtils.findClass("android.app.ActivityThread", classLoader).resolve().method {
            name = "handleRelaunchActivity"
        }.hookAll {
            before {
                loadAndApplyColors()
                loadAndApplyColorsWallpaper()
            }
        }
    }

    private fun hookThemeSchemes() {
        val selectedScheme = runCatching {
            Unobfuscator.loadSelectedThemeSchemeMethod(classLoader)
        }.onFailure { logDebug("Theme schemes not found", it) }.getOrNull() ?: return
        val defaultScheme = Unobfuscator.loadDefaultThemeSchemeField(classLoader)
            .apply { isAccessible = true }
        val schemeType = selectedScheme.returnType
        val lazyValue = defaultScheme.type.takeUnless { schemeType.isAssignableFrom(it) }
            ?.getMethod("getValue")

        selectedScheme.hook {
            before {
                if (!isCustomColorsEnabled()) return@before
                val holder = defaultScheme.get(args[0]) ?: return@before
                val default = (lazyValue?.invoke(holder) ?: holder)
                    .takeIf { schemeType.isInstance(it) } ?: return@before
                result = default
            }
        }
    }

    private fun isCustomColorsEnabled(): Boolean =
        xprefs.getBoolean("changecolor", false) ||
                properties?.getProperty("change_colors") == "true"

    private fun loadAndApplyColorsWallpaper() {
        val isMiuix = ThemeCoordinator.isMiuix(xprefs) || ThemeCoordinator.isSkeuoUi(xprefs)
        val miuixWallpaper = ThemeCoordinator.isMiuixWallpaperActive(xprefs) || ThemeCoordinator.isSkeuoUiWallpaperActive(xprefs)
        if (miuixWallpaper) {
            wallAlpha = HashMap(IColors.colors).also { replaceTransparency(it, 0.0f) }
            navAlpha = HashMap(IColors.colors).also { replaceTransparency(it, 0.0f) }
            toolbarAlpha = HashMap(IColors.colors).also { replaceTransparency(it, 0.0f) }
            return
        }
        val customWallpaper = !isMiuix && xprefs.getBoolean("wallpaper", false)

        if (customWallpaper || (!isMiuix && properties?.containsKey("wallpaper") == true)) {
            wallAlpha = HashMap(IColors.colors)
            val wallpaperAlpha = if (customWallpaper) xprefs.getInt("wallpaper_alpha", 30)
            else Utils.tryParseInt(properties?.getProperty("wallpaper_alpha"), 30)
            wallAlpha?.let { replaceTransparency(it, (100 - wallpaperAlpha) / 100.0f) }

            navAlpha = HashMap(IColors.colors)
            val wallpaperAlphaNav =
                if (customWallpaper) xprefs.getInt("wallpaper_alpha_navigation", 30)
                else Utils.tryParseInt(properties?.getProperty("wallpaper_alpha_navigation"), 30)
            navAlpha?.let { replaceTransparency(it, (100 - wallpaperAlphaNav) / 100.0f) }

            toolbarAlpha = HashMap(IColors.colors)
            val wallpaperToolbarAlpha =
                if (customWallpaper) xprefs.getInt("wallpaper_alpha_toolbar", 30)
                else Utils.tryParseInt(properties?.getProperty("wallpaper_alpha_toolbar"), 30)
            toolbarAlpha?.let { replaceTransparency(it, (100 - wallpaperToolbarAlpha) / 100.0f) }
        }
    }

    @Throws(Exception::class)
    private fun hookWallpaper() {
        val isMiuix = ThemeCoordinator.isMiuix(xprefs) || ThemeCoordinator.isSkeuoUi(xprefs)
        val miuixWallpaper = ThemeCoordinator.isMiuixWallpaperActive(xprefs) || ThemeCoordinator.isSkeuoUiWallpaperActive(xprefs)
        val legacyWallpaper = !isMiuix && xprefs.getBoolean("wallpaper", false)
        if (!miuixWallpaper && !legacyWallpaper) return

        loadAndApplyColorsWallpaper()
        if (legacyWallpaper) {
            WallpaperView.prefetch(Utils.application, xprefs, properties!!)
        }
        val homeActivityClass = WppCore.homeActivityClass
        val actionModeBarId = Utils.getID("action_mode_bar", "id")

        homeActivityClass.resolve().firstMethod {
            name = "onCreate"
            superclass()
            parameters(Bundle::class.java)
        }.hook {
            after {
                val activity = instance as Activity
                val root = activity.findViewById<View>(Utils.getID("root_view", "id"))
                if (miuixWallpaper) {
                    injectMiuixWallpaper(root)
                } else if (ContextCompat.checkSelfPermission(
                        activity,
                        Manifest.permission.READ_MEDIA_IMAGES
                    ) == PackageManager.PERMISSION_GRANTED
                    || ContextCompat.checkSelfPermission(
                        activity,
                        Manifest.permission.READ_EXTERNAL_STORAGE
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    injectWallpaper(root)
                    keepSystemBarsRedrawn(activity.window, root)
                }
            }
        }

        ViewHookDispatcher.onAttachedToWindow(this) { view ->
            if (actionModeBarId > 0 && view.id == actionModeBarId)
                view.background = DesignUtils.getPrimarySurfaceColor().toDrawable()
        }

        val toolbarIds = setOf(
            Utils.getID("toolbar", "id"),
            Utils.getID("toolbar_container", "id")
        ).filter { it > 0 }.toIntArray()
        View::class.java.resolve().firstMethod {
            name = "setBackgroundColor"
            superclass()
            parameters(Int::class)
        }.hook {
            before {
                val colors = toolbarAlpha ?: return@before
                if ((instance as View).id !in toolbarIds) return@before
                if (ReflectionUtils.getAdditionalInstanceField(
                        instance,
                        FIELD_WALLPAPER_TOOLBAR
                    ) != true
                ) return@before

                val color = colors[IColors.toString(args[0] as Int)]
                if (color != null) {
                    args[0] = IColors.parseColor(color)
                }
            }
        }

        val hookFragmentView = Unobfuscator.loadFragmentViewMethod(classLoader)

        hookFragmentView.hook {
            after {
                if (!colorsReady || checkNotHomeActivity()) return@after
                val viewGroup = result as ViewGroup
                val colors = wallAlpha ?: return@after
                replaceColors(viewGroup, colors)
            }
        }

        val loadTabFrameClass = Unobfuscator.loadTabFrameClass(classLoader)
        ViewHookDispatcher.onFrameLayoutMeasured(this) { viewGroup ->
            if (!loadTabFrameClass.isInstance(viewGroup)) return@onFrameLayoutMeasured
            if (!colorsReady || checkNotHomeActivity()) return@onFrameLayoutMeasured
            val background = viewGroup.background
            val colors = navAlpha ?: return@onFrameLayoutMeasured
            replaceColor(background, colors, true)
        }
    }

    @Throws(Throwable::class)
    fun hookTheme() {
        loadAndApplyColors()

        AssetManager::class.java.resolve().method {
            name = "getResourceValue"
        }.hookAll {
            after {
                if (!colorsReady) return@after
                val typedValue = args[2] as TypedValue
                if (typedValue.type >= TypedValue.TYPE_FIRST_INT
                    && typedValue.type <= TypedValue.TYPE_LAST_INT
                ) {
                    if (typedValue.data == 0) return@after
                    val originalColor = typedValue.data
                    val mappedColor = mapColor(originalColor)
                    if (mappedColor == originalColor || checkNotApplyColor(originalColor)) return@after
                    typedValue.data = mappedColor
                }
            }
        }

        val resourceImpl =
            ReflectionUtils.findClass("android.content.res.ResourcesImpl", classLoader)

        resourceImpl.resolve().optional().method {
            name = "loadDrawable"
            superclass()
        }.hookAll {
            after {
                if (!colorsReady) return@after
                val drawable = result as? Drawable ?: return@after
                if (processedResources.put(drawable, true) != null) return@after
                replaceColor(drawable, IColors.colors)
            }
        }

        resourceImpl.resolve().method {
            name = "loadColorStateList"
        }.hookAll {
            after {
                if (!colorsReady) return@after
                val colorStateList = result as? ColorStateList ?: return@after
                if (processedResources.put(colorStateList, true) != null) return@after
                val mColors =
                    ReflectionUtils.getObjectField(colorStateList, "mColors") as IntArray
                for (i in mColors.indices) {
                    mColors[i] = mapColor(mColors[i])
                }
            }
        }
        Paint::class.java.resolve().firstMethod {
            name = "setColor"
            superclass()
            parameters(Int::class)
        }.hook {
            before {
                if (!colorsReady) return@before
                val currentActivity = WppCore.getCurrentActivity()
                if (currentActivity == null) return@before

                // Chat bubbles have their own hooks. Only replace stock backdrop
                // colors here, keeping message text and bubble colors untouched.
                if (isConversation(currentActivity)) {
                    val color = args[0] as Int
                    conversationBackgroundColors[color]?.let { args[0] = it }
                    return@before
                }

                val mappedColor = mapColor(args[0] as Int)
                // Collapsing info headers update their scrim after resume.
                // Apply the screen's surface role after the global replacement,
                // without caching that activity-specific result for other screens.
                args[0] = if ((!ThemeCoordinator.isIos27(xprefs) && !ThemeCoordinator.isMiuix(xprefs) && !ThemeCoordinator.isSkeuoUi(xprefs) && DesignUtils.shouldUseMonetColors(xprefs))
                    && ChatInfoTheme.isChatInfo(currentActivity)
                ) ChatInfoTheme.replaceSurfaceColor(mappedColor) else mappedColor
            }
        }

    }

    private fun hookDefaultChatWallpaper() {
        // This factory is used for DEFAULT wallpapers. Custom images and
        // COLOR_WITH_WA_OVERLAY palettes create their drawables separately.
        val factory = Unobfuscator.loadDefaultDoodleWallpaperMethod(classLoader)
        require(Drawable::class.java.isAssignableFrom(factory.returnType))
        val backdropFields = WallpaperDrawableFields.ofType(factory.returnType, Int::class.javaPrimitiveType!!)
        val paintFields = WallpaperDrawableFields.ofType(factory.returnType, Paint::class.java)
        var reportedFailure = false

        factory.hook {
            after {
                val drawable = result as? Drawable ?: return@after
                runCatching {
                    val nightMode = DesignUtils.isNightMode()
                    val surface = resolveMonetColor(
                        if (nightMode) "system_neutral1_900" else "system_neutral1_10"
                    )
                    val accent = resolveMonetColor(
                        if (nightMode) "system_accent1_300" else "system_accent1_600"
                    )
                    if (surface == 0 || accent == 0) return@after
                    // Tint the alpha texture itself. A matrix over the composed
                    // wallpaper can turn the doodles gray when resource hooks
                    // have already replaced the drawable's backdrop with Monet.
                    val patternPaint = paintFields.mapNotNull { it.get(drawable) as? Paint }
                        .single { it.shader is BitmapShader }
                    // Ignore non-color integers (counters, dimensions, etc.). If
                    // several opaque colors exist, leave the backdrop untouched
                    // rather than changing an unrelated field or losing the tint.
                    WallpaperDrawableFields.backdrop(drawable, backdropFields)?.setInt(drawable, surface)
                    patternPaint.colorFilter = PorterDuffColorFilter(
                        MonetWallpaperColors.doodleColor(surface, accent), PorterDuff.Mode.SRC_IN
                    )
                    drawable.invalidateSelf()
                }.onFailure {
                    if (!reportedFailure) {
                        reportedFailure = true
                        log("Default Monet wallpaper tint failed: $it")
                    }
                }
            }
        }
    }

    private fun hookChatInfoTheme() {
        // InfoCard draws its own content rectangle over View.background. Its
        // XML color bypasses drawable/resource tinting and setContentColor.
        // Set that semantic surface immediately before drawing, including after
        // WhatsApp rebinds a card. Subclasses inherit this drawing method.
        val infoCard = ReflectionUtils.findClass("com.whatsapp.ui.coreui.InfoCard", classLoader)
        val setContentColor = infoCard.getMethod("setContentColor", Int::class.javaPrimitiveType)
        infoCard.resolve().firstMethod {
            name = "onDraw"
            parameters(Canvas::class)
        }.hook {
            before {
                val view = instance as View
                ChatInfoTheme.safelyApply {
                    ChatInfoTheme.cardContentColor(view)?.let { setContentColor.invoke(view, it) }
                }
            }
        }
        WppCore.addListenerActivity { activity, type ->
            if (type != WppCore.ActivityChangeState.ChangeType.RESUMED
                || !ChatInfoTheme.isChatInfo(activity)
            ) return@addListenerActivity
            val root = activity.window.decorView
            root.post {
                ChatInfoTheme.safelyApply { ChatInfoTheme.applyTree(root) }
            }
        }
        ViewHookDispatcher.onAttachedToWindow(this) { view ->
            val activity = WppCore.getCurrentActivity() ?: return@onAttachedToWindow
            if (!ChatInfoTheme.isChatInfo(activity)) return@onAttachedToWindow
            view.post { ChatInfoTheme.safelyApply { ChatInfoTheme.apply(view) } }
        }
    }

    fun loadAndApplyColors() {
        colorsReady = false
        resolvedColors.clear()
        processedResources.clear()
        conversationBackgroundColors = emptyMap()
        IColors.initColors()

        var primaryColorInt = xprefs.getInt("primary_color", 0)
        var textColorInt = xprefs.getInt("text_color", 0)
        var backgroundColorInt = xprefs.getInt("background_color", 0)
        val isIos27Theme = ThemeCoordinator.isIos27(xprefs)
        val isMiuixTheme = ThemeCoordinator.isMiuix(xprefs)
        val isSkeuoTheme = ThemeCoordinator.isSkeuoUi(xprefs)
        val changeColorEnabled = isIos27Theme || isMiuixTheme || isSkeuoTheme || xprefs.getBoolean("changecolor", false)
        val changeColorMode = xprefs.getString("changecolor_mode", "manual")
        val useMonetColors = !isIos27Theme && !isMiuixTheme && !isSkeuoTheme && changeColorEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            && changeColorMode == "monet"

        if (isIos27Theme) {
            val dark = DesignUtils.isNightMode()
            val oled = xprefs.getBoolean("ios27_oled_canvas", true)
            primaryColorInt = if (dark) 0xFF30D158.toInt() else 0xFF25D366.toInt()
            textColorInt = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
            backgroundColorInt = if (dark) {
                if (oled) 0xFF000000.toInt() else 0xFF0B0D10.toInt()
            } else {
                0xFFFFFFFF.toInt()
            }
        } else if (isSkeuoTheme) {
            val dark = DesignUtils.isNightMode()
            val accentMode = xprefs.getString("skeuoui_accent_mode", "green") ?: "green"
            primaryColorInt = when (accentMode) {
                "blue" -> if (dark) 0xFF4A90E2.toInt() else 0xFF2E6DA4.toInt()
                "silver" -> if (dark) 0xFF9AA5B4.toInt() else 0xFF5A6676.toInt()
                "monet" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        ContextCompat.getColor(
                            FeatureLoader.moduleContext,
                            if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600
                        )
                    }.getOrDefault(if (dark) 0xFF2EC85A.toInt() else 0xFF24A848.toInt())
                } else {
                    if (dark) 0xFF2EC85A.toInt() else 0xFF24A848.toInt()
                }
                else -> if (dark) 0xFF2EC85A.toInt() else 0xFF24A848.toInt()
            }
            textColorInt = if (dark) 0xFFF5F7FA.toInt() else 0xFF161A20.toInt()
            backgroundColorInt = if (dark) 0xFF1A1D22.toInt() else 0xFFD6DBE2.toInt()
        } else if (isMiuixTheme) {
            val dark = DesignUtils.isNightMode()
            val greenAccent = xprefs.getString("miuix_accent_mode", "blue") == "green"
            primaryColorInt = if (greenAccent) {
                if (dark) 0xFF2CE072.toInt() else 0xFF25D366.toInt()
            } else {
                if (dark) 0xFF2196FF.toInt() else 0xFF0D84FF.toInt()
            }
            textColorInt = if (dark) 0xFFFFFFFF.toInt() else 0xFF111317.toInt()
            backgroundColorInt = if (dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }

        if (useMonetColors) {
            val primaryMonetColor = resolveMonetColor(
                if (DesignUtils.isNightMode()) "system_accent1_300" else "system_accent1_600"
            )
            val textMonetColor = resolveMonetColor(
                if (DesignUtils.isNightMode()) "system_neutral1_100" else "system_neutral1_900"
            )
            val backgroundMonetColor = resolveMonetColor(
                if (DesignUtils.isNightMode()) "system_neutral1_900" else "system_neutral1_10"
            )

            if (primaryMonetColor != 0) primaryColorInt = primaryMonetColor
            if (textMonetColor != 0) textColorInt = textMonetColor
            if (backgroundMonetColor != 0) backgroundColorInt = backgroundMonetColor
        }

        var primaryColor =
            DesignUtils.checkSystemColor(properties?.getProperty("primary_color", "0"))
        var textColor =
            DesignUtils.checkSystemColor(properties?.getProperty("text_color", "0"))
        var backgroundColor =
            DesignUtils.checkSystemColor(properties?.getProperty("background_color", "0"))

        if (changeColorEnabled) {
            primaryColor = if (primaryColorInt == 0) "0" else IColors.toString(primaryColorInt)
            textColor = if (textColorInt == 0) "0" else IColors.toString(textColorInt)
            backgroundColor =
                if (backgroundColorInt == 0) "0" else IColors.toString(backgroundColorInt)
        }

        if (!DesignUtils.isNightMode()) {
            IColors.textColors.clear()
            IColors.textColors.putAll(IColors.backgroundColors)
            IColors.backgroundColors.clear()
        }

        if (changeColorEnabled || properties?.getProperty("change_colors") == "true") {
            if (primaryColor != "0" && DesignUtils.isValidColor(primaryColor)) {
                processPrimaryColors(primaryColor, IColors.primaryColors)
                processColors(primaryColor, IColors.alphacolors)
            }

            if (textColor != "0" && DesignUtils.isValidColor(textColor)) {
                processColors(textColor, IColors.textColors)
            }

            if (backgroundColor != "0" && DesignUtils.isValidColor(backgroundColor)) {
                processColors(backgroundColor, IColors.backgroundColors)
            }

            val entries = IColors.alphacolors.entries
            val newAlphaColors = HashMap<String, String>()
            for (entry in entries) {
                val color = IColors.primaryColors[entry.key]
                if (color == null) {
                    newAlphaColors[entry.key] = entry.value
                    continue
                }
                val realColor = entry.value
                newAlphaColors[color] = realColor
            }
            IColors.alphacolors = newAlphaColors
        }

        IColors.colors.putAll(IColors.primaryColors)
        IColors.colors.putAll(IColors.textColors)
        IColors.colors.putAll(IColors.backgroundColors)
        if (useMonetColors) {
            conversationBackgroundColors = ConversationBackgroundColors.palette(
                DesignUtils.isNightMode(), backgroundColorInt
            )
            for ((original, replacement) in conversationBackgroundColors) {
                IColors.colors[IColors.toString(original)] = IColors.toString(replacement)
            }
        }
        IColors.primaryColors.clear()
        IColors.textColors.clear()

        if (!DesignUtils.isNightMode()) {
            IColors.backgroundColors.clear()
            IColors.backgroundColors["#ff1b8755"] = "#ffffffff"
            IColors.backgroundColors["#ffffffff"] = "#ffffffff"
            IColors.backgroundColors["ffffff"] = "ffffff"
        }
        colorsReady = true
    }

    @SuppressLint("DiscouragedApi")
    private fun resolveMonetColor(resourceName: String): Int {
        var colorRes = Resources.getSystem().getIdentifier(resourceName, "color", "android")
        if (colorRes == 0) {
            try {
                colorRes = android.R.color::class.java.getField(resourceName).getInt(null)
            } catch (_: Throwable) {
                return 0
            }
        }
        if (colorRes == 0) return 0
        return try {
            ContextCompat.getColor(Utils.application, colorRes)
        } catch (_: Throwable) {
            0
        }
    }

    private fun replaceTransparency(wallpaperColors: HashMap<String, String>?, mAlpha: Float) {
        if (wallpaperColors == null) return
        val clampedAlpha = mAlpha.coerceIn(0f, 1f)
        val alphaInt = (clampedAlpha * 255).roundToInt()
        var hexAlpha = Integer.toHexString(alphaInt)
        if (hexAlpha.length == 1) hexAlpha = "0$hexAlpha"
        val keysToIterate = HashSet(IColors.backgroundColors.keys)

        for (c in keysToIterate) {
            val oldColor = wallpaperColors.getOrDefault(c, IColors.backgroundColors[c])
            if (oldColor == null || oldColor.length < 9 || !oldColor.startsWith("#")) continue
            val newColor = "#$hexAlpha${oldColor.substring(3)}"
            wallpaperColors[c] = newColor
            wallpaperColors[oldColor] = newColor
        }
    }

    private fun keepSystemBarsRedrawn(window: Window, rootView: View?) {
        val decor = window.decorView as? ViewGroup ?: return
        decor.viewTreeObserver.addOnPreDrawListener {
            if (decor.windowVisibility != View.VISIBLE || !decor.isDirty) return@addOnPreDrawListener true
            var clearBar = false
            for (id in SYSTEM_BAR_BACKGROUNDS) {
                val bar = systemBarBackground(decor, id)
                if (bar != null && bar.isShown) bar.invalidate() else clearBar = true
            }
            if (clearBar && rootView?.isAttachedToWindow == true) rootView.invalidate()
            true
        }
    }

    private fun systemBarBackground(decor: ViewGroup, id: Int): View? {
        for (i in 0 until decor.childCount) {
            val child = decor.getChildAt(i)
            if (child.id == id) return child
        }
        return null
    }

    private fun injectWallpaper(view: View?) {
        val content = view as ViewGroup
        val rootView = content.getChildAt(0) as ViewGroup

        val header = content.findViewById<ViewGroup>(Utils.getID("header", "id"))
        header.background = null
        header.backgroundTintList = null
        val toolbarContainer =
            content.findViewById<ViewGroup>(Utils.getID("toolbar_container", "id"))
        if (toolbarContainer != null) {
            ReflectionUtils.setAdditionalInstanceField(
                toolbarContainer,
                FIELD_WALLPAPER_TOOLBAR,
                true
            )
            toolbarContainer.background = null
            toolbarContainer.backgroundTintList = null
        }
        val toolbar = content.findViewById<View>(Utils.getID("toolbar", "id"))
        val firstChild = header.getChildAt(0)
        if (firstChild != null && toolbar != firstChild) {
            firstChild.background = null
            firstChild.backgroundTintList = null
        }
        ReflectionUtils.setAdditionalInstanceField(toolbar, FIELD_WALLPAPER_TOOLBAR, true)
        toolbar.background = null
        toolbar.backgroundTintList = null
        replaceColors(toolbar, toolbarAlpha)
        val frameLayout = WallpaperView(rootView.context, xprefs, properties!!)
        rootView.addView(frameLayout, 0)
    }

    private fun injectMiuixWallpaper(view: View?) {
        val content = view as? ViewGroup ?: return
        val rootView = content.getChildAt(0) as? ViewGroup ?: return

        val header = content.findViewById<ViewGroup>(Utils.getID("header", "id"))
        header?.background = null
        header?.backgroundTintList = null
        val toolbarContainer = content.findViewById<ViewGroup>(Utils.getID("toolbar_container", "id"))
        if (toolbarContainer != null) {
            ReflectionUtils.setAdditionalInstanceField(toolbarContainer, FIELD_WALLPAPER_TOOLBAR, true)
            toolbarContainer.background = null
            toolbarContainer.backgroundTintList = null
        }
        val toolbar = content.findViewById<View>(Utils.getID("toolbar", "id"))
        val firstChild = header?.getChildAt(0)
        if (firstChild != null && toolbar != firstChild) {
            firstChild.background = null
            firstChild.backgroundTintList = null
        }
        val keepSkeuoNav = ThemeCoordinator.isSkeuoUi(xprefs) && xprefs.getBoolean("skeuoui_tactile_ui", true)
        if (toolbar != null && !keepSkeuoNav) {
            ReflectionUtils.setAdditionalInstanceField(toolbar, FIELD_WALLPAPER_TOOLBAR, true)
            toolbar.background = null
            toolbar.backgroundTintList = null
            replaceColors(toolbar, toolbarAlpha)
        }

        val isSkeuo = ThemeCoordinator.isSkeuoUi(xprefs)
        val wpId = if (isSkeuo) (xprefs.getString("skeuoui_wallpaper_id", "wp1") ?: "wp1") else (xprefs.getString("miuix_wallpaper_id", "wp1") ?: "wp1")
        val dimPct = (if (isSkeuo) xprefs.getInt("skeuoui_wallpaper_dim", 42) else xprefs.getInt("miuix_wallpaper_dim", 38)).coerceIn(8, 82)
        val dark = DesignUtils.isNightMode()

        val container = FrameLayout(rootView.context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isClickable = false
            isFocusable = false
        }

        val bitmap = runCatching {
            val folder = if (isSkeuo) "skeuoui_wallpapers" else "miuix_wallpapers"
            FeatureLoader.moduleContext.assets.open("$folder/$wpId.jpg").use { stream ->
                BitmapFactory.decodeStream(stream)
            }
        }.getOrNull()

        val img = ImageView(rootView.context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            if (bitmap != null) {
                setImageBitmap(bitmap)
            } else {
                setBackgroundColor(if (dark) 0xFF0A0F1A.toInt() else 0xFFEAF2FF.toInt())
            }
        }
        container.addView(img)

        // Adaptive readability scrim (stronger at top & bottom for crisp contrast)
        val midAlpha = ((dimPct / 100f) * 255f).toInt().coerceIn(24, 215)
        val edgeAlpha = (midAlpha + 36).coerceIn(40, 235)
        val baseRgb = if (dark) 0x090C12 else 0xF7F9FC
        val scrim = View(rootView.context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    (edgeAlpha shl 24) or baseRgb,
                    (midAlpha shl 24) or baseRgb,
                    (edgeAlpha shl 24) or baseRgb
                )
            )
        }
        container.addView(scrim)
        rootView.addView(container, 0)
    }

    private fun mapColor(color: Int): Int =
        resolvedColors[color] ?: IColors.getFromIntColor(color, IColors.colors).also {
            resolvedColors[color] = it
        }

    private class ConversationCheck(activity: Activity, val isConversation: Boolean) {
        val activity = WeakReference(activity)
    }

    private fun isConversation(activity: Activity): Boolean {
        val cached = conversationCheck
        if (cached != null && cached.activity.get() === activity) return cached.isConversation
        val result = activity.javaClass.simpleName == "Conversation"
        conversationCheck = ConversationCheck(activity, result)
        return result
    }

    private fun checkNotHomeActivity(): Boolean {
        val homeClass = WppCore.homeActivityClass
        val currentActivity = WppCore.getCurrentActivity()
        return (currentActivity == null || !homeClass.isInstance(currentActivity))
    }

    private fun checkNotApplyColor(color: Int): Boolean {
        if (color == CONVERSATION_ALLOWED_COLOR || conversationBackgroundColors.containsKey(color)) return false
        val activity = WppCore.getCurrentActivity() ?: return false
        if (!isConversation(activity)) return false
        return isGetValueOutsideViews()
    }

    private fun isGetValueOutsideViews(): Boolean {
        val trace = Throwable().stackTrace
        var fromGetValue = false
        for (i in 2 until minOf(trace.size, 20)) {
            val className = trace[i].className
            val methodName = trace[i].methodName
            if (className.contains("android.view") || methodName.contains("android.view")) {
                return false
            }
            if (!fromGetValue && (className.contains("getValue") || methodName.contains("getValue"))) {
                fromGetValue = true
            }
        }
        return fromGetValue
    }

    override fun getPluginName(): String {
        return "Custom Theme V2"
    }
}
