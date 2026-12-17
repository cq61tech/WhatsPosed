package com.wmods.wppenhacer.xposed.features.customization

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.highcapable.yukihookapi.extension.kavaref.hookAll
import com.wmods.wppenhacer.listeners.OnMultiClickListener
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.FeatureLoader
import com.wmods.wppenhacer.xposed.core.ViewHookDispatcher
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import com.wmods.wppenhacer.xposed.features.providers.ContextMenuActionProvider
import com.wmods.wppenhacer.xposed.utils.Utils
import org.luckypray.dexkit.query.enums.StringMatchType
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

class IOS27Theme(loader: ClassLoader, preferences: SharedPreferences) :
    Feature(loader, preferences) {

    private data class IosPalette(
        val dark: Boolean,
        val canvas: Int,
        val surface: Int,
        val surfaceElevated: Int,
        val glassTop: Int,
        val glassBottom: Int,
        val glassBorder: Int,
        val glassSpecular: Int,
        val accentGreen: Int,
        val accentBlue: Int,
        val divider: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val chipBg: Int,
        val chipSelectedBg: Int,
        val ripple: Int,
    )

    private data class Config(
        val oledCanvas: Boolean,
        val largeHeaderAndSearch: Boolean,
        val translucentHomeHeader: Boolean,
        val dockSearchBar: Boolean,
        val hideExtraHeaderIcons: Boolean,
        val glassOverlays: Boolean,
        val glassFabs: Boolean,
        val iosTypography: Boolean,
        val contactGlassCards: Boolean,
    )

    private data class MessageSnapshot(
        val bitmap: Bitmap,
        val origTop: Int,
        val alignRight: Boolean,
    )

    private val idNameCache = ConcurrentHashMap<Int, String>()
    private val styledViews = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val installedHeaders = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())
    private val toolbarBasePadRight = WeakHashMap<ViewGroup, Int>()
    private data class ActiveSpotlight(
        val popup: PopupWindow,
        val activity: WeakReference<Activity>,
        val column: WeakReference<LinearLayout>,
        val palette: IosPalette,
        val dangerColor: Int,
        val alignRight: Boolean,
        val screenW: Int,
        val screenH: Int,
        val createdAtMs: Long,
        var menuPopup: WeakReference<PopupWindow>? = null,
        var companionBound: Boolean = false,
        var targetMenuX: Int = 0,
        var targetMenuY: Int = 0,
    )

    private val siblingBaseTopMargin = WeakHashMap<View, Int>()
    private val igStatusBaseTopMargin = WeakHashMap<View, Int>()
    private val listBasePadTop = WeakHashMap<View, Int>()
    private val listBasePadBottom = WeakHashMap<View, Int>()

    private val popupAnchorViews = WeakHashMap<PopupWindow, WeakReference<View>>()
    private val popupBlurTargets = WeakHashMap<PopupWindow, WeakReference<View>>()
    private val popupActionModeBars = WeakHashMap<PopupWindow, WeakReference<View>>()
    private val popupTransformed = Collections.newSetFromMap(WeakHashMap<PopupWindow, Boolean>())
    private val reenteringPopupShow = Collections.newSetFromMap(WeakHashMap<PopupWindow, Boolean>())
    private val reenteringPopupUpdate = Collections.newSetFromMap(WeakHashMap<PopupWindow, Boolean>())
    private val dismissingPopups = Collections.newSetFromMap(WeakHashMap<PopupWindow, Boolean>())
    @Volatile private var activeSpotlight: ActiveSpotlight? = null

    @Volatile private var fontsLoaded = false
    @Volatile private var sfRegular: Typeface? = null
    @Volatile private var sfMedium: Typeface? = null
    @Volatile private var sfSemibold: Typeface? = null
    @Volatile private var sfBold: Typeface? = null

    override fun getPluginName(): String = "IOS27Theme"

    override fun doHook() {
        if (!ThemeCoordinator.isIos27(xprefs)) return

        val config = loadConfig()
        if (config.iosTypography) {
            ensureSfProFonts()
            hookGlobalSfProTypeface()
        }

        WppCore.addListenerActivity { activity, state ->
            if (state != WppCore.ActivityChangeState.ChangeType.RESUMED &&
                state != WppCore.ActivityChangeState.ChangeType.STARTED
            ) return@addListenerActivity
            if (isExcludedActivity(activity)) return@addListenerActivity
            activity.runOnUiThread {
                runCatching { styleActivityWindow(activity, config) }
            }
        }

        ViewHookDispatcher.onAttachedToWindow(this) { view ->
            runCatching { onViewAttached(view, config) }
        }

        if (config.glassOverlays) {
            hookIos27ContextMenu(config)
        }
    }

    private fun hookIos27ContextMenu(config: Config) {
        runCatching {
            val popupCls = Unobfuscator.loadPopupWindowMessageClass(classLoader)

            popupCls.resolve().constructor { }.hookAll {
                after {
                    val popup = instance as? PopupWindow ?: return@after
                    val viewArg = args.firstOrNull { it is View } as? View
                    if (viewArg != null) {
                        popupAnchorViews[popup] = WeakReference(viewArg)
                    }
                }
            }

            PopupWindow::class.java.resolve().method {
                name = "setTouchInterceptor"
            }.hookAll {
                before {
                    val popup = instance as? PopupWindow ?: return@before
                    if (popupCls.isInstance(popup) && args.isNotEmpty() && args[0] != null) {
                        args[0] = null
                    }
                }
            }

            PopupWindow::class.java.resolve().method {
                name = "setTouchable"
            }.hookAll {
                before {
                    val popup = instance as? PopupWindow ?: return@before
                    if (popupCls.isInstance(popup) && args.firstOrNull() == false) {
                        args[0] = true
                    }
                }
            }

            PopupWindow::class.java.resolve().method {
                name = "setFocusable"
            }.hookAll {
                before {
                    val popup = instance as? PopupWindow ?: return@before
                    if (popupCls.isInstance(popup) && args.firstOrNull() == false) {
                        args[0] = true
                    }
                }
            }

            PopupWindow::class.java.resolve().method {
                name = "showAtLocation"
            }.hookAll {
                before {
                    val popup = instance as? PopupWindow ?: return@before
                    if (reenteringPopupShow.contains(popup)) return@before
                    if (popupCls.isInstance(popup)) {
                        val firstArg = args.getOrNull(0)
                        if (firstArg is View) {
                            if (prepareIosSpotlightPopup(popup, firstArg, config) && args.size >= 4) {
                                args[1] = Gravity.TOP or Gravity.START
                                args[2] = 0
                                args[3] = 0
                            }
                        } else if (popupTransformed.contains(popup) && args.size >= 4) {
                            args[1] = Gravity.TOP or Gravity.START
                            args[2] = 0
                            args[3] = 0
                        }
                        return@before
                    }

                    val spot = activeSpotlight ?: return@before
                    if (isCompanionMenuPopup(popup, spot)) {
                        val (tx, ty) = bindCompanionMenuPopup(popup, spot)
                        if (args.size >= 4) {
                            args[1] = Gravity.TOP or Gravity.START
                            args[2] = tx
                            args[3] = ty
                        }
                    }
                }
                after {
                    val popup = instance as? PopupWindow ?: return@after
                    val spot = activeSpotlight ?: return@after
                    if (spot.menuPopup?.get() === popup) {
                        scheduleCompanionRebalance(popup, spot)
                    }
                }
            }

            PopupWindow::class.java.resolve().method {
                name = "showAsDropDown"
            }.hookAll {
                before {
                    val popup = instance as? PopupWindow ?: return@before
                    if (reenteringPopupShow.contains(popup)) return@before
                    val anchor = args.getOrNull(0) as? View ?: return@before
                    if (popupCls.isInstance(popup)) {
                        if (prepareIosSpotlightPopup(popup, anchor, config)) {
                            reenteringPopupShow.add(popup)
                            try {
                                popup.showAtLocation(anchor, Gravity.TOP or Gravity.START, 0, 0)
                            } finally {
                                reenteringPopupShow.remove(popup)
                            }
                            result = null
                        }
                        return@before
                    }

                    val spot = activeSpotlight ?: return@before
                    if (isCompanionMenuPopup(popup, spot)) {
                        val (tx, ty) = bindCompanionMenuPopup(popup, spot)
                        reenteringPopupShow.add(popup)
                        try {
                            popup.showAtLocation(anchor, Gravity.TOP or Gravity.START, tx, ty)
                        } finally {
                            reenteringPopupShow.remove(popup)
                        }
                        scheduleCompanionRebalance(popup, spot)
                        result = null
                    }
                }
            }

            PopupWindow::class.java.resolve().method {
                name = "update"
            }.hookAll {
                before {
                    val popup = instance as? PopupWindow ?: return@before
                    if (reenteringPopupUpdate.contains(popup)) return@before
                    if (popupCls.isInstance(popup) && popupTransformed.contains(popup)) {
                        result = null
                        return@before
                    }
                    val spot = activeSpotlight ?: return@before
                    if (spot.menuPopup?.get() !== popup) return@before
                    if (args.size >= 4 && args[0] is Int && args[1] is Int) {
                        args[0] = spot.targetMenuX
                        args[1] = spot.targetMenuY
                    } else if (args.size >= 3 && args[0] is View) {
                        scheduleCompanionRebalance(popup, spot)
                    }
                }
            }

            PopupWindow::class.java.resolve().method {
                name = "dismiss"
            }.hookAll {
                after {
                    val popup = instance as? PopupWindow ?: return@after
                    if (popupCls.isInstance(popup)) {
                        cleanupIosSpotlightPopup(popup)
                        return@after
                    }
                    val spot = activeSpotlight
                    if (spot != null && spot.menuPopup?.get() === popup) {
                        spot.menuPopup = null
                        val main = spot.popup
                        if (dismissingPopups.add(main)) {
                            try {
                                runCatching { main.dismiss() }
                            } finally {
                                dismissingPopups.remove(main)
                            }
                        }
                    }
                }
            }
        }.onFailure { logDebug(it) }
    }

    // reactions_tray_layout, aksiyon menusunu kendi child'i olarak tutuyor:
    // menuyu oradan alip mesajin altina tasiyoruz.
    private fun installSpotlightLayout(
        activity: Activity,
        root: FrameLayout,
        column: LinearLayout,
        tray: View?,
        msg: View?,
        palette: IosPalette,
        dangerColor: Int
    ) {
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val gap = dp(activity, 10f)
        val trayHost = tray?.parent as? FrameLayout
        trayHost?.layoutParams?.width = ViewGroup.LayoutParams.MATCH_PARENT
        val pillId = Utils.getID("reactions_tray_container", "id")

        val msgScroll = object : ScrollView(activity) {
            var maxH = 100000
            override fun onMeasure(w: Int, h: Int) {
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST))
            }
        }
        msgScroll.isVerticalScrollBarEnabled = false
        msgScroll.overScrollMode = View.OVER_SCROLL_NEVER

        val menuSlot = object : FrameLayout(activity) {
            var maxH = 100000
            override fun onMeasure(w: Int, h: Int) {
                super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST))
            }
        }
        menuSlot.clipChildren = false
        menuSlot.clipToPadding = false

        var insertAt = if (trayHost != null) 1 else 0
        if (msg != null) {
            insertAt = column.indexOfChild(msg)
            column.removeView(msg)
            msgScroll.addView(msg, FrameLayout.LayoutParams(wrap, wrap, Gravity.CENTER_HORIZONTAL))
            column.addView(msgScroll, insertAt, LinearLayout.LayoutParams(wrap, wrap).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            })
            insertAt++
        }
        column.addView(menuSlot, insertAt, LinearLayout.LayoutParams(wrap, wrap).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = gap
        })

        fun findMenu(view: View): ViewGroup? {
            if (view.javaClass.name.endsWith("MessageSelectionDropDownRecyclerView")) {
                return view as? ViewGroup
            }
            val group = view as? ViewGroup ?: return null
            for (i in 0 until group.childCount) {
                findMenu(group.getChildAt(i))?.let { return it }
            }
            return null
        }

        fun findMenuByIdFallback(view: View): ViewGroup? {
            val tag = view.tag?.toString().orEmpty()
            if (tag.startsWith("wp_ios27_")) return null
            if (isRecyclerView(view) || view is ListView) {
                val entry = getEntryName(view).lowercase(Locale.ROOT)
                if (entry.contains("dropdown") || entry.contains("selection") || entry.contains("menu")) {
                    return view as? ViewGroup
                }
            }
            val group = view as? ViewGroup ?: return null
            for (i in 0 until group.childCount) {
                findMenuByIdFallback(group.getChildAt(i))?.let { return it }
            }
            return null
        }

        fun locateMenu(): ViewGroup? = findMenu(root) ?: findMenuByIdFallback(root)

        fun paint(view: View, color: Int) {
            if (view is TextView) {
                view.setTextColor(color)
                view.compoundDrawableTintList = ColorStateList.valueOf(color)
                resolveSfForTypeface(view.typeface)?.let { view.typeface = it }
            } else if (view is ImageView) {
                view.imageTintList = ColorStateList.valueOf(color)
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) paint(view.getChildAt(i), color)
            }
        }

        fun styleMenu(m: ViewGroup) {
            for (i in 0 until m.childCount) {
                val item = m.getChildAt(i)
                val isDelete = getEntryName(item) == "message_selection_action_delete" ||
                    (item is ViewGroup && rowHasDeleteLabel(item)) ||
                    (item is TextView && isDeleteActionLabel(item.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()))
                paint(item, if (isDelete) dangerColor else palette.textPrimary)
            }
        }

        var menu: ViewGroup? = null

        fun attachMenuToSlot(found: ViewGroup): Boolean {
            if (menu === found && found.parent === menuSlot) return false
            menu = found
            val minW = dp(activity, 200f)
            val maxW = (activity.resources.displayMetrics.widthPixels - dp(activity, 40f)).coerceAtLeast(minW)
            val targetWidth = (found.width.takeIf { it >= minW }
                ?: found.layoutParams?.width?.takeIf { it >= minW }
                ?: dp(activity, 264f)).coerceAtMost(maxW)

            if (found.parent !== menuSlot) {
                (found.parent as? ViewGroup)?.removeView(found)
                val lp = FrameLayout.LayoutParams(targetWidth, wrap, Gravity.TOP or Gravity.START)
                menuSlot.addView(found, lp)
            }

            found.visibility = View.VISIBLE
            found.alpha = 1f
            found.scaleX = 1f
            found.scaleY = 1f
            found.translationX = 0f
            found.translationY = 0f
            found.backgroundTintList = null
            clearCardViewColorsOnly(found)
            applyGlassSheet(found, palette, 22f, false)
            val pad = dp(activity, 6f)
            found.setPadding(
                found.paddingLeft.coerceAtLeast(pad),
                found.paddingTop.coerceAtLeast(pad),
                found.paddingRight.coerceAtLeast(pad),
                found.paddingBottom.coerceAtLeast(pad)
            )
            styleMenu(found)
            found.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                override fun onChildViewAdded(parent: View?, child: View?) {
                    found.post { runCatching { styleMenu(found) } }
                }
                override fun onChildViewRemoved(parent: View?, child: View?) = Unit
            })
            menuSlot.visibility = View.VISIBLE
            found.requestLayout()
            menuSlot.requestLayout()
            return true
        }

        // Pencereye baglanmadan ONCE menuyu tasi (onDetachedFromWindow tetiklenmez)
        locateMenu()?.let { attachMenuToSlot(it) }

        root.viewTreeObserver.addOnGlobalLayoutListener { menu?.let { styleMenu(it) } }
        root.viewTreeObserver.addOnPreDrawListener {
            var justAttached = false
            if (menu == null || menu?.parent !== menuSlot) {
                locateMenu()?.let { justAttached = attachMenuToSlot(it) }
            }

            menu?.let { m ->
                if (m.visibility != View.VISIBLE) m.visibility = View.VISIBLE
                if (m.alpha < 1f) m.alpha = 1f
                if (m.scaleX != 1f) m.scaleX = 1f
                if (m.scaleY != 1f) m.scaleY = 1f
                (m.layoutParams as? ViewGroup.MarginLayoutParams)?.let { mlp ->
                    if (mlp.leftMargin != 0 || mlp.topMargin != 0 || mlp.rightMargin != 0 || mlp.bottomMargin != 0) {
                        mlp.setMargins(0, 0, 0, 0)
                        m.layoutParams = mlp
                    }
                }
                m.translationX = -m.left.toFloat()
                m.translationY = -m.top.toFloat()
                if (m.background == null) {
                    m.backgroundTintList = null
                    applyGlassSheet(m, palette, 22f, false)
                }
            }

            // Menu gercekten menuSlot'a tasinmadan tray yuksekligini ASLA kucultme
            if (tray != null && trayHost != null) {
                val menuStillInTray = findMenu(tray) != null
                if (menu != null && !menuStillInTray) {
                    val pill = if (pillId > 0) tray.findViewById<View>(pillId) else null
                    if (pill != null && pill.height > 0) {
                        val height = pill.top * 2 + pill.height
                        val hostLp = trayHost.layoutParams
                        if (hostLp.height != height) {
                            hostLp.height = height
                            tray.layoutParams.height = height
                            trayHost.layoutParams = hostLp
                            tray.requestLayout()
                        }
                    }
                }
                val loc = IntArray(2)
                trayHost.getLocationOnScreen(loc)
                val wanted = ((root.width - tray.width) / 2).coerceAtLeast(0)
                tray.translationX = (wanted - loc[0] - tray.left).toFloat()
                tray.translationY = -tray.top.toFloat()
            }

            val top = getStatusBarHeight(activity) + dp(activity, 8f)
            val usable = (root.height - top - dp(activity, 28f)).coerceAtLeast(dp(activity, 320f))
            val chips = column.findViewWithTag<View>("wp_ios27_ctx_scroll")
            val fixed = (trayHost?.height ?: 0) + (chips?.height ?: 0) + gap * 3
            val menuMax = (usable - fixed - dp(activity, 150f)).coerceAtLeast(dp(activity, 180f))
            if (menuSlot.maxH != menuMax) {
                menuSlot.maxH = menuMax
                menuSlot.requestLayout()
            }
            val reservedMenuH = when {
                menuSlot.height > 0 -> menuSlot.height.coerceAtMost(menuMax)
                menu != null -> dp(activity, 240f).coerceAtMost(menuMax)
                else -> 0
            }
            val msgMax = (usable - fixed - reservedMenuH).coerceAtLeast(dp(activity, 140f))
            if (msgScroll.maxH != msgMax) {
                msgScroll.maxH = msgMax
                msgScroll.requestLayout()
            }

            val colLp = column.layoutParams as FrameLayout.LayoutParams
            val y = (top + (usable - column.height) / 2).coerceAtLeast(top)
            if (colLp.topMargin != y) {
                colLp.topMargin = y
                column.layoutParams = colLp
            }
            !justAttached
        }
    }

    private fun isCompanionMenuPopup(popup: PopupWindow, spot: ActiveSpotlight): Boolean = false

    private fun bindCompanionMenuPopup(popup: PopupWindow, spot: ActiveSpotlight): Pair<Int, Int> {
        spot.menuPopup = WeakReference(popup)
        spot.companionBound = true
        val content = popup.contentView
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { popup.isClippingEnabled = false }
        }
        if (content != null) {
            styleCompanionMenuTree(content, spot.palette, spot.dangerColor)
            if (content is ViewGroup && styledViews.add(content)) {
                content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    runCatching { styleCompanionMenuTree(content, spot.palette, spot.dangerColor) }
                }
                content.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                    override fun onChildViewAdded(parent: View?, child: View?) {
                        content.post {
                            runCatching { styleCompanionMenuTree(content, spot.palette, spot.dangerColor) }
                        }
                    }
                    override fun onChildViewRemoved(parent: View?, child: View?) = Unit
                })
            }
        }
        val act = spot.activity.get()
        val padSide = if (act != null) dp(act, 16f) else 48
        val estW = (content?.measuredWidth ?: 0).takeIf { it > 0 }
            ?: (popup.width.takeIf { it > 0 } ?: (spot.screenW * 0.62f).toInt())
        val col = spot.column.get()
        val colLoc = IntArray(2)
        val colBottom = if (col != null && col.height > 0) {
            col.getLocationInWindow(colLoc)
            colLoc[1] + col.height
        } else {
            (spot.screenH * 0.44f).toInt()
        }
        val tx = if (spot.alignRight) {
            (spot.screenW - padSide - estW).coerceAtLeast(padSide)
        } else {
            padSide
        }
        val ty = (colBottom + (if (act != null) dp(act, 10f) else 28))
            .coerceIn(padSide, (spot.screenH * 0.65f).toInt())
        spot.targetMenuX = tx
        spot.targetMenuY = ty
        return tx to ty
    }

    private fun scheduleCompanionRebalance(popup: PopupWindow, spot: ActiveSpotlight) {
        val content = popup.contentView ?: return
        val runSync = {
            if (activeSpotlight === spot && popup.isShowing) {
                runCatching {
                    styleCompanionMenuTree(content, spot.palette, spot.dangerColor)
                    rebalanceSpotlightAndCompanion(popup, spot)
                }
            }
        }
        content.post { runSync() }
        content.postDelayed({ runSync() }, 45L)
        content.postDelayed({ runSync() }, 140L)
    }

    private fun rebalanceSpotlightAndCompanion(menuPopup: PopupWindow, spot: ActiveSpotlight) {
        val act = spot.activity.get() ?: return
        val col = spot.column.get() ?: return
        val content = menuPopup.contentView ?: return
        val padSide = dp(act, 16f)
        val gap = dp(act, 10f)
        val statusBarH = getStatusBarHeight(act)
        val navBarH = dp(act, 28f)

        val colH = col.height.takeIf { it > 0 } ?: col.measuredHeight
        val menuW = content.width.takeIf { it > 0 }
            ?: content.measuredWidth.takeIf { it > 0 }
            ?: (spot.screenW * 0.62f).toInt()
        val menuH = content.height.takeIf { it > 0 }
            ?: content.measuredHeight.takeIf { it > 0 }
            ?: dp(act, 280f)
        if (colH <= 0) return

        val availH = (spot.screenH - statusBarH - navBarH).coerceAtLeast(dp(act, 240f))
        val totalH = colH + gap + menuH
        val desiredColTop = (statusBarH + ((availH - totalH) / 2)).coerceIn(
            statusBarH + dp(act, 8f),
            (spot.screenH - navBarH - totalH).coerceAtLeast(statusBarH + dp(act, 8f))
        )

        val colLp = col.layoutParams as? FrameLayout.LayoutParams
        if (colLp != null && (colLp.gravity != (Gravity.TOP or Gravity.START) || colLp.topMargin != desiredColTop)) {
            colLp.gravity = Gravity.TOP or Gravity.START
            colLp.topMargin = desiredColTop
            col.layoutParams = colLp
        }

        val tx = if (spot.alignRight) {
            (spot.screenW - padSide - menuW).coerceAtLeast(padSide)
        } else {
            padSide
        }
        val maxMenuY = (spot.screenH - navBarH - menuH).coerceAtLeast(statusBarH + dp(act, 8f))
        val ty = (desiredColTop + colH + gap).coerceIn(statusBarH + dp(act, 8f), maxMenuY)
        spot.targetMenuX = tx
        spot.targetMenuY = ty

        if (reenteringPopupUpdate.add(menuPopup)) {
            try {
                runCatching { menuPopup.update(tx, ty, -1, -1) }
            } finally {
                reenteringPopupUpdate.remove(menuPopup)
            }
        }
    }

    private fun styleCompanionMenuTree(root: View, palette: IosPalette, dangerColor: Int) {
        val cards = mutableListOf<View>()
        findContextMenuCards(root, null, cards)
        if (cards.isEmpty() && root is ViewGroup) {
            findFallbackMenuCard(root)?.let { cards.add(it) }
        }
        if (cards.isEmpty()) {
            cards.add(root)
        }

        if (root is ViewGroup) {
            clearCardAndBackdrop(root)
            resetMenuVerticalOffsets(root)
        }
        for (card in cards) {
            var cur = card.parent as? View
            var d = 0
            while (cur != null && d < 6) {
                clearCardAndBackdrop(cur)
                if (cur === root) break
                cur = cur.parent as? View
                d++
            }
            clearCardViewColorsOnly(card)
            applyGlassSheet(card, palette, 22f, topOnly = false)
            card.setPadding(
                card.paddingLeft.coerceAtLeast(dp(card.context, 4f)),
                card.paddingTop.coerceAtLeast(dp(card.context, 4f)),
                card.paddingRight.coerceAtLeast(dp(card.context, 4f)),
                card.paddingBottom.coerceAtLeast(dp(card.context, 4f))
            )
        }
        if (root is ViewGroup) {
            styleMenuItemsDeep(root, palette, dangerColor)
        }
    }

    private fun clearCardAndBackdrop(v: View) {
        clearCardViewColorsOnly(v)
        v.background = null
        v.elevation = 0f
    }

    private fun clearCardViewColorsOnly(v: View) {
        val name = v.javaClass.name
        if (name.contains("CardView", ignoreCase = true)) {
            runCatching {
                v.javaClass.getMethod("setCardBackgroundColor", Int::class.javaPrimitiveType)
                    .invoke(v, Color.TRANSPARENT)
            }
            runCatching {
                v.javaClass.getMethod("setCardElevation", Float::class.javaPrimitiveType)
                    .invoke(v, 0f)
            }
        }
    }

    private fun styleMenuItemsDeep(group: ViewGroup, palette: IosPalette, dangerColor: Int) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            when (child) {
                is TextView -> {
                    val txt = child.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    val isDelete = isDeleteActionLabel(txt)
                    val color = if (isDelete) dangerColor else palette.textPrimary
                    child.setTextColor(color)
                    resolveSfForTypeface(child.typeface)?.let { child.typeface = it }
                    val tintFilter = android.graphics.PorterDuffColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN)
                    child.compoundDrawablesRelative.forEach { d -> d?.mutate()?.colorFilter = tintFilter }
                    child.compoundDrawables.forEach { d -> d?.mutate()?.colorFilter = tintFilter }
                }
                is ImageView -> {
                    val parentRow = child.parent as? ViewGroup
                    val hasDelete = parentRow?.let { rowHasDeleteLabel(it) } == true
                    val color = if (hasDelete) dangerColor else palette.textPrimary
                    child.imageTintList = ColorStateList.valueOf(color)
                }
                is ViewGroup -> styleMenuItemsDeep(child, palette, dangerColor)
            }
        }
    }

    private fun isDeleteActionLabel(txt: String): Boolean {
        if (txt.isEmpty()) return false
        return txt == "sil" || txt.startsWith("sil ") || txt.endsWith(" sil") ||
            txt == "delete" || txt.startsWith("delete ") ||
            txt == "löschen" || txt == "удалить" || txt == "حذف"
    }

    private fun rowHasDeleteLabel(row: ViewGroup): Boolean {
        for (i in 0 until row.childCount) {
            val c = row.getChildAt(i)
            if (c is TextView && isDeleteActionLabel(c.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty())) {
                return true
            }
            if (c is ViewGroup && rowHasDeleteLabel(c)) return true
        }
        return false
    }

    private fun hasVisibleMenuItems(node: View): Boolean {
        if (node.visibility != View.VISIBLE) return false
        if (node is TextView && !node.text.isNullOrBlank()) return true
        if (node is ListView || isRecyclerView(node)) return true
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                if (hasVisibleMenuItems(node.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun getStatusBarHeight(activity: Activity): Int {
        val resId = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) activity.resources.getDimensionPixelSize(resId) else dp(activity, 28f)
    }

    private fun lockViewZeroTranslation(view: View) {
        view.translationX = 0f
        view.translationY = 0f
        val listener = android.view.ViewTreeObserver.OnPreDrawListener {
            if (view.translationX != 0f) view.translationX = 0f
            if (view.translationY != 0f) view.translationY = 0f
            true
        }
        view.viewTreeObserver.addOnPreDrawListener(listener)
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                runCatching {
                    if (v.viewTreeObserver.isAlive) {
                        v.viewTreeObserver.removeOnPreDrawListener(listener)
                    }
                }
            }
        })
    }

    private fun prepareIosSpotlightPopup(
        popup: PopupWindow,
        anchor: View?,
        config: Config
    ): Boolean {
        if (popupTransformed.contains(popup)) return true
        val rawContent = popup.contentView as? ViewGroup ?: return false
        val activity = WppCore.getCurrentActivity()
            ?: anchor?.let { activityOf(it.context) }
            ?: activityOf(rawContent.context)
            ?: return false
        if (activity.isFinishing || activity.isDestroyed) return false

        popupTransformed.add(popup)
        val palette = resolvePalette(activity, config)
        val dm = activity.resources.displayMetrics
        val screenW = dm.widthPixels
        val screenH = dm.heightPixels
        val dangerColor = if (palette.dark) 0xFFFF453A.toInt() else 0xFFFF3B30.toInt()

        val selectedRow = findSelectedMessageRow(activity, anchor, popupAnchorViews[popup]?.get())
        val snapshot = selectedRow?.let { runCatching { captureCrispMessageSnapshot(it) }.getOrNull() }
        val alignRight = snapshot?.alignRight ?: false

        // Fullscreen Gaussian blur behind the spotlight popup
        val blurTarget = activity.window?.decorView ?: activity.findViewById<ViewGroup>(android.R.id.content)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurTarget != null) {
            runCatching {
                blurTarget.setRenderEffect(
                    RenderEffect.createBlurEffect(dp(activity, 24f).toFloat().coerceIn(64f, 100f), dp(activity, 24f).toFloat().coerceIn(64f, 100f), Shader.TileMode.CLAMP)
                )
                popupBlurTargets[popup] = WeakReference(blurTarget)
            }
        }

        val actionModeBar = activity.findViewById<View>(Utils.getID("action_mode_bar", "id"))
        if (actionModeBar != null) {
            popupActionModeBars[popup] = WeakReference(actionModeBar)
            actionModeBar.animate().cancel()
            actionModeBar.alpha = 0f
            actionModeBar.visibility = View.INVISIBLE
        }

        val ctxScroll = ContextMenuActionProvider.takeIos27ChipsView(popup)
            ?: rawContent.findViewWithTag<View>("wp_ios27_ctx_scroll")
        (ctxScroll?.parent as? ViewGroup)?.removeView(ctxScroll)

        // Sadece reactions_tray_layout'u ayir ve translation'ini sifirda kilitle
        val trayId = Utils.getID("reactions_tray_layout", "id")
        val trayView = if (trayId > 0) rawContent.findViewById<View>(trayId) else null
        val trayBranch = trayView?.takeIf { it !== rawContent }
        (trayBranch?.parent as? ViewGroup)?.removeView(trayBranch)

        (rawContent.parent as? ViewGroup)?.removeView(rawContent)
        rawContent.background = null
        rawContent.setPadding(0, 0, 0, 0)

        val scrimColor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (palette.dark) Color.argb(92, 0, 0, 0) else Color.argb(58, 0, 0, 0)
        } else {
            if (palette.dark) Color.argb(165, 0, 0, 0) else Color.argb(120, 0, 0, 0)
        }

        val spotlightRoot = FrameLayout(activity).apply {
            tag = "wp_ios27_spotlight_root"
            setBackgroundColor(scrimColor)
            clipChildren = false
            clipToPadding = false
            isClickable = true
            isFocusable = true
            setOnClickListener {
                runCatching { activeSpotlight?.menuPopup?.get()?.dismiss() }
                runCatching { popup.dismiss() }
            }
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    cleanupIosSpotlightPopup(popup)
                }
            })
        }

        val itemGravity = Gravity.CENTER_HORIZONTAL
        val column = LinearLayout(activity).apply {
            tag = "wp_ios27_spotlight_col"
            orientation = LinearLayout.VERTICAL
            gravity = itemGravity
            clipChildren = false
            clipToPadding = false
            setPadding(dp(activity, 16f), 0, dp(activity, 16f), 0)
        }

        // 1) TOP: Reaction tray (locked at translation 0 so WhatsApp never shifts it to top corner)
        if (trayBranch != null) {
            applyGlassSheet(trayBranch, palette, 28f, topOnly = false)
            val trayHost = FrameLayout(activity).apply {
                clipChildren = false
                clipToPadding = false
                addView(
                    trayBranch,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = itemGravity
                bottomMargin = dp(activity, 10f)
            }
            column.addView(trayHost, lp)
        }

        // 2) MIDDLE: Crisp unblurred message bubble (without green selection checkmark)
        var msgView: ImageView? = null
        if (snapshot != null) {
            val maxBubbleH = (screenH * 0.30f).toInt().coerceAtLeast(dp(activity, 110f))
            val maxBubbleW = (screenW - dp(activity, 32f)).coerceAtLeast(dp(activity, 160f))
            val iv = ImageView(activity).apply {
                tag = "wp_ios27_sharp_msg_overlay"
                setImageBitmap(snapshot.bitmap)
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
                maxWidth = maxBubbleW
                elevation = dp(activity, 10f).toFloat()
                isClickable = true
                setOnClickListener { }
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = itemGravity
            }
            column.addView(iv, lp)
            msgView = iv
        }

        // 3) Optional inline menu inside rawContent (hidden cleanly if menu arrives in companion PopupWindow)
        val maxMenuH = (screenH * 0.36f).toInt().coerceAtLeast(dp(activity, 180f))
        val menuHolder = FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            addView(
                rawContent,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            addOnLayoutChangeListener { v, _, top, _, bottom, _, _, _, _ ->
                if (bottom - top > maxMenuH) {
                    val lp = v.layoutParams
                    if (lp != null && lp.height != maxMenuH) {
                        lp.height = maxMenuH
                        v.layoutParams = lp
                    }
                }
            }
        }

        val syncInlineMenu = {
            val hasInline = hasVisibleMenuItems(rawContent)
            menuHolder.visibility = if (hasInline) View.VISIBLE else View.GONE
            if (hasInline) {
                styleCompanionMenuTree(rawContent, palette, dangerColor)
            }
        }
        syncInlineMenu()

        rawContent.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncInlineMenu() }
        rawContent.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
            override fun onChildViewAdded(parent: View?, child: View?) {
                rawContent.post { runCatching { syncInlineMenu() } }
            }
            override fun onChildViewRemoved(parent: View?, child: View?) = Unit
        })

        val menuLp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = itemGravity
            topMargin = dp(activity, 10f)
        }
        column.addView(menuHolder, menuLp)

        // 4) Extra WhatsPosed chips right beneath the focused message (and above the companion menu)
        if (ctxScroll != null) {
            val chipLp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = itemGravity
                topMargin = dp(activity, 8f)
            }
            column.addView(ctxScroll, chipLp)
        }

        val initialTop = (getStatusBarHeight(activity) + (screenH * 0.14f).toInt())
        spotlightRoot.addView(
            column,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                topMargin = initialTop
            }
        )

        val spot = ActiveSpotlight(
            popup = popup,
            activity = WeakReference(activity),
            column = WeakReference(column),
            palette = palette,
            dangerColor = dangerColor,
            alignRight = alignRight,
            screenW = screenW,
            screenH = screenH,
            createdAtMs = android.os.SystemClock.uptimeMillis(),
        )
        activeSpotlight = spot

        installSpotlightLayout(activity, spotlightRoot, column, trayBranch, msgView, palette, dangerColor)
        popup.contentView = spotlightRoot
        popup.width = WindowManager.LayoutParams.MATCH_PARENT
        popup.height = WindowManager.LayoutParams.MATCH_PARENT
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.isFocusable = true
        popup.isOutsideTouchable = true
        popup.isTouchable = true
        runCatching { popup.setTouchInterceptor(null) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { popup.isClippingEnabled = false }
        }

        spotlightRoot.alpha = 0f
        spotlightRoot.animate()
            .alpha(1f)
            .setDuration(160L)
            .setInterpolator(DecelerateInterpolator())
            .start()

        spotlightRoot.post {
            runCatching { popup.setTouchInterceptor(null) }
            runCatching { spotlightRoot.rootView?.setOnTouchListener(null) }
            if (trayBranch != null) {
                trayBranch.translationX = 0f
                trayBranch.translationY = 0f
                animateIosSpringIn(trayBranch)
            }
            if (msgView != null) {
                msgView.scaleX = 0.96f
                msgView.scaleY = 0.96f
                msgView.animate()
                    .scaleX(1.01f)
                    .scaleY(1.01f)
                    .setDuration(200L)
                    .setInterpolator(OvershootInterpolator(0.85f))
                    .start()
            }
            syncInlineMenu()
            if (ctxScroll != null) {
                animateIosSpringIn(ctxScroll)
            }
            spot.menuPopup?.get()?.let { mp ->
                if (mp.isShowing) rebalanceSpotlightAndCompanion(mp, spot)
            }
        }
        return true
    }

    private fun cleanupIosSpotlightPopup(popup: PopupWindow) {
        val spot = activeSpotlight
        if (spot != null && spot.popup === popup) {
            activeSpotlight = null
            spot.menuPopup?.get()?.let { mp ->
                if (dismissingPopups.add(mp)) {
                    try {
                        runCatching { mp.dismiss() }
                    } finally {
                        dismissingPopups.remove(mp)
                    }
                }
            }
        }
        val blurTarget = popupBlurTargets.remove(popup)?.get()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurTarget != null) {
            runCatching { blurTarget.setRenderEffect(null) }
        }
        val actionBar = popupActionModeBars.remove(popup)?.get()
        if (actionBar != null) {
            actionBar.animate().cancel()
            actionBar.alpha = 1f
            actionBar.visibility = View.VISIBLE
        }
        popupAnchorViews.remove(popup)
        popupTransformed.remove(popup)
    }

    private fun findSelectedMessageRow(activity: Activity, anchor: View?, ctorView: View?): View? {
        val list = (activity.findViewById<View>(android.R.id.list) as? ViewGroup)
            ?: findConversationList(activity.findViewById(android.R.id.content))
            ?: return null

        fun rowOf(candidate: View?): View? {
            var cur = candidate
            var depth = 0
            while (cur != null && depth < 14) {
                if (cur.parent === list) return cur
                cur = cur.parent as? View
                depth++
            }
            return null
        }

        rowOf(anchor)?.let { return it }
        rowOf(ctorView)?.let { return it }

        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            if (child.isActivated || child.isSelected || hasSelectedDescendant(child)) {
                return child
            }
        }
        return null
    }

    private fun hasSelectedDescendant(view: View): Boolean {
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val c = view.getChildAt(i)
                if (c.isActivated || c.isSelected || hasSelectedDescendant(c)) return true
            }
        }
        return false
    }

    private fun findConversationList(root: View?): ViewGroup? {
        if (root == null) return null
        if (root is ListView || isRecyclerView(root)) return root as ViewGroup
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findConversationList(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun captureCrispMessageSnapshot(row: View): MessageSnapshot? {
        if (row.width <= 0 || row.height <= 0) return null
        val rowLoc = IntArray(2)
        row.getLocationInWindow(rowLoc)

        val savedBg = row.background
        val savedFg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) row.foreground else null
        val hiddenOverlays = mutableListOf<Pair<View, Float>>()

        val rawBmp = Bitmap.createBitmap(row.width, row.height, Bitmap.Config.ARGB_8888)
        try {
            row.background = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) row.foreground = null
            val bubbleId = Utils.getID("main_layout", "id")
            val bubbleView = if (bubbleId > 0) row.findViewById<View>(bubbleId) else null
            fun isInsideBubble(target: View): Boolean {
                if (bubbleView == null) return false
                var cur: View? = target
                while (cur != null) {
                    if (cur === bubbleView) return true
                    cur = cur.parent as? View
                }
                return false
            }
            fun hideSelectionArtifacts(node: View, depth: Int) {
                if (depth > 8) return
                val entry = getEntryName(node).lowercase(Locale.ROOT)
                val cls = node.javaClass.simpleName.lowercase(Locale.ROOT)
                val insideBubble = isInsideBubble(node)
                val isAvatar = entry.contains("photo") || entry.contains("avatar") || entry.contains("profile")
                val isSelectionUi = entry.contains("selection") || entry.contains("highlight") ||
                    entry.contains("scrim") || entry.contains("check") || entry.contains("selected") ||
                    cls.contains("selectioncheck") || cls.contains("checkbox") || cls.contains("selection")
                if (isSelectionUi && node !== row && !insideBubble) {
                    hiddenOverlays.add(node to node.alpha)
                    node.alpha = 0f
                    return
                }
                if (node !== row && !insideBubble && !isAvatar &&
                    node.width in dp(row.context, 14f)..dp(row.context, 44f) &&
                    node.height in dp(row.context, 14f)..dp(row.context, 44f) &&
                    kotlin.math.abs(node.width - node.height) <= dp(row.context, 6f)
                ) {
                    val nLoc = IntArray(2)
                    node.getLocationInWindow(nLoc)
                    val relX = nLoc[0] - rowLoc[0]
                    if (relX in 0..dp(row.context, 56f)) {
                        hiddenOverlays.add(node to node.alpha)
                        node.alpha = 0f
                        return
                    }
                }
                if (node is ViewGroup) {
                    for (i in 0 until node.childCount) {
                        hideSelectionArtifacts(node.getChildAt(i), depth + 1)
                    }
                }
            }
            hideSelectionArtifacts(row, 0)
            val canvas = Canvas(rawBmp)
            row.draw(canvas)
        } finally {
            row.background = savedBg
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) row.foreground = savedFg
            for ((v, a) in hiddenOverlays) {
                v.alpha = a
            }
        }

        val w = rawBmp.width
        val h = rawBmp.height
        val pixels = IntArray(w * h)
        rawBmp.getPixels(pixels, 0, w, 0, 0, w, h)

        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        val step = 2
        var y = 0
        while (y < h) {
            val rowOffset = y * w
            var x = 0
            while (x < w) {
                val a = (pixels[rowOffset + x] ushr 24) and 0xFF
                if (a > 24) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
                x += step
            }
            y += step
        }

        if (maxX <= minX + 8 || maxY <= minY + 8) {
            return MessageSnapshot(rawBmp, rowLoc[1], alignRight = false)
        }

        // Tarih ayraci balondan seffaf bir seritle ayrilir: en yuksek parcanin ustunu at
        if (maxY >= 0) {
            val minGap = dp(row.context, 3f)
            var segStart = -1
            var lastFilled = -1
            var bestStart = minY
            var bestHeight = 0
            for (yy in minY..maxY step 2) {
                val offset = yy * w
                if ((0 until w step 2).none { (pixels[offset + it] ushr 24) > 24 }) continue
                if (segStart < 0 || yy - lastFilled > minGap) segStart = yy
                lastFilled = yy
                if (yy - segStart > bestHeight) {
                    bestHeight = yy - segStart
                    bestStart = segStart
                }
            }
            if (bestStart > minY) {
                minY = bestStart
                minX = w
                maxX = -1
                for (yy in minY..maxY step 2) {
                    for (xx in 0 until w step 2) {
                        if ((pixels[yy * w + xx] ushr 24) > 24) {
                            if (xx < minX) minX = xx
                            if (xx > maxX) maxX = xx
                        }
                    }
                }
            }
        }

        val pad = dp(row.context, 2f)
        val left = (minX - pad).coerceAtLeast(0)
        val top = (minY - pad).coerceAtLeast(0)
        val right = (maxX + pad + 1).coerceAtMost(w)
        val bottom = (maxY + pad + 1).coerceAtMost(h)
        val cropW = (right - left).coerceAtLeast(1)
        val cropH = (bottom - top).coerceAtLeast(1)
        val alignRight = ((left + right) * 0.5f) > (w * 0.52f)

        val cropped = Bitmap.createBitmap(rawBmp, left, top, cropW, cropH)
        if (cropped !== rawBmp) {
            rawBmp.recycle()
        }
        return MessageSnapshot(cropped, rowLoc[1] + top, alignRight)
    }

    private fun findDetachableTrayBranch(tray: View, root: ViewGroup): View {
        var cur: View = tray
        while (true) {
            val parent = cur.parent as? ViewGroup ?: break
            if (parent === root) break
            if (containsMenuList(parent)) break
            if (parent.childCount > 1) break
            cur = parent
        }
        return cur
    }

    private fun containsMenuList(view: View): Boolean {
        val cls = view.javaClass.name
        if (cls.contains("RecyclerView") || cls.contains("DropDown") || view is ListView) return true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsMenuList(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun findContextMenuCards(node: View, tray: View?, out: MutableList<View>) {
        if (node === tray) return
        val tag = node.tag?.toString().orEmpty()
        if (tag.startsWith("wp_ios27_")) return
        val cls = node.javaClass.name
        if (isRecyclerView(node) || cls.contains("DropDown") || node is ListView) {
            out.add(node)
            return
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                findContextMenuCards(node.getChildAt(i), tray, out)
            }
        }
    }

    private fun findFallbackMenuCard(root: ViewGroup): View? {
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i)
            if (c.visibility == View.VISIBLE && c is ViewGroup && c.childCount > 0) {
                return c
            }
        }
        return null
    }

    private fun clearParentDarkBackdrops(card: View, stopAt: ViewGroup) {
        var cur = card.parent as? View
        var depth = 0
        while (cur != null && cur !== stopAt && depth < 6) {
            cur.background = null
            cur.elevation = 0f
            cur = cur.parent as? View
            depth++
        }
    }

    private fun resetMenuVerticalOffsets(root: ViewGroup) {
        root.translationY = 0f
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i)
            c.translationY = 0f
            (c.layoutParams as? ViewGroup.MarginLayoutParams)?.let { mlp ->
                if (mlp.topMargin > 0) {
                    mlp.topMargin = 0
                    c.layoutParams = mlp
                }
            }
            if (c is ViewGroup && !isRecyclerView(c) && c !is ListView) {
                for (j in 0 until c.childCount) {
                    val gc = c.getChildAt(j)
                    gc.translationY = 0f
                    (gc.layoutParams as? ViewGroup.MarginLayoutParams)?.let { mlp ->
                        if (mlp.topMargin > 0) {
                            mlp.topMargin = 0
                            gc.layoutParams = mlp
                        }
                    }
                }
            }
        }
    }

    private fun styleContextMenuItems(group: ViewGroup, palette: IosPalette, dangerColor: Int) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            when (child) {
                is TextView -> {
                    val txt = child.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    val isDelete = txt == "sil" || txt == "delete" || txt.startsWith("delete ")
                    child.setTextColor(if (isDelete) dangerColor else palette.textPrimary)
                    resolveSfForTypeface(child.typeface)?.let { child.typeface = it }
                }
                is ImageView -> {
                    val parentRow = child.parent as? ViewGroup
                    val hasDeleteText = parentRow?.let { rowContainsDeleteText(it) } == true
                    child.imageTintList = ColorStateList.valueOf(
                        if (hasDeleteText) dangerColor else palette.textPrimary
                    )
                }
                is ViewGroup -> styleContextMenuItems(child, palette, dangerColor)
            }
        }
    }

    private fun rowContainsDeleteText(row: ViewGroup): Boolean {
        for (i in 0 until row.childCount) {
            val c = row.getChildAt(i)
            if (c is TextView) {
                val t = c.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                if (t == "sil" || t == "delete" || t.startsWith("delete ")) return true
            }
        }
        return false
    }

    private fun animateIosSpringIn(view: View) {
        view.scaleX = 0.88f
        view.scaleY = 0.88f
        view.alpha = 0f
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(210L)
            .setInterpolator(OvershootInterpolator(1.08f))
            .start()
    }

    private val inSfCreate = java.lang.ThreadLocal<Boolean>()

    private fun ensureSfProFonts() {
        if (fontsLoaded) return
        synchronized(this) {
            if (fontsLoaded) return
            runCatching {
                val assets = FeatureLoader.moduleContext.assets
                sfRegular = runCatching { Typeface.createFromAsset(assets, "fonts/sf_pro_regular.otf") }.getOrNull()
                sfMedium = runCatching { Typeface.createFromAsset(assets, "fonts/sf_pro_medium.otf") }.getOrNull()
                sfSemibold = runCatching { Typeface.createFromAsset(assets, "fonts/sf_pro_semibold.otf") }.getOrNull()
                sfBold = runCatching { Typeface.createFromAsset(assets, "fonts/sf_pro_bold.otf") }.getOrNull()
            }
            fontsLoaded = true
        }
    }

    private fun isAlreadySfPro(tf: Typeface?): Boolean {
        if (tf == null) return false
        return tf === sfRegular || tf === sfMedium || tf === sfSemibold || tf === sfBold
    }

    private fun resolveSfByWeight(weight: Int): Typeface? {
        ensureSfProFonts()
        val reg = sfRegular ?: return null
        return when {
            weight >= 700 -> sfBold ?: sfSemibold ?: reg
            weight >= 600 -> sfSemibold ?: sfBold ?: reg
            weight >= 500 -> sfMedium ?: sfSemibold ?: reg
            else -> reg
        }
    }

    private fun resolveSfForTypeface(orig: Typeface?, styleInt: Int = 0): Typeface? {
        ensureSfProFonts()
        val reg = sfRegular ?: return null
        if (orig === Typeface.MONOSPACE) return null

        val wantBoldFlag = (styleInt and Typeface.BOLD) != 0
        val weight = when {
            wantBoldFlag -> 700
            orig === sfBold -> 700
            orig === sfSemibold -> 600
            orig === sfMedium -> 500
            orig === sfRegular -> 400
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && orig != null -> orig.weight
            orig?.isBold == true -> 700
            else -> 400
        }

        val chosen = resolveSfByWeight(weight) ?: reg
        return if (chosen === orig) null else chosen
    }

    private fun isPrivateUseIconText(tv: TextView): Boolean {
        val txt = tv.text
        return !txt.isNullOrEmpty() && txt.length <= 2 && txt[0].code in 0xE000..0xF8FF
    }

    private fun hookGlobalSfProTypeface() {
        runCatching {
            TextView::class.java.resolve().method {
                name = "setTypeface"
            }.hookAll {
                before {
                    if (args.isEmpty()) return@before
                    val tv = instance as? TextView ?: return@before
                    if (isPrivateUseIconText(tv)) return@before
                    val orig = args[0] as? Typeface
                    val styleInt = if (args.size >= 2) (args[1] as? Int) ?: 0 else 0
                    val sf = resolveSfForTypeface(orig, styleInt)
                    if (sf != null) {
                        args[0] = sf
                    }
                    if (args.size >= 2 && (sf != null || isAlreadySfPro(orig))) {
                        // ITALIC bayragini koru ki TextView/StyleSpan SF Pro uzerine egiklik (-0.25f) uygulasin
                        args[1] = styleInt and Typeface.ITALIC
                    }
                }
            }
        }
        runCatching {
            TextView::class.java.resolve().method {
                name = "setTextAppearance"
            }.hookAll {
                after {
                    val tv = instance as? TextView ?: return@after
                    if (isPrivateUseIconText(tv)) return@after
                    val cur = tv.typeface
                    val sf = resolveSfForTypeface(cur, cur?.style ?: 0) ?: return@after
                    tv.typeface = sf
                }
            }
        }
        // StyleSpan (*kalin* / _italik_) cagrilari Roboto'ya dusmesin diye Typeface.create yakala
        runCatching {
            Typeface::class.java.resolve().method {
                name = "create"
            }.hookAll {
                before {
                    if (inSfCreate.get() == true) return@before
                    if (args.size == 2 && args[0] is Typeface && args[1] is Int) {
                        val base = args[0] as Typeface
                        if (base === Typeface.MONOSPACE) return@before
                        if (isAlreadySfPro(base) ||
                            base === Typeface.DEFAULT ||
                            base === Typeface.DEFAULT_BOLD ||
                            base === Typeface.SANS_SERIF
                        ) {
                            val styleInt = args[1] as Int
                            val weight = when {
                                (styleInt and Typeface.BOLD) != 0 -> 700
                                base === sfBold -> 700
                                base === sfSemibold -> 600
                                base === sfMedium -> 500
                                base === sfRegular -> 400
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> base.weight
                                base.isBold -> 700
                                else -> 400
                            }
                            inSfCreate.set(true)
                            try {
                                resolveSfByWeight(weight)?.let { result = it }
                            } finally {
                                inSfCreate.set(false)
                            }
                        }
                    } else if (args.size == 3 && args[0] is Typeface && args[1] is Int && args[2] is Boolean) {
                        val base = args[0] as Typeface
                        if (base === Typeface.MONOSPACE) return@before
                        if (isAlreadySfPro(base) ||
                            base === Typeface.DEFAULT ||
                            base === Typeface.DEFAULT_BOLD ||
                            base === Typeface.SANS_SERIF
                        ) {
                            val weight = args[1] as Int
                            inSfCreate.set(true)
                            try {
                                resolveSfByWeight(weight)?.let { result = it }
                            } finally {
                                inSfCreate.set(false)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun loadConfig(): Config = Config(
        oledCanvas = xprefs.getBoolean("ios27_oled_canvas", true),
        largeHeaderAndSearch = xprefs.getBoolean("ios27_header_search", true),
        translucentHomeHeader = xprefs.getBoolean("ios27_translucent_header", true),
        dockSearchBar = xprefs.getBoolean("floating_bottom_bar", false) && xprefs.getBoolean("fbb_dock_search", false),
        hideExtraHeaderIcons = xprefs.getBoolean("ios27_hide_extra_icons", false),
        glassOverlays = xprefs.getBoolean("ios27_glass_overlays", true),
        glassFabs = xprefs.getBoolean("ios27_glass_fabs", true),
        iosTypography = xprefs.getBoolean("ios27_typography", true),
        contactGlassCards = xprefs.getBoolean("ios27_contact_cards", true),
    )

    private fun isDark(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun resolvePalette(context: Context, config: Config): IosPalette {
        val dark = isDark(context)
        return if (dark) {
            IosPalette(
                dark = true,
                canvas = if (config.oledCanvas) 0xFF000000.toInt() else 0xFF0B0D10.toInt(),
                surface = 0xFF1C1C1E.toInt(),
                surfaceElevated = 0xFF2C2C2E.toInt(),
                glassTop = 0xDD26282D.toInt(),
                glassBottom = 0xCE17181C.toInt(),
                glassBorder = 0x45FFFFFF,
                glassSpecular = 0x2EFFFFFF,
                accentGreen = 0xFF30D158.toInt(),
                accentBlue = 0xFF0A84FF.toInt(),
                divider = 0x1FFFFFFF,
                textPrimary = 0xFFFFFFFF.toInt(),
                textSecondary = 0x99EBEBF5.toInt(),
                chipBg = 0xFF1C1C1E.toInt(),
                chipSelectedBg = 0xFF0E331F.toInt(),
                ripple = 0x26FFFFFF,
            )
        } else {
            IosPalette(
                dark = false,
                canvas = 0xFFFFFFFF.toInt(),
                surface = 0xFFF2F2F7.toInt(),
                surfaceElevated = 0xFFFFFFFF.toInt(),
                glassTop = 0xECFFFFFF.toInt(),
                glassBottom = 0xDCF2F4F8.toInt(),
                glassBorder = 0x66FFFFFF,
                glassSpecular = 0x80FFFFFF.toInt(),
                accentGreen = 0xFF25D366.toInt(),
                accentBlue = 0xFF007AFF.toInt(),
                divider = 0x18000000,
                textPrimary = 0xFF000000.toInt(),
                textSecondary = 0x993C3C43.toInt(),
                chipBg = 0xFFF0F0F5.toInt(),
                chipSelectedBg = 0xFFD9FDD3.toInt(),
                ripple = 0x1A000000,
            )
        }
    }

    private fun styleActivityWindow(activity: Activity, config: Config) {
        if (activity.isFinishing || activity.isDestroyed) return
        val palette = resolvePalette(activity, config)
        val isConv = isConversationActivity(activity)
        val isHome = isHomeActivity(activity)
        val isInfo = isContactOrGroupInfoActivity(activity)
        val isSettings = isSettingsLikeActivity(activity)

        if (!isConv) {
            activity.window?.let { w ->
                val bg = if (isInfo || isSettings) {
                    if (palette.dark) palette.canvas else palette.surface
                } else {
                    palette.canvas
                }
                w.setBackgroundDrawable(ColorDrawable(bg))
                runCatching {
                    w.statusBarColor = bg
                    if (!xprefs.getBoolean("floating_bottom_bar", false)) {
                        w.navigationBarColor = bg
                    }
                }
            }
        }

        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val pass = {
            if (!activity.isFinishing && !activity.isDestroyed) {
                if (isHome && config.largeHeaderAndSearch) {
                    installAuthenticIosHomeHeader(activity, palette, config)
                }
                walkAndStyle(content, activity, config, palette, 0)
            }
        }
        content.post { pass() }
        content.postDelayed({ pass() }, 240L)
        content.postDelayed({ pass() }, 650L)
    }

    private fun installAuthenticIosHomeHeader(activity: Activity, palette: IosPalette, config: Config) {
        val toolbarId = Utils.getID("toolbar", "id")
        val toolbar = if (toolbarId > 0) activity.findViewById<ViewGroup>(toolbarId) else null
        if (toolbar == null) return

        toolbar.elevation = 0f
        toolbar.stateListAnimator = null
        toolbar.outlineProvider = null
        if (config.translucentHomeHeader) {
            toolbar.background = null
        } else {
            toolbar.setBackgroundColor(palette.canvas)
        }

        // Hide original WhatsApp logo & small toolbar title
        val logoId = Utils.getID("toolbar_logo", "id")
        if (logoId > 0) {
            toolbar.findViewById<View>(logoId)?.visibility = View.GONE
        }
        for (i in 0 until toolbar.childCount) {
            val child = toolbar.getChildAt(i)
            val tag = child.tag?.toString().orEmpty()
            if (tag.startsWith("wp_ios27_")) continue
            if (child is TextView) {
                child.visibility = View.GONE
            } else if (child is LinearLayout && child.childCount in 1..2 && child.getChildAt(0) is TextView) {
                child.visibility = View.GONE
            }
        }

        // Organize ActionMenuView
        val actionMenu = findActionMenuView(toolbar)
        if (actionMenu != null) {
            organizeIosActionMenu(activity, toolbar, actionMenu, palette, config)
            if (styledViews.add(actionMenu)) {
                actionMenu.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                    override fun onChildViewAdded(parent: View?, child: View?) {
                        actionMenu.post {
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                organizeIosActionMenu(activity, toolbar, actionMenu, resolvePalette(activity, config), config)
                            }
                        }
                    }
                    override fun onChildViewRemoved(parent: View?, child: View?) = Unit
                })
            }
        }

        val btnSize = dp(activity, 34f)

        // Left circular (...) glass pill
        val moreBtn = toolbar.findViewWithTag<ImageView>("wp_ios27_more_btn") ?: ImageView(activity).apply {
            tag = "wp_ios27_more_btn"
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "Menu"
            clipToOutline = true
            val lp = createToolbarLayoutParams(toolbar, btnSize, btnSize, Gravity.START or Gravity.CENTER_VERTICAL)
            (lp as? ViewGroup.MarginLayoutParams)?.let {
                it.marginStart = dp(activity, 12f)
                it.marginEnd = dp(activity, 6f)
            }
            toolbar.addView(this, 0, lp)
        }
        moreBtn.setImageDrawable(IosDotsDrawable(palette.textPrimary))
        moreBtn.background = makeCircleGlassDrawable(activity, palette, isGreen = false)
        moreBtn.setOnClickListener {
            showIosMorePopup(activity, toolbar, moreBtn, resolvePalette(activity, config), config)
        }

        // Reserve clean right-edge slot in toolbar so ActionMenuView never overlaps the green (+) button
        val basePadRight = toolbarBasePadRight.getOrPut(toolbar) { toolbar.paddingRight }
        val targetPadRight = basePadRight + dp(activity, 46f)
        toolbar.clipToPadding = false
        if (toolbar.paddingRight != targetPadRight) {
            toolbar.setPadding(toolbar.paddingLeft, toolbar.paddingTop, targetPadRight, toolbar.paddingBottom)
        }

        // Right circular bright iOS green (+) button
        val plusBtn = toolbar.findViewWithTag<ImageView>("wp_ios27_plus_btn") ?: ImageView(activity).apply {
            tag = "wp_ios27_plus_btn"
            setImageDrawable(IosPlusDrawable(if (palette.dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()))
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = "New Chat"
            background = makeCircleGlassDrawable(activity, palette, isGreen = true)
            clipToOutline = true
            setOnClickListener {
                findHomeFab(activity)?.performClick()
            }
            toolbar.addView(this, ViewGroup.MarginLayoutParams(btnSize, btnSize))
        }

        val pinPlusToRight = {
            if (toolbar.width > btnSize) {
                val r = toolbar.width - dp(activity, 12f)
                val l = r - btnSize
                val t = ((toolbar.height - btnSize) / 2).coerceAtLeast(0)
                if (plusBtn.left != l || plusBtn.top != t || plusBtn.right != r) {
                    plusBtn.layout(l, t, r, t + btnSize)
                }
            }
        }
        toolbar.post { pinPlusToRight() }
        if (styledViews.add(plusBtn)) {
            toolbar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> pinPlusToRight() }
            plusBtn.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> pinPlusToRight() }
        }

        // Row 2: Large bold SF Pro Display Title below toolbar
        val titleView = ensureLargeTitleView(activity, toolbar, palette, config)
        if (titleView != null) {
            syncLargeTitleWithBottomNav(activity, titleView)
        }

        // Strip opaque panel behind top bar & apply lightweight pinned-bar translucent surface
        applyHomeHeaderSurface(activity, toolbar, titleView, palette, config)

        // Remove any legacy IOS27 search bar view (now rendered with real AGSL Liquid Glass by FloatingBottomBar)
        removeDockSearchBar(activity)

        // Hide bottom-right Android FAB on HomeActivity
        findHomeFab(activity)?.let { fab ->
            fab.alpha = 0f
            fab.scaleX = 0.01f
            fab.scaleY = 0.01f
            fab.elevation = 0f
            fab.translationX = dp(activity, 200f).toFloat()
        }

        installedHeaders.add(activity)
    }

    private fun findHomeHeaderRoot(toolbar: ViewGroup): ViewGroup {
        var headerRoot: ViewGroup = toolbar
        var parent: ViewGroup? = toolbar.parent as? ViewGroup
        var depth = 0
        while (parent != null && depth < 5) {
            val isVertLinear = parent is LinearLayout && parent.orientation == LinearLayout.VERTICAL
            val simpleName = parent.javaClass.simpleName
            val entry = getEntryName(parent).lowercase(Locale.ROOT)
            val isHeaderWrap = isVertLinear ||
                simpleName.contains("AppBarLayout", ignoreCase = true) ||
                entry in TOP_BAR_NAMES ||
                entry.contains("toolbar") ||
                entry.contains("header") ||
                entry.contains("appbar")
            if (!isHeaderWrap) break
            headerRoot = parent
            parent = parent.parent as? ViewGroup
            depth++
        }
        return headerRoot
    }

    private fun applyHomeHeaderSurface(
        activity: Activity,
        toolbar: ViewGroup,
        titleView: TextView?,
        palette: IosPalette,
        config: Config
    ) {
        val headerRoot = findHomeHeaderRoot(toolbar)

        // Clear every intermediate wrapper's solid background between toolbar and headerRoot
        var cur: View? = toolbar
        while (cur != null && cur !== headerRoot) {
            cur.background = null
            cur.elevation = 0f
            cur.stateListAnimator = null
            cur.outlineProvider = null
            cur = cur.parent as? View
        }
        titleView?.elevation = 0f
        titleView?.stateListAnimator = null

        // Strip any opaque placeholder/backdrop children inside headerRoot (the panel behind the top bar)
        for (i in 0 until headerRoot.childCount) {
            val c = headerRoot.getChildAt(i)
            val tag = c.tag?.toString().orEmpty()
            if (tag.startsWith("wp_ios27_")) continue
            val entry = getEntryName(c).lowercase(Locale.ROOT)
            if (entry.contains("placeholder") || entry.contains("scrim") ||
                entry.contains("backdrop") || entry.contains("background") ||
                entry.contains("toolbar_holder") || entry.contains("toolbar_container") ||
                (c !is ViewGroup && c !is TextView && c !is ImageView)
            ) {
                c.background = null
                c.elevation = 0f
            } else if (config.translucentHomeHeader && (c === toolbar || entry in TOP_BAR_NAMES || c is LinearLayout)) {
                c.background = null
                c.elevation = 0f
                c.stateListAnimator = null
            }
        }

        headerRoot.elevation = 0f
        headerRoot.stateListAnimator = null
        headerRoot.outlineProvider = null

        if (config.translucentHomeHeader) {
            titleView?.background = null
            val baseRgb = palette.canvas and 0x00FFFFFF
            val topAlpha = if (palette.dark) 0xD6 else 0xDE
            val midAlpha = if (palette.dark) 0xBA else 0xC6
            val botAlpha = if (palette.dark) 0x8A else 0x94
            val grad = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    (topAlpha shl 24) or baseRgb,
                    (midAlpha shl 24) or baseRgb,
                    (botAlpha shl 24) or baseRgb,
                )
            )
            headerRoot.background = grad
            headerRoot.bringToFront()
        } else {
            titleView?.setBackgroundColor(palette.canvas)
            headerRoot.setBackgroundColor(palette.canvas)
        }
    }

    private fun ensureDockSearchBar(
        activity: Activity,
        toolbar: ViewGroup,
        palette: IosPalette,
        config: Config
    ) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val existing = root.findViewWithTag<LinearLayout>("wp_ios27_dock_search_bar")
        val isTr = Locale.getDefault().language.equals("tr", ignoreCase = true)

        val pill = existing ?: LinearLayout(activity).apply {
            tag = "wp_ios27_dock_search_bar"
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipToOutline = true
            isClickable = true
            isFocusable = true
            elevation = dp(activity, 8f).toFloat()

            val icon = ImageView(activity).apply {
                tag = "wp_ios27_dock_search_icon"
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val iconSz = dp(activity, 18f)
            addView(
                icon,
                LinearLayout.LayoutParams(iconSz, iconSz).apply {
                    marginStart = dp(activity, 16f)
                    marginEnd = dp(activity, 10f)
                }
            )

            val label = TextView(activity).apply {
                tag = "wp_ios27_dock_search_label"
                text = if (isTr) "Ara" else "Search"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                maxLines = 1
            }
            addView(
                label,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )

            val sideMargin = dp(activity, xprefs.getInt("fbb_side_margin", 14).coerceAtLeast(14).toFloat())
            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(activity, 42f),
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                marginStart = sideMargin
                marginEnd = sideMargin
                bottomMargin = dp(activity, 94f)
            }
            root.addView(this, lp)
        }

        val glass = buildGlassDrawable(
            context = activity,
            topColor = palette.glassTop,
            bottomColor = palette.glassBottom,
            borderColor = palette.glassBorder,
            specularColor = palette.glassSpecular,
            radiusDp = 21f,
            topOnly = false
        )
        pill.background = RippleDrawable(ColorStateList.valueOf(palette.ripple), glass, null)
        pill.findViewWithTag<ImageView>("wp_ios27_dock_search_icon")
            ?.setImageDrawable(IosSearchDrawable(palette.textSecondary))
        pill.findViewWithTag<TextView>("wp_ios27_dock_search_label")?.apply {
            setTextColor(palette.textSecondary)
            if (config.iosTypography) {
                ensureSfProFonts()
                sfMedium?.let { typeface = it }
            }
        }
        pill.setOnClickListener {
            triggerHomeSearch(activity, toolbar)
        }

        val syncPos = {
            if (!activity.isFinishing && !activity.isDestroyed) {
                syncDockSearchPosition(activity, root, pill)
            }
        }
        pill.post { syncPos() }
        if (styledViews.add(pill)) {
            root.viewTreeObserver.addOnGlobalLayoutListener {
                runCatching { syncPos() }
            }
        }
    }

    private fun removeDockSearchBar(activity: Activity) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val existing = root.findViewWithTag<View>("wp_ios27_dock_search_bar") ?: return
        (existing.parent as? ViewGroup)?.removeView(existing)
    }

    private fun syncDockSearchPosition(activity: Activity, root: ViewGroup, pill: View) {
        val navId = Utils.getID("bottom_nav", "id")
        val nav = if (navId > 0) activity.findViewById<View>(navId) else null
        val navVisible = nav != null && nav.isShown && nav.visibility == View.VISIBLE && nav.height > 0
        val imeVisible = ViewCompat.getRootWindowInsets(root)
            ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        val searchActive = isHomeSearchActive(activity)
        val actionModeVisible = activity.findViewById<View>(Utils.getID("action_mode_bar", "id"))
            ?.let { it.isShown && it.visibility == View.VISIBLE } == true

        if (!navVisible || imeVisible || searchActive || actionModeVisible) {
            if (pill.visibility != View.GONE) pill.visibility = View.GONE
            return
        }

        if (pill.visibility != View.VISIBLE) pill.visibility = View.VISIBLE

        val rootLoc = IntArray(2)
        val navLoc = IntArray(2)
        root.getLocationInWindow(rootLoc)
        nav!!.getLocationInWindow(navLoc)

        val rootBottom = rootLoc[1] + root.height
        val spaceBelowNavTop = (rootBottom - navLoc[1]).coerceAtLeast(nav.height)
        val desiredBottom = spaceBelowNavTop + dp(activity, 10f)

        val lp = pill.layoutParams as? FrameLayout.LayoutParams
        if (lp != null && kotlin.math.abs(lp.bottomMargin - desiredBottom) > 2) {
            lp.bottomMargin = desiredBottom
            pill.layoutParams = lp
        }

        val navContainer = nav.parent as? View
        if (navContainer != null) {
            if (pill.translationY != navContainer.translationY) {
                pill.translationY = navContainer.translationY
            }
            if (pill.alpha != navContainer.alpha) {
                pill.alpha = navContainer.alpha
            }
        }
        pill.bringToFront()
    }

    private fun isHomeSearchActive(activity: Activity): Boolean {
        for (name in arrayOf("search_src_text", "search_view", "toolbar_search", "search_et")) {
            val id = Utils.getID(name, "id")
            if (id > 0) {
                val v = activity.findViewById<View>(id)
                if (v != null && v.isShown && v.visibility == View.VISIBLE) {
                    return true
                }
            }
        }
        return false
    }

    private fun triggerHomeSearch(activity: Activity, toolbar: ViewGroup) {
        // 1) Try native WhatsApp search pill / search holder
        for (name in arrayOf("my_search_bar", "search_bar", "search_pill", "search_text", "search_holder")) {
            val id = Utils.getID(name, "id")
            if (id <= 0) continue
            val v = activity.findViewById<View>(id) ?: continue
            val hit = runCatching {
                if (v.hasOnClickListeners()) {
                    v.performClick()
                } else if (v is ViewGroup) {
                    var clicked = false
                    for (i in 0 until v.childCount) {
                        val c = v.getChildAt(i)
                        if (c.hasOnClickListeners() && c.performClick()) {
                            clicked = true
                            break
                        }
                    }
                    if (!clicked) v.performClick() else true
                } else {
                    v.performClick()
                }
            }.getOrDefault(false)
            if (hit) return
        }

        // 2) Try toolbar menu item (including tucked items)
        val menu = getToolbarMenu(toolbar)
        val searchId = Utils.getID("menuitem_search", "id")
        if (menu != null) {
            if (searchId > 0 && menu.findItem(searchId) != null) {
                if (runCatching { menu.performIdentifierAction(searchId, 0) }.getOrDefault(false)) return
            }
            for (i in 0 until menu.size()) {
                val mi = menu.getItem(i)
                val title = mi.title?.toString().orEmpty().lowercase(Locale.ROOT)
                if (title.contains("search") || title.contains("ara") ||
                    title.contains("buscar") || title.contains("rechercher")
                ) {
                    if (runCatching { menu.performIdentifierAction(mi.itemId, 0) }.getOrDefault(false)) return
                    if (runCatching { activity.onOptionsItemSelected(mi) }.getOrDefault(false)) return
                }
            }
        }

        val actionMenu = findActionMenuView(toolbar)
        if (actionMenu != null) {
            for (i in 0 until actionMenu.childCount) {
                val item = actionMenu.getChildAt(i)
                val mi = extractMenuItem(item) ?: findMenuItemByActionView(toolbar, item)
                if (isSearchAction(item, mi)) {
                    triggerMenuEntry(activity, toolbar, TuckedMenuEntry(item, mi, "Search", null))
                    return
                }
            }
        }

        // 3) Fallback
        runCatching { activity.onSearchRequested() }
    }

    private fun ensureLargeTitleView(
        activity: Activity,
        toolbar: ViewGroup,
        palette: IosPalette,
        config: Config
    ): TextView? {
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return null
        val existing = root.findViewWithTag<TextView>("wp_ios27_large_title")
        if (existing != null) {
            existing.setTextColor(palette.textPrimary)
            if (config.translucentHomeHeader) {
                existing.background = null
            } else {
                existing.setBackgroundColor(palette.canvas)
            }
            existing.post { syncContentBelowLargeHeader(activity, toolbar, existing, config) }
            return existing
        }

        var childBranch: View = toolbar
        var parent: ViewGroup? = toolbar.parent as? ViewGroup
        var depth = 0
        while (parent != null && depth < 4) {
            if (parent is LinearLayout && parent.orientation == LinearLayout.VERTICAL) {
                break
            }
            childBranch = parent
            parent = parent.parent as? ViewGroup
            depth++
        }
        val targetContainer = parent as? LinearLayout ?: return null
        if (targetContainer.orientation != LinearLayout.VERTICAL) return null

        val idx = targetContainer.indexOfChild(childBranch)
        if (idx < 0) return null

        val defaultTitle = if (Locale.getDefault().language.equals("tr", ignoreCase = true)) {
            "Sohbetler"
        } else {
            "Chats"
        }

        val tv = TextView(activity).apply {
            tag = "wp_ios27_large_title"
            text = defaultTitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            setTextColor(palette.textPrimary)
            if (config.translucentHomeHeader) {
                background = null
            } else {
                setBackgroundColor(palette.canvas)
            }
            letterSpacing = -0.03f
            setPadding(dp(activity, 16f), 0, dp(activity, 16f), dp(activity, 6f))
            typeface = if (config.iosTypography) {
                ensureSfProFonts()
                sfBold ?: Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            } else {
                Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
        }
        bindArchiveShortcut(tv, activity)

        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        targetContainer.addView(tv, idx + 1, lp)
        tv.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncContentBelowLargeHeader(activity, toolbar, tv, config)
        }
        tv.post { syncContentBelowLargeHeader(activity, toolbar, tv, config) }
        return tv
    }

    private fun bindArchiveShortcut(titleView: TextView, activity: Activity) {
        val typeArchive = xprefs.getString("typearchive", "0") ?: "0"
        if (typeArchive != "1" && typeArchive != "2") return
        val openArchive = {
            runCatching {
                val archivedClass = Unobfuscator.findFirstClassUsingName(
                    activity.classLoader,
                    StringMatchType.EndsWith,
                    "ArchivedConversationsActivity"
                )
                val intent = Intent().apply {
                    setClassName(Utils.application.packageName, archivedClass.name)
                }
                activity.startActivity(intent)
            }
        }
        when (typeArchive) {
            "1" -> {
                titleView.isClickable = true
                titleView.setOnClickListener(object : OnMultiClickListener(5, 700L) {
                    override fun onMultiClick(v: View) {
                        openArchive()
                    }
                })
            }
            "2" -> {
                titleView.isLongClickable = true
                titleView.setOnLongClickListener {
                    openArchive()
                    true
                }
            }
        }
    }

    private fun syncContentBelowLargeHeader(
        activity: Activity,
        toolbar: ViewGroup,
        titleView: TextView,
        config: Config
    ) {
        val extraH = titleView.height.takeIf { it > 0 } ?: dp(activity, 42f)
        val headerRoot = findHomeHeaderRoot(toolbar)
        if (styledViews.add(headerRoot)) {
            headerRoot.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                runCatching { syncIgStatusesBelowHeader(activity, headerRoot, config) }
            }
        }
        val overlayParent = headerRoot.parent as? ViewGroup
        if (overlayParent != null && !(overlayParent is LinearLayout && overlayParent.orientation == LinearLayout.VERTICAL)) {
            val headerBottom = headerRoot.bottom
            for (i in 0 until overlayParent.childCount) {
                val sib = overlayParent.getChildAt(i)
                if (sib === headerRoot || sib.visibility != View.VISIBLE) continue
                if (sib.tag?.toString()?.startsWith("wp_") == true) continue
                if (sib.height > 0 && sib.height < dp(activity, 180f)) continue
                val mlp = sib.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
                val baseTop = siblingBaseTopMargin.getOrPut(sib) { mlp.topMargin }

                if (config.translucentHomeHeader) {
                    if (mlp.topMargin != baseTop) {
                        mlp.topMargin = baseTop
                        sib.layoutParams = mlp
                    }
                } else {
                    val overlapsHeader = headerBottom <= 0 || sib.top < headerBottom - dp(activity, 6f) || mlp.topMargin > baseTop
                    if (overlapsHeader) {
                        val desiredTop = baseTop + extraH
                        if (mlp.topMargin != desiredTop) {
                            mlp.topMargin = desiredTop
                            sib.layoutParams = mlp
                        }
                    }
                }
            }
        }
        syncIgStatusesBelowHeader(activity, headerRoot, config)
    }

    private fun getHomeHeaderBottomInWindow(activity: Activity): Int {
        val toolbarId = Utils.getID("toolbar", "id")
        val toolbar = if (toolbarId > 0) activity.findViewById<ViewGroup>(toolbarId) else null
        if (toolbar == null) return 0
        val headerRoot = findHomeHeaderRoot(toolbar)
        if (headerRoot.height <= 0) return 0
        val loc = IntArray(2)
        headerRoot.getLocationInWindow(loc)
        return loc[1] + headerRoot.height
    }

    private fun syncIgStatusesBelowHeader(activity: Activity, headerRoot: ViewGroup, config: Config) {
        if (!config.largeHeaderAndSearch) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val hLoc = IntArray(2)
        headerRoot.getLocationInWindow(hLoc)
        val headerBottomY = if (headerRoot.height > 0) hLoc[1] + headerRoot.height else return

        fun walkIg(node: View, depth: Int) {
            if (depth > 16) return
            if (node.javaClass.simpleName.contains("IGStatus", ignoreCase = true)) {
                val parent = node.parent as? ViewGroup
                if (parent != null && parent !is ListView) {
                    val mlp = node.layoutParams as? ViewGroup.MarginLayoutParams
                    if (mlp != null) {
                        val pLoc = IntArray(2)
                        parent.getLocationInWindow(pLoc)
                        val baseTop = igStatusBaseTopMargin.getOrPut(node) { mlp.topMargin }
                        val overlap = (headerBottomY - pLoc[1]).coerceAtLeast(0)
                        val desiredTop = maxOf(baseTop, overlap + if (overlap > 0) dp(activity, 4f) else 0)
                        if (mlp.topMargin != desiredTop) {
                            mlp.topMargin = desiredTop
                            node.layoutParams = mlp
                        }
                    }
                }
                return
            }
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) {
                    walkIg(node.getChildAt(i), depth + 1)
                }
            }
        }
        walkIg(content, 0)
    }

    private fun findSiblingIgStatus(listView: View): View? {
        val parent = listView.parent as? ViewGroup ?: return null
        if (parent is ListView) return null
        for (i in 0 until parent.childCount) {
            val c = parent.getChildAt(i)
            if (c !== listView && c.visibility == View.VISIBLE &&
                c.javaClass.simpleName.contains("IGStatus", ignoreCase = true)
            ) {
                return c
            }
        }
        return null
    }

    private fun syncLargeTitleWithBottomNav(activity: Activity, titleView: TextView) {
        val navId = Utils.getID("bottom_nav", "id")
        val nav = if (navId > 0) activity.findViewById<ViewGroup>(navId) else null
        if (nav == null) return

        val updateText = {
            val activeLabel = findSelectedTabLabel(nav)
            if (!activeLabel.isNullOrBlank() && titleView.text?.toString() != activeLabel) {
                titleView.text = activeLabel
            }
        }
        updateText()

        if (styledViews.add(nav)) {
            nav.viewTreeObserver.addOnGlobalLayoutListener {
                runCatching { updateText() }
            }
        }
    }

    private fun findSelectedTabLabel(group: ViewGroup): String? {
        for (i in 0 until group.childCount) {
            val c = group.getChildAt(i)
            if (c.isSelected) {
                val label = extractFirstText(c) ?: c.contentDescription?.toString()
                if (!label.isNullOrBlank()) return label.trim()
            }
            if (c is ViewGroup) {
                val nested = findSelectedTabLabel(c)
                if (!nested.isNullOrBlank()) return nested
            }
        }
        return null
    }

    private fun extractFirstText(view: View): String? {
        if (view is TextView) {
            val t = view.text?.toString()?.trim()
            if (!t.isNullOrBlank() && !t.all { it.isDigit() }) return t
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = extractFirstText(view.getChildAt(i))
                if (!found.isNullOrBlank()) return found
            }
        }
        return null
    }

    private data class TuckedMenuEntry(
        val view: View,
        val menuItem: MenuItem?,
        val title: String,
        val icon: Drawable?,
    )

    private fun organizeIosActionMenu(
        activity: Activity,
        toolbar: ViewGroup,
        actionMenu: ViewGroup,
        palette: IosPalette,
        config: Config
    ) {
        for (i in 0 until actionMenu.childCount) {
            val item = actionMenu.getChildAt(i)
            val menuItem = extractMenuItem(item) ?: findMenuItemByActionView(toolbar, item)
            val isOverflow = isOverflowMenuChild(item, menuItem, i, actionMenu.childCount, config)
            if (isOverflow) {
                item.tag = "wp_ios27_overflow_proxy"
                item.visibility = View.VISIBLE
                item.alpha = 0f
                item.scaleX = 0.01f
                item.scaleY = 0.01f
                item.layoutParams?.let { lp ->
                    if (lp.width != 1) {
                        lp.width = 1
                        item.layoutParams = lp
                    }
                }
                continue
            }

            if (isKeepOnTopRightAction(item, menuItem, config)) {
                if (item.tag == "wp_ios27_tucked_item") {
                    item.tag = null
                    item.visibility = View.VISIBLE
                }
                if (item.visibility == View.VISIBLE) {
                    styleIosCircleAction(item, palette, isGreen = false)
                }
                continue
            }

            if (item.visibility == View.VISIBLE || item.tag == "wp_ios27_tucked_item") {
                item.tag = "wp_ios27_tucked_item"
                item.visibility = View.GONE
            }
        }
    }

    private fun isOverflowMenuChild(
        view: View,
        menuItem: MenuItem?,
        index: Int,
        count: Int,
        config: Config
    ): Boolean {
        val cls = view.javaClass.name
        if (cls.contains("Overflow", ignoreCase = true)) return true
        val desc = view.contentDescription?.toString().orEmpty().lowercase(Locale.ROOT)
        if (desc.contains("more option") || desc.contains("diğer") || desc.contains("seçenek") || desc.contains("overflow")) {
            return true
        }
        return menuItem == null && index == count - 1 && !isKeepOnTopRightAction(view, null, config)
    }

    private fun isSearchAction(view: View, menuItem: MenuItem?): Boolean {
        val searchId = Utils.getID("menuitem_search", "id")
        if (searchId > 0 && (view.id == searchId || menuItem?.itemId == searchId)) return true
        val entry = getEntryName(view).lowercase(Locale.ROOT)
        val desc = view.contentDescription?.toString().orEmpty().lowercase(Locale.ROOT)
        val title = menuItem?.title?.toString().orEmpty().lowercase(Locale.ROOT)
        val combined = "$entry $desc $title"
        return entry.contains("search") || desc == "ara" || title == "ara" ||
            combined.contains("search") || combined.contains("arama")
    }

    private fun isKeepOnTopRightAction(view: View, menuItem: MenuItem?, config: Config): Boolean {
        if (menuItem?.itemId == 0x57505154) {
            return !config.hideExtraHeaderIcons
        }
        val entry = getEntryName(view).lowercase(Locale.ROOT)
        val desc = view.contentDescription?.toString().orEmpty().lowercase(Locale.ROOT)
        val tooltip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            view.tooltipText?.toString().orEmpty().lowercase(Locale.ROOT)
        } else ""
        val title = menuItem?.title?.toString().orEmpty().lowercase(Locale.ROOT)
        val combined = "$entry $desc $tooltip $title"

        if (config.hideExtraHeaderIcons && (
                combined.contains("qr") || combined.contains("scan") ||
                combined.contains("barcode") || combined.contains("quick_tool") ||
                combined.contains("meta_ai") || combined.contains("meta ai")
            )
        ) {
            return false
        }

        if (isSearchAction(view, menuItem)) {
            return !config.dockSearchBar
        }

        val camId = Utils.getID("menuitem_camera", "id")
        if (camId > 0 && (view.id == camId || menuItem?.itemId == camId)) return true
        return combined.contains("camera") || combined.contains("kamera") ||
            combined.contains("caméra") || combined.contains("cámara")
    }

    private fun collectTuckedEntries(activity: Activity, toolbar: ViewGroup): List<TuckedMenuEntry> {
        val actionMenu = findActionMenuView(toolbar) ?: return emptyList()
        val out = mutableListOf<TuckedMenuEntry>()
        for (i in 0 until actionMenu.childCount) {
            val item = actionMenu.getChildAt(i)
            if (item.tag != "wp_ios27_tucked_item") continue
            val menuItem = extractMenuItem(item) ?: findMenuItemByActionView(toolbar, item)
            val title = extractMenuTitle(item, menuItem, out.size)
            val icon = extractMenuIcon(activity, item, menuItem)
            out.add(TuckedMenuEntry(item, menuItem, title, icon))
        }
        return out
    }

    private fun showIosMorePopup(
        activity: Activity,
        toolbar: ViewGroup,
        anchor: View,
        palette: IosPalette,
        config: Config
    ) {
        val entries = collectTuckedEntries(activity, toolbar)
        if (entries.isEmpty()) {
            openNativeOverflow(activity, toolbar)
            return
        }

        val isTr = Locale.getDefault().language.equals("tr", ignoreCase = true)
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = buildGlassDrawable(
                context = activity,
                topColor = palette.glassTop,
                bottomColor = palette.glassBottom,
                borderColor = palette.glassBorder,
                specularColor = palette.glassSpecular,
                radiusDp = 20f,
                topOnly = false
            )
            clipToOutline = true
            elevation = dp(activity, 14f).toFloat()
            setPadding(0, dp(activity, 6f), 0, dp(activity, 6f))
        }

        val popup = PopupWindow(
            container,
            dp(activity, 232f),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(activity, 14f).toFloat()
        }

        fun addRow(label: String, iconDrawable: Drawable?, onTap: () -> Unit) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(activity, 16f), dp(activity, 12f), dp(activity, 16f), dp(activity, 12f))
                background = RippleDrawable(
                    ColorStateList.valueOf(palette.ripple),
                    ColorDrawable(Color.TRANSPARENT),
                    ColorDrawable(Color.WHITE)
                )
                setOnClickListener {
                    popup.dismiss()
                    anchor.post { onTap() }
                }
            }
            val tv = TextView(activity).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTextColor(palette.textPrimary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                if (config.iosTypography) {
                    ensureSfProFonts()
                    sfMedium?.let { typeface = it }
                }
            }
            val tvLp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            row.addView(tv, tvLp)

            if (iconDrawable != null) {
                val iv = ImageView(activity).apply {
                    setImageDrawable(iconDrawable)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    imageTintList = ColorStateList.valueOf(palette.textPrimary)
                }
                val iconSz = dp(activity, 20f)
                val ivLp = LinearLayout.LayoutParams(iconSz, iconSz).apply {
                    marginStart = dp(activity, 12f)
                }
                row.addView(iv, ivLp)
            }
            container.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }

        fun addDivider(thick: Boolean) {
            val v = View(activity).apply {
                setBackgroundColor(if (thick) ColorUtils.setAlphaComponent(palette.divider, 48) else palette.divider)
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (thick) dp(activity, 6f) else 1
            )
            container.addView(v, lp)
        }

        entries.forEachIndexed { idx, entry ->
            addRow(entry.title, entry.icon) {
                triggerMenuEntry(activity, toolbar, entry)
            }
            if (idx < entries.lastIndex) {
                addDivider(thick = false)
            }
        }

        addDivider(thick = true)
        addRow(
            label = if (isTr) "Diğer Seçenekler" else "More Options",
            iconDrawable = IosDotsDrawable(palette.textPrimary)
        ) {
            openNativeOverflow(activity, toolbar)
        }

        container.alpha = 0f
        container.scaleX = 0.92f
        container.scaleY = 0.92f
        container.pivotX = 0f
        container.pivotY = 0f
        popup.showAsDropDown(anchor, 0, dp(activity, 8f), Gravity.START)
        container.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(150L)
            .start()
    }

    private fun triggerMenuEntry(activity: Activity, toolbar: ViewGroup, entry: TuckedMenuEntry) {
        val clicked = runCatching {
            val v = entry.view
            if (v.hasOnClickListeners()) {
                v.performClick()
            } else if (v is ViewGroup) {
                var hit = false
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i)
                    if (c.hasOnClickListeners()) {
                        hit = c.performClick()
                        if (hit) break
                    }
                }
                if (!hit) v.performClick() else true
            } else {
                v.performClick()
            }
        }.getOrDefault(false)

        if (!clicked && entry.menuItem != null) {
            runCatching {
                val menu = getToolbarMenu(toolbar)
                if (menu != null) {
                    menu.performIdentifierAction(entry.menuItem.itemId, 0)
                } else {
                    activity.onOptionsItemSelected(entry.menuItem)
                }
            }
        }
    }

    private fun openNativeOverflow(activity: Activity, toolbar: ViewGroup) {
        val actionMenu = findActionMenuView(toolbar)
        if (actionMenu != null) {
            for (i in actionMenu.childCount - 1 downTo 0) {
                val c = actionMenu.getChildAt(i)
                if (c.tag == "wp_ios27_overflow_proxy" || c.javaClass.name.contains("Overflow", ignoreCase = true)) {
                    if (runCatching { c.performClick() }.getOrDefault(false)) return
                }
            }
        }
        val opened = runCatching {
            toolbar.javaClass.getMethod("showOverflowMenu").invoke(toolbar) as? Boolean == true
        }.getOrDefault(false)
        if (!opened) {
            runCatching { activity.openOptionsMenu() }
        }
    }

    private fun getToolbarMenu(toolbar: ViewGroup): Menu? {
        var cls: Class<*>? = toolbar.javaClass
        while (cls != null && cls != ViewGroup::class.java && cls != Any::class.java) {
            for (m in cls.declaredMethods) {
                if (m.parameterTypes.isEmpty() && Menu::class.java.isAssignableFrom(m.returnType)) {
                    val res = runCatching {
                        m.isAccessible = true
                        m.invoke(toolbar) as? Menu
                    }.getOrNull()
                    if (res != null) return res
                }
            }
            cls = cls.superclass
        }
        return null
    }

    private fun extractMenuItem(view: View): MenuItem? {
        var cls: Class<*>? = view.javaClass
        while (cls != null && cls != View::class.java && cls != Any::class.java) {
            for (m in cls.declaredMethods) {
                if (m.parameterTypes.isEmpty() && MenuItem::class.java.isAssignableFrom(m.returnType)) {
                    val res = runCatching {
                        m.isAccessible = true
                        m.invoke(view) as? MenuItem
                    }.getOrNull()
                    if (res != null) return res
                }
            }
            cls = cls.superclass
        }
        return null
    }

    private fun findMenuItemByActionView(toolbar: ViewGroup, view: View): MenuItem? {
        val menu = getToolbarMenu(toolbar) ?: return null
        for (i in 0 until menu.size()) {
            val mi = menu.getItem(i)
            if (mi.actionView === view) return mi
        }
        return null
    }

    private fun extractMenuTitle(view: View, menuItem: MenuItem?, index: Int): String {
        val candidates = listOfNotNull(
            menuItem?.title?.toString()?.trim(),
            view.contentDescription?.toString()?.trim(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) view.tooltipText?.toString()?.trim() else null,
            extractFirstText(view),
        )
        candidates.firstOrNull { it.isNotBlank() }?.let { return it }
        val entry = getEntryName(view).replace('_', ' ').trim()
        if (entry.isNotBlank()) return entry.replaceFirstChar { it.uppercase() }
        return if (Locale.getDefault().language.equals("tr", ignoreCase = true)) {
            "Hızlı Araç ${index + 1}"
        } else {
            "Quick Tool ${index + 1}"
        }
    }

    private fun extractMenuIcon(activity: Activity, view: View, menuItem: MenuItem?): Drawable? {
        val raw = menuItem?.icon ?: findDrawableInView(view) ?: return null
        return runCatching { raw.constantState?.newDrawable(activity.resources)?.mutate() }.getOrNull() ?: raw
    }

    private fun findDrawableInView(view: View): Drawable? {
        if (view is ImageView && view.drawable != null) return view.drawable
        if (view is TextView) {
            view.compoundDrawablesRelative.firstOrNull { it != null }?.let { return it }
            view.compoundDrawables.firstOrNull { it != null }?.let { return it }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findDrawableInView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun findActionMenuView(toolbar: ViewGroup): ViewGroup? {
        for (i in 0 until toolbar.childCount) {
            val c = toolbar.getChildAt(i)
            if (c is ViewGroup && c.javaClass.simpleName.contains("ActionMenuView", ignoreCase = true)) {
                return c
            }
        }
        return null
    }

    private fun findHomeFab(activity: Activity): View? {
        val fabId = Utils.getID("fab", "id")
        if (fabId > 0) {
            activity.findViewById<View>(fabId)?.let { return it }
        }
        return null
    }

    private fun createToolbarLayoutParams(toolbar: ViewGroup, w: Int, h: Int, gravity: Int): ViewGroup.LayoutParams {
        val lp = runCatching {
            var cls: Class<*>? = toolbar.javaClass
            var m: java.lang.reflect.Method? = null
            while (cls != null && m == null) {
                m = runCatching { cls.getDeclaredMethod("generateDefaultLayoutParams") }.getOrNull()
                cls = cls.superclass
            }
            m?.apply { isAccessible = true }?.invoke(toolbar) as? ViewGroup.LayoutParams
        }.getOrNull() ?: ViewGroup.MarginLayoutParams(w, h)

        lp.width = w
        lp.height = h
        var lpCls: Class<*>? = lp.javaClass
        while (lpCls != null) {
            val field = runCatching { lpCls.getDeclaredField("gravity") }.getOrNull()
            if (field != null) {
                runCatching {
                    field.isAccessible = true
                    field.setInt(lp, gravity)
                }
                break
            }
            lpCls = lpCls.superclass
        }
        return lp
    }

    private fun styleIosCircleAction(view: View, palette: IosPalette, isGreen: Boolean) {
        val sz = dp(view.context, 34f)
        view.background = makeCircleGlassDrawable(view.context, palette, isGreen)
        view.clipToOutline = true
        view.minimumWidth = sz
        view.minimumHeight = sz
        view.setPadding(dp(view.context, 6f), dp(view.context, 6f), dp(view.context, 6f), dp(view.context, 6f))
        (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let { mlp ->
            mlp.width = sz
            mlp.height = sz
            mlp.marginStart = dp(view.context, 4f)
            mlp.marginEnd = dp(view.context, 4f)
            view.layoutParams = mlp
        }
    }

    private fun makeCircleGlassDrawable(context: Context, palette: IosPalette, isGreen: Boolean): Drawable {
        val fill = when {
            isGreen -> palette.accentGreen
            palette.dark -> 0xFF1C1C1E.toInt()
            else -> 0xFFF0F0F5.toInt()
        }
        val stroke = when {
            isGreen -> 0x44FFFFFF
            palette.dark -> 0x26FFFFFF
            else -> 0x14000000
        }
        val shape = GradientDrawable().apply {
            this.shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke(1, stroke)
        }
        return RippleDrawable(ColorStateList.valueOf(palette.ripple), shape, null)
    }

    private fun walkAndStyle(
        view: View,
        activity: Activity,
        config: Config,
        palette: IosPalette,
        depth: Int
    ) {
        if (depth > 15) return
        val tag = view.tag?.toString().orEmpty()
        if (tag.startsWith("wp_chat_floating") || tag.startsWith("wp_ios27_")) return
        val entry = getEntryName(view)
        if (entry == "bottom_nav") return

        val isConv = isConversationActivity(activity)
        val isHome = isHomeActivity(activity)
        val isInfo = isContactOrGroupInfoActivity(activity)
        val isSettings = isSettingsLikeActivity(activity)

        // 1) Hairline iOS dividers
        if (!isConv && isLikelyDivider(view, entry)) {
            view.setBackgroundColor(palette.divider)
            view.alpha = 1f
            return
        }

        // 2) Top bar background (preserve translucent Home header when enabled)
        if (config.largeHeaderAndSearch && !isConv && isTopBarContainer(view, entry)) {
            view.elevation = 0f
            view.stateListAnimator = null
            if (!(isHome && config.translucentHomeHeader)) {
                view.setBackgroundColor(
                    if (isInfo || isSettings) {
                        if (palette.dark) palette.canvas else palette.surface
                    } else {
                        palette.canvas
                    }
                )
            }
        }

        // Skip IGStatus container completely so horizontal status avatars are never shifted or clipped
        if (isInsideIgStatus(view)) return

        // 3) Search pill (hide redundant top search when dock search bar is active)
        if (config.largeHeaderAndSearch && !isConv) {
            if (entry in SEARCH_WRAPPER_NAMES) {
                view.setBackgroundColor(Color.TRANSPARENT)
                view.elevation = 0f
                if (isHome && config.dockSearchBar && !isHomeSearchActive(activity)) {
                    view.visibility = View.GONE
                }
            } else if (isHomeSearchBarView(entry)) {
                if (isHome && config.dockSearchBar && !isHomeSearchActive(activity)) {
                    view.visibility = View.GONE
                } else {
                    styleIosSearchPill(view, palette)
                }
            }
        }

        // 4) Main lists background + clean scroll-under header & dock-search padding on Home
        if (!isConv && (view is ListView || isRecyclerView(view))) {
            val isMainHomeList = isHome && isMainVerticalHomeList(view, activity)
            if (!isHome || isMainHomeList) {
                val bg = if (isInfo || isSettings) {
                    if (palette.dark) palette.canvas else palette.surface
                } else {
                    palette.canvas
                }
                view.setBackgroundColor(bg)
            }
            if (isMainHomeList && view is ViewGroup) {
                val sibIg = findSiblingIgStatus(view)
                val baseTop = listBasePadTop.getOrPut(view) { view.paddingTop }
                val baseBot = listBasePadBottom.getOrPut(view) { view.paddingBottom }
                val extraBot = if (config.largeHeaderAndSearch && config.dockSearchBar) dp(activity, 54f) else 0

                val targetTop = if (sibIg != null) {
                    // IGStatusView ustte ayri kardes; ust boslugu ona verip listeyi sifir boslukla altina yasla
                    val toolbarId = Utils.getID("toolbar", "id")
                    val tb = if (toolbarId > 0) activity.findViewById<ViewGroup>(toolbarId) else null
                    if (tb != null) {
                        syncIgStatusesBelowHeader(activity, findHomeHeaderRoot(tb), config)
                    }
                    baseTop
                } else if (config.largeHeaderAndSearch && config.translucentHomeHeader) {
                    val headerBottomY = getHomeHeaderBottomInWindow(activity)
                    val vLoc = IntArray(2)
                    view.getLocationInWindow(vLoc)
                    val overlap = if (headerBottomY > 0) {
                        (headerBottomY - vLoc[1]).coerceAtLeast(0)
                    } else {
                        val tv = activity.findViewById<ViewGroup>(android.R.id.content)
                            ?.findViewWithTag<View>("wp_ios27_large_title")
                        (tv?.height ?: 0).takeIf { it > 0 } ?: dp(activity, 42f)
                    }
                    maxOf(baseTop, overlap)
                } else {
                    baseTop
                }

                val targetBot = baseBot + extraBot
                view.clipToPadding = false
                if (view.paddingTop != targetTop || view.paddingBottom != targetBot) {
                    view.setPadding(view.paddingLeft, targetTop, view.paddingRight, targetBot)
                }
            }
            if (view is ListView) {
                val div = ColorDrawable(palette.divider)
                view.divider = if (isHome) InsetDrawable(div, dp(view.context, 76f), 0, 0, 0) else div
                view.dividerHeight = 1
            }
        }

        // 5) Contact / Group Info Liquid Glass action tiles & iOS InsetGrouped cards
        if (config.contactGlassCards && (isInfo || isSettings)) {
            if (entry in INFO_ACTION_TILE_NAMES) {
                applyGlassPill(view, palette, 18f)
            } else if (view is ScrollView && view.childCount > 0) {
                val child = view.getChildAt(0)
                if (child is LinearLayout && child.orientation == LinearLayout.VERTICAL) {
                    styleIosGroupedColumn(child, palette)
                }
            }
        }

        // 6) Scroll-to-bottom / non-home FABs
        if (config.glassFabs && isFabOrScrollDown(view, entry, isConv)) {
            if (!(isHome && config.largeHeaderAndSearch && entry == "fab")) {
                styleGlassFab(view, palette, isConv)
            }
        }

        // 7) Enforce SF Pro on already-inflated TextViews
        if (config.iosTypography && view is TextView) {
            resolveSfForTypeface(view.typeface)?.let { sf ->
                view.typeface = sf
            }
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                walkAndStyle(view.getChildAt(i), activity, config, palette, depth + 1)
            }
        }
    }

    private fun onViewAttached(view: View, config: Config) {
        val tag = view.tag?.toString().orEmpty()
        if (tag.startsWith("wp_chat_floating") || tag.startsWith("wp_ios27_")) return
        val activity = activityOf(view.context)
        if (isExcludedActivity(activity)) return

        val entry = getEntryName(view)
        if (entry == "bottom_nav") return
        val isConv = isConversationActivity(activity)
        val isHome = isHomeActivity(activity)
        val palette by lazy { resolvePalette(view.context, config) }

        if (config.iosTypography && view is TextView) {
            resolveSfForTypeface(view.typeface)?.let { sf ->
                view.typeface = sf
            }
        }

        if (config.glassOverlays && isGlassOverlay(view, entry)) {
            val isReaction = entry.contains("reaction", ignoreCase = true)
            val topOnly = entry.contains("bottom_sheet", ignoreCase = true) ||
                entry.contains("attach", ignoreCase = true)
            val radius = when {
                isReaction -> 32f
                topOnly -> 30f
                else -> 26f
            }
            view.post {
                runCatching {
                    applyGlassSheet(view, palette, radius, topOnly)
                    tryApplyWindowBlur(view)
                }
            }
            return
        }

        if (config.glassFabs && isFabOrScrollDown(view, entry, isConv)) {
            if (!(isHome && config.largeHeaderAndSearch && entry == "fab")) {
                view.post { runCatching { styleGlassFab(view, palette, isConv) } }
            }
            return
        }

        if (config.largeHeaderAndSearch && !isConv && entry in SEARCH_PILL_NAMES) {
            view.post {
                runCatching {
                    if (isHome && config.dockSearchBar && activity != null && !isHomeSearchActive(activity)) {
                        view.visibility = View.GONE
                    } else {
                        styleIosSearchPill(view, palette)
                    }
                }
            }
            return
        }
    }

    private fun styleIosSearchPill(view: View, palette: IosPalette) {
        val fill = if (palette.dark) 0xFF1C1C1E.toInt() else 0xFFEFEFF4.toInt()
        val stroke = if (palette.dark) 0x1EFFFFFF else 0x12000000
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(view.context, 20f).toFloat()
            setColor(fill)
            setStroke(1, stroke)
        }
        view.background = bg
        view.elevation = 0f
        view.clipToOutline = true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val c = view.getChildAt(i)
                if (c !is EditText) c.background = null
            }
        }
    }

    private fun styleGlassFab(view: View, palette: IosPalette, isConv: Boolean) {
        val isScrollBtn = getEntryName(view).contains("scroll", ignoreCase = true) || isConv
        val topCol = if (isScrollBtn) palette.glassTop else palette.accentGreen
        val botCol = if (isScrollBtn) palette.glassBottom else ColorUtils.blendARGB(palette.accentGreen, Color.BLACK, 0.12f)
        val borderCol = if (isScrollBtn) palette.glassBorder else 0x55FFFFFF
        val glass = buildGlassDrawable(
            context = view.context,
            topColor = topCol,
            bottomColor = botCol,
            borderColor = borderCol,
            specularColor = 0x3DFFFFFF,
            radiusDp = 28f,
            topOnly = false
        )
        view.backgroundTintList = null
        view.background = RippleDrawable(ColorStateList.valueOf(palette.ripple), glass, null)
        view.elevation = dp(view.context, 6f).toFloat()
        view.clipToOutline = true
        if (view is ImageView) {
            view.imageTintList = ColorStateList.valueOf(
                if (isScrollBtn) palette.textPrimary else Color.WHITE
            )
        }
    }

    private fun applyGlassPill(view: View, palette: IosPalette, radiusDp: Float) {
        if (!styledViews.add(view)) return
        val bg = buildGlassDrawable(
            context = view.context,
            topColor = palette.glassTop,
            bottomColor = palette.glassBottom,
            borderColor = palette.glassBorder,
            specularColor = palette.glassSpecular,
            radiusDp = radiusDp,
            topOnly = false
        )
        view.background = RippleDrawable(ColorStateList.valueOf(palette.ripple), bg, null)
        view.clipToOutline = true
        view.elevation = dp(view.context, 3f).toFloat()
    }

    private fun applyGlassSheet(view: View, palette: IosPalette, radiusDp: Float, topOnly: Boolean) {
        val bg = buildGlassDrawable(
            context = view.context,
            topColor = palette.glassTop,
            bottomColor = palette.glassBottom,
            borderColor = palette.glassBorder,
            specularColor = palette.glassSpecular,
            radiusDp = radiusDp,
            topOnly = topOnly
        )
        view.background = bg
        view.clipToOutline = true
        view.elevation = dp(view.context, 12f).toFloat()
    }

    private fun tryApplyWindowBlur(view: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val root = view.rootView ?: return
        val lp = root.layoutParams as? WindowManager.LayoutParams ?: return
        val wm = view.context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        if (lp.type >= WindowManager.LayoutParams.FIRST_SUB_WINDOW ||
            (lp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0
        ) {
            runCatching {
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                lp.blurBehindRadius = dp(view.context, 24f)
                lp.dimAmount = 0.22f
                wm.updateViewLayout(root, lp)
            }
        }
    }

    private fun styleIosGroupedColumn(column: LinearLayout, palette: IosPalette) {
        val cardColor = if (palette.dark) palette.surface else 0xFFFFFFFF.toInt()
        val stroke = if (palette.dark) 0x1FFFFFFF else 0x12000000
        val padH = dp(column.context, 14f)
        if (styledViews.add(column)) {
            column.setPadding(
                column.paddingLeft.coerceAtLeast(padH),
                column.paddingTop,
                column.paddingRight.coerceAtLeast(padH),
                column.paddingBottom
            )
        }
        for (i in 0 until column.childCount) {
            val child = column.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            if (child is ViewGroup && child.childCount > 0 && styledViews.add(child)) {
                val bg = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(column.context, 18f).toFloat()
                    setColor(cardColor)
                    setStroke(1, stroke)
                }
                child.background = bg
                child.clipToOutline = true
                (child.layoutParams as? ViewGroup.MarginLayoutParams)?.let { mlp ->
                    if (mlp.bottomMargin < dp(column.context, 10f)) {
                        mlp.bottomMargin = dp(column.context, 10f)
                        child.layoutParams = mlp
                    }
                }
            }
        }
    }

    private fun buildGlassDrawable(
        context: Context,
        topColor: Int,
        bottomColor: Int,
        borderColor: Int,
        specularColor: Int,
        radiusDp: Float,
        topOnly: Boolean
    ): Drawable {
        val r = dp(context, radiusDp).toFloat()
        val radii = if (topOnly) {
            floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        } else {
            floatArrayOf(r, r, r, r, r, r, r, r)
        }
        val base = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(topColor, bottomColor)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = radii
            setStroke(dp(context, 1f).coerceAtLeast(1), borderColor)
        }
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(specularColor, Color.TRANSPARENT)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = radii
        }
        val inset = InsetDrawable(sheen, dp(context, 1f), dp(context, 1f), dp(context, 1f), dp(context, 14f))
        return LayerDrawable(arrayOf(base, inset))
    }

    private class IosDotsDrawable(color: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        override fun draw(canvas: Canvas) {
            val cx = bounds.exactCenterX()
            val cy = bounds.exactCenterY()
            val r = (bounds.width() * 0.065f).coerceAtLeast(2.5f)
            val gap = r * 3.1f
            canvas.drawCircle(cx - gap, cy, r, paint)
            canvas.drawCircle(cx, cy, r, paint)
            canvas.drawCircle(cx + gap, cy, r, paint)
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class IosPlusDrawable(color: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        override fun draw(canvas: Canvas) {
            val cx = bounds.exactCenterX()
            val cy = bounds.exactCenterY()
            val arm = bounds.width() * 0.21f
            paint.strokeWidth = (bounds.width() * 0.075f).coerceAtLeast(3.5f)
            canvas.drawLine(cx - arm, cy, cx + arm, cy, paint)
            canvas.drawLine(cx, cy - arm, cx, cy + arm, paint)
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class IosSearchDrawable(color: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            paint.strokeWidth = (w * 0.11f).coerceAtLeast(2.4f)
            val r = w * 0.29f
            val cx = bounds.left + w * 0.42f
            val cy = bounds.top + h * 0.42f
            canvas.drawCircle(cx, cy, r, paint)
            val offset = r * 0.72f
            canvas.drawLine(
                cx + offset, cy + offset,
                bounds.left + w * 0.86f, bounds.top + h * 0.86f,
                paint
            )
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun isGlassOverlay(view: View, entry: String): Boolean {
        if (entry in GLASS_OVERLAY_NAMES) return true
        val lower = entry.lowercase(Locale.ROOT)
        if (lower == "reaction_tray" ||
            lower == "reactions_tray_layout" ||
            lower == "reaction_bar" ||
            lower.contains("design_bottom_sheet") ||
            lower.contains("attach_popup") ||
            lower.contains("menu_popup")
        ) return true
        val cls = view.javaClass.name
        return cls.contains("DropDownListView") || cls.contains("MenuPopup")
    }

    private fun isFabOrScrollDown(view: View, entry: String, isConv: Boolean): Boolean {
        if (view.tag?.toString()?.startsWith("wp_chat_floating") == true) return false
        if (entry == "fab" || entry == "fab_second" || entry == "fab_aux" ||
            entry == "floating_action_button" || entry == "scroll_bottom" ||
            entry == "scroll_to_bottom"
        ) return true
        if (isConv && view is ImageButton && entry.contains("scroll", ignoreCase = true)) return true
        return view.javaClass.name.contains("FloatingActionButton")
    }

    private fun isTopBarContainer(view: View, entry: String): Boolean {
        if (entry in TOP_BAR_NAMES) return true
        val cls = view.javaClass.name
        return cls.endsWith(".Toolbar") || cls.contains("AppBarLayout")
    }

    private fun isLikelyDivider(view: View, entry: String): Boolean {
        val lower = entry.lowercase(Locale.ROOT)
        if (lower.contains("divider") || lower.contains("separator") || lower.contains("hairline")) {
            return view !is ViewGroup || view.childCount == 0
        }
        val h = if (view.height > 0) view.height else (view.layoutParams?.height ?: 0)
        val w = if (view.width > 0) view.width else (view.layoutParams?.width ?: 0)
        val wide = w == ViewGroup.LayoutParams.MATCH_PARENT || w > dp(view.context, 100f)
        return view !is ViewGroup && view !is TextView && view !is ImageView && h in 1..3 && wide
    }

    private fun isRecyclerView(view: View): Boolean {
        var cls: Class<*>? = view.javaClass
        while (cls != null && cls != ViewGroup::class.java && cls != View::class.java && cls != Any::class.java) {
            if (cls.name.contains("RecyclerView")) return true
            cls = cls.superclass
        }
        return false
    }

    private fun isInsideIgStatus(view: View): Boolean {
        var cur: View? = view
        var depth = 0
        while (cur != null && depth < 4) {
            if (cur.javaClass.simpleName.contains("IGStatus", ignoreCase = true)) return true
            cur = cur.parent as? View
            depth++
        }
        return false
    }

    private fun isHomeSearchBarView(entry: String): Boolean {
        if (entry.isEmpty()) return false
        if (entry in SEARCH_PILL_NAMES) return true
        val lower = entry.lowercase(Locale.ROOT)
        if (lower == "search_src_text" || lower == "search_view" ||
            lower == "toolbar_search" || lower == "search_et"
        ) return false
        return lower.contains("search_bar") || lower.contains("search_pill") ||
            lower.contains("search_holder") || lower.contains("meta_ai_search") ||
            lower.contains("ask_meta_ai")
    }

    private fun isMainVerticalHomeList(view: View, activity: Activity): Boolean {
        if (isInsideIgStatus(view)) return false
        if (view is ListView || view.id == android.R.id.list) return true
        val lower = getEntryName(view).lowercase(Locale.ROOT)
        if (lower.contains("status") || lower.contains("filter") ||
            lower.contains("chip") || lower.contains("story") ||
            lower.contains("pill") || lower.contains("tab")
        ) return false
        if (view.height in 1 until dp(activity, 200f)) return false
        val horizontalOnly = runCatching {
            val lm = view.javaClass.getMethod("getLayoutManager").invoke(view) ?: return@runCatching false
            val canV = lm.javaClass.getMethod("canScrollVertically").invoke(lm) as? Boolean ?: true
            val canH = lm.javaClass.getMethod("canScrollHorizontally").invoke(lm) as? Boolean ?: false
            canH && !canV
        }.getOrDefault(false)
        return !horizontalOnly
    }

    private fun isHomeActivity(activity: Activity?): Boolean =
        activity?.javaClass?.simpleName?.contains("HomeActivity", ignoreCase = true) == true

    private fun isConversationActivity(activity: Activity?): Boolean =
        activity?.javaClass?.simpleName?.equals("Conversation", ignoreCase = true) == true

    private fun isContactOrGroupInfoActivity(activity: Activity?): Boolean {
        val n = activity?.javaClass?.simpleName ?: return false
        return n.contains("ContactInfo", ignoreCase = true) ||
            n.contains("GroupChatInfo", ignoreCase = true) ||
            n.contains("ChatInfo", ignoreCase = true)
    }

    private fun isSettingsLikeActivity(activity: Activity?): Boolean {
        val n = activity?.javaClass?.simpleName ?: return false
        return n.contains("Settings", ignoreCase = true) ||
            n.contains("Account", ignoreCase = true) ||
            n.contains("Privacy", ignoreCase = true)
    }

    private fun isExcludedActivity(activity: Activity?): Boolean {
        val n = activity?.javaClass?.simpleName ?: return true
        return n.contains("Camera", ignoreCase = true) ||
            n.contains("MediaView", ignoreCase = true) ||
            n.contains("StatusPlayback", ignoreCase = true) ||
            n.contains("Voip", ignoreCase = true) ||
            n.contains("Call", ignoreCase = true) ||
            n.contains("Gallery", ignoreCase = true)
    }

    private fun activityOf(context: Context): Activity? {
        var cur = context
        var depth = 0
        while (cur is ContextWrapper && depth < 8) {
            if (cur is Activity) return cur
            cur = cur.baseContext
            depth++
        }
        return cur as? Activity
    }

    private fun getEntryName(view: View): String {
        val id = view.id
        if (id == View.NO_ID || id <= 0) return ""
        return idNameCache.computeIfAbsent(id) {
            runCatching { view.resources.getResourceEntryName(id) }.getOrDefault("")
        }
    }

    private fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private val TOP_BAR_NAMES = setOf(
            "toolbar", "header", "app_bar", "appbar", "title_bar", "action_bar",
            "toolbar_holder", "toolbar_container", "header_placeholder"
        )
        private val SEARCH_WRAPPER_NAMES = setOf(
            "search_holder", "search_bar_container", "my_search_bar_container"
        )
        private val SEARCH_PILL_NAMES = setOf(
            "search_bar", "search_bar_inner", "my_search_bar", "search_pill"
        )
        private val GLASS_OVERLAY_NAMES = setOf(
            "reactions_tray_layout", "reaction_tray", "popup_window", "attach_sheet_container"
        )
        private val INFO_ACTION_TILE_NAMES = setOf(
            "action_call", "action_videocall", "action_search", "action_message",
            "action_pay", "action_share", "contact_info_action_btn"
        )
    }
}
