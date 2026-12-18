package com.wmods.wppenhacer.xposed.features.customization

import android.app.Activity
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.AbsListView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.annotation.RequiresApi
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.tanh

class LiquidGlassChat(loader: ClassLoader, preferences: SharedPreferences) :
    Feature(loader, preferences) {

    private data class ElasticConfig(
        val stretchScale: Float,
        val bounceScale: Float,
        val jellyScale: Float,
        val tiltScale: Float,
        val holdDelayMs: Long,
        val hapticEnabled: Boolean,
    )

    private class ChatGlassHolder {
        val drawables = mutableListOf<LiquidIslandDrawable>()
        var elasticAttached = false
        var listListenerAttached = false
        var sendWatcherAttached = false
        var topFloated = false
        var topOffsetWatcherAttached = false
        var bottomFloated = false
        var scrollBottomWatcherAttached = false
        var cleanupAttached = false
        var contentRef: java.lang.ref.WeakReference<View>? = null
        var listRef: java.lang.ref.WeakReference<View>? = null
        var topLcaRef: java.lang.ref.WeakReference<View>? = null
        var globalLayoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
        var topGlobalLayoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null
        var listScrollListener: ViewTreeObserver.OnScrollChangedListener? = null
        var elasticScrollListener: ViewTreeObserver.OnScrollChangedListener? = null
        val origScrollBottomMargins = WeakHashMap<View, Int>()

        fun cleanup() {
            for (d in drawables) {
                d.detach()
                d.release()
            }
            drawables.clear()
            globalLayoutListener?.let { gl ->
                contentRef?.get()?.viewTreeObserver?.let { vto ->
                    if (vto.isAlive) vto.removeOnGlobalLayoutListener(gl)
                }
            }
            topGlobalLayoutListener?.let { tgl ->
                topLcaRef?.get()?.viewTreeObserver?.let { vto ->
                    if (vto.isAlive) vto.removeOnGlobalLayoutListener(tgl)
                }
            }
            listScrollListener?.let { sl ->
                listRef?.get()?.viewTreeObserver?.let { vto ->
                    if (vto.isAlive) vto.removeOnScrollChangedListener(sl)
                }
            }
            elasticScrollListener?.let { esl ->
                listRef?.get()?.viewTreeObserver?.let { vto ->
                    if (vto.isAlive) vto.removeOnScrollChangedListener(esl)
                }
            }
            globalLayoutListener = null
            topGlobalLayoutListener = null
            listScrollListener = null
            elasticScrollListener = null
            contentRef = null
            listRef = null
            topLcaRef = null
            elasticAttached = false
            listListenerAttached = false
            sendWatcherAttached = false
            topOffsetWatcherAttached = false
            scrollBottomWatcherAttached = false
            cleanupAttached = false
        }
    }

    private val holders = WeakHashMap<Activity, ChatGlassHolder>()
    private val elasticViews = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun getPluginName(): String = "LiquidGlassChat"

    override fun doHook() {
        val enableGlass = xprefs.getBoolean("liquid_glass_chat", false) ||
            (ThemeCoordinator.isIos27(xprefs) && xprefs.getBoolean("ios27_glass_chat", true))
        val enableElastic = xprefs.getBoolean("elastic_message_press", false)
        if (!enableGlass && !enableElastic) return

        WppCore.addListenerActivity { activity, state ->
            if (activity.javaClass.simpleName != "Conversation") return@addListenerActivity
            if (state == WppCore.ActivityChangeState.ChangeType.STARTED ||
                state == WppCore.ActivityChangeState.ChangeType.RESUMED
            ) {
                activity.runOnUiThread {
                    val decor = activity.window?.decorView ?: return@runOnUiThread
                    val applyPass = {
                        runCatching {
                            if (enableGlass) applyLiquidGlassChat(activity)
                            if (enableElastic) attachElasticMessages(activity)
                        }
                    }
                    decor.post { applyPass() }
                    decor.postDelayed({ applyPass() }, 240L)
                    decor.postDelayed({ applyPass() }, 620L)
                }
            }
        }
    }

    private fun readElasticConfig(): ElasticConfig {
        val stretch = runCatching { xprefs.getInt("elastic_stretch_amount", 120) }.getOrDefault(120)
            .coerceIn(30, 200) / 100f
        val bounce = runCatching { xprefs.getInt("elastic_bounce_amount", 125) }.getOrDefault(125)
            .coerceIn(0, 200) / 100f
        val jelly = runCatching { xprefs.getInt("elastic_jelly_amount", 120) }.getOrDefault(120)
            .coerceIn(0, 200) / 100f
        val tilt = runCatching { xprefs.getInt("elastic_tilt_amount", 100) }.getOrDefault(100)
            .coerceIn(0, 200) / 100f
        val delay = runCatching { xprefs.getInt("elastic_hold_delay", 95) }.getOrDefault(95)
            .coerceIn(40, 250).toLong()
        val haptic = runCatching { xprefs.getBoolean("elastic_haptic", true) }.getOrDefault(true)
        return ElasticConfig(stretch, bounce, jelly, tilt, delay, haptic)
    }

    private fun isDark(activity: Activity): Boolean =
        (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun dp(activity: Activity, v: Float): Int =
        (v * activity.resources.displayMetrics.density).toInt()

    private fun dpf(activity: Activity, v: Float): Float =
        v * activity.resources.displayMetrics.density

    private fun findByName(activity: Activity, name: String): View? {
        val id = activity.resources.getIdentifier(name, "id", activity.packageName)
        return if (id != 0) activity.findViewById(id) else null
    }

    private fun holderOf(activity: Activity): ChatGlassHolder =
        holders.getOrPut(activity) { ChatGlassHolder() }

    private fun ancestorsOf(v: View): List<View> {
        val out = mutableListOf<View>()
        var cur: View? = v
        while (cur != null) {
            out.add(cur)
            cur = cur.parent as? View
        }
        return out
    }

    private fun findLca(a: View, b: View): ViewGroup? {
        val setA = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
        for (v in ancestorsOf(a)) setA.add(v)
        for (v in ancestorsOf(b)) {
            if (v in setA && v is ViewGroup) return v
        }
        return null
    }

    private fun directChildUnder(parent: ViewGroup, descendant: View): View? {
        var cur: View? = descendant
        while (cur != null && cur.parent !== parent) {
            cur = cur.parent as? View
        }
        return cur
    }

    private fun ensureTransparent(v: View): Boolean {
        val bg = v.background
        if (bg is LiquidIslandDrawable || bg is StaticFrostedPillDrawable) return false
        var changed = false
        if (bg != null && !(bg is android.graphics.drawable.ColorDrawable && bg.color == Color.TRANSPARENT)) {
            v.setBackgroundColor(Color.TRANSPARENT)
            changed = true
        }
        if (v.backgroundTintList != null) {
            v.backgroundTintList = null
            changed = true
        }
        if (v.elevation != 0f) {
            v.elevation = 0f
            changed = true
        }
        return changed
    }

    private fun clearChainTransparent(from: View, upToInclusive: View): Boolean {
        var changed = false
        var cur: View? = from
        while (cur != null) {
            if (ensureTransparent(cur)) changed = true
            if (cur is ViewGroup) {
                if (cur.clipChildren) cur.clipChildren = false
                if (cur.clipToPadding) cur.clipToPadding = false
            }
            if (cur === upToInclusive) break
            cur = cur.parent as? View
        }
        return changed
    }

    private fun floatListBehindTop(listBranch: View, topH: Int): Boolean {
        if (topH <= 0) return false
        var changed = false
        if (listBranch is ViewGroup) {
            listBranch.clipChildren = false
            listBranch.clipToPadding = false
        }
        val lp = listBranch.layoutParams
        when (lp) {
            is RelativeLayout.LayoutParams -> {
                lp.removeRule(RelativeLayout.BELOW)
                lp.addRule(RelativeLayout.ALIGN_PARENT_TOP)
                if (lp.topMargin != 0) lp.topMargin = 0
                listBranch.layoutParams = lp
                changed = true
            }
            is LinearLayout.LayoutParams -> {
                if (lp.topMargin != -topH) {
                    lp.topMargin = -topH
                    listBranch.layoutParams = lp
                    changed = true
                }
            }
            is FrameLayout.LayoutParams -> {
                if (lp.topMargin != 0) {
                    lp.topMargin = 0
                    listBranch.layoutParams = lp
                    changed = true
                }
            }
            else -> {
                val handled = runCatching {
                    if (lp != null && lp.javaClass.name.contains("ConstraintLayout")) {
                        lp.javaClass.getField("topToBottom").setInt(lp, -1)
                        lp.javaClass.getField("topToTop").setInt(lp, 0)
                        if (lp is ViewGroup.MarginLayoutParams) lp.topMargin = 0
                        listBranch.layoutParams = lp
                        true
                    } else false
                }.getOrDefault(false)
                if (handled) {
                    changed = true
                } else if (lp is ViewGroup.MarginLayoutParams && lp.topMargin != -topH) {
                    lp.topMargin = -topH
                    listBranch.layoutParams = lp
                    changed = true
                }
            }
        }
        return changed
    }

    private fun setSleekIslandHeight(view: View, heightPx: Int) {
        val lp = view.layoutParams ?: return
        lp.height = heightPx
        when (lp) {
            is LinearLayout.LayoutParams -> lp.gravity = Gravity.CENTER_VERTICAL
            is FrameLayout.LayoutParams -> {
                val h = lp.gravity and Gravity.HORIZONTAL_GRAVITY_MASK
                lp.gravity = h or Gravity.CENTER_VERTICAL
            }
            is RelativeLayout.LayoutParams -> lp.addRule(RelativeLayout.CENTER_VERTICAL)
            else -> runCatching {
                val f = lp.javaClass.getField("gravity")
                val cur = f.getInt(lp)
                val h = cur and Gravity.HORIZONTAL_GRAVITY_MASK
                f.setInt(lp, (if (h != 0) h else Gravity.START) or Gravity.CENTER_VERTICAL)
            }
        }
        view.layoutParams = lp
    }

    private fun applyLiquidGlassChat(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val dark = isDark(activity)
        val holder = holderOf(activity)
        if (!holder.cleanupAttached) {
            holder.cleanupAttached = true
            holder.contentRef = java.lang.ref.WeakReference(content)
            content.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}
                override fun onViewDetachedFromWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    holder.cleanup()
                    holders.remove(activity)
                }
            })
        }

        val toolbar = findByName(activity, "toolbar") as? ViewGroup
        val topAnchor: View? = findByName(activity, "search_fragment_and_toolbar")
            ?: findByName(activity, "header")
            ?: findByName(activity, "toolbar_container")
            ?: toolbar

        val list = activity.findViewById<View>(android.R.id.list)
        val entry = findByName(activity, "entry") as? EditText
        val inputCard = findByName(activity, "input_layout_content")
            ?: findByName(activity, "input_layout")
            ?: entry?.parent as? View
        val footer = findByName(activity, "footer") as? ViewGroup
            ?: inputCard?.parent as? ViewGroup

        val topLca = if (topAnchor != null && list != null) findLca(topAnchor, list) else null
        val topBranch = if (topLca != null && topAnchor != null) directChildUnder(topLca, topAnchor) else topAnchor
        val listBranch = if (topLca != null && list != null) directChildUnder(topLca, list) else list

        // --- 1) FLOAT WALLPAPER + LIST BEHIND TOP BAR ---
        if (topLca != null && topBranch != null && listBranch != null && topBranch !== listBranch) {
            topLca.clipChildren = false
            topLca.clipToPadding = false
            topLca.setBackgroundColor(Color.TRANSPARENT)
            clearChainTransparent(toolbar ?: topAnchor!!, topBranch)

            topBranch.translationZ = dpf(activity, 32f)
            toolbar?.translationZ = dpf(activity, 32f)

            val topH = toolbar?.height?.takeIf { it > 0 }
                ?: topBranch.height.takeIf { it > 0 }
                ?: 0

            if (!holder.topFloated && topH > 0) {
                holder.topFloated = true
                if (listBranch is ViewGroup) {
                    listBranch.clipChildren = false
                    listBranch.clipToPadding = false
                }
                val lp = listBranch.layoutParams
                when (lp) {
                    is RelativeLayout.LayoutParams -> {
                        lp.removeRule(RelativeLayout.BELOW)
                        lp.addRule(RelativeLayout.ALIGN_PARENT_TOP)
                        lp.topMargin = 0
                        listBranch.layoutParams = lp
                    }
                    is LinearLayout.LayoutParams -> {
                        lp.topMargin = -topH
                        listBranch.layoutParams = lp
                    }
                    is FrameLayout.LayoutParams -> {
                        lp.topMargin = 0
                        listBranch.layoutParams = lp
                    }
                    else -> {
                        val handled = runCatching {
                            if (lp.javaClass.name.contains("ConstraintLayout")) {
                                lp.javaClass.getField("topToBottom").setInt(lp, -1)
                                lp.javaClass.getField("topToTop").setInt(lp, 0)
                                if (lp is ViewGroup.MarginLayoutParams) lp.topMargin = 0
                                listBranch.layoutParams = lp
                                true
                            } else false
                        }.getOrDefault(false)
                        if (!handled && lp is ViewGroup.MarginLayoutParams) {
                            lp.topMargin = -topH
                            listBranch.layoutParams = lp
                        }
                    }
                }
                if (list is ViewGroup) list.clipToPadding = false
                if (list != null) {
                    list.setPadding(
                        list.paddingLeft,
                        maxOf(list.paddingTop, topH + dp(activity, 8f)),
                        list.paddingRight,
                        list.paddingBottom
                    )
                }
            }

        } else if (topAnchor != null) {
            topAnchor.setBackgroundColor(Color.TRANSPARENT)
            topAnchor.translationZ = dpf(activity, 32f)
        }

        val sharedBackdrop = (listBranch as? ViewGroup) ?: topLca ?: findBackdropRoot(activity, content) ?: content
        val topExcluded = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
        topBranch?.let { topExcluded.add(it) }
        topAnchor?.let { topExcluded.add(it) }
        toolbar?.let { topExcluded.add(it) }
        if (topLca != null && topBranch != null && listBranch != null && topBranch !== listBranch) {
            attachDynamicTopOffsetGuard(
                activity = activity,
                holder = holder,
                topLca = topLca,
                toolbar = toolbar,
                topAnchor = topAnchor,
                topBranch = topBranch,
                listBranch = listBranch,
                list = list,
                sharedBackdrop = sharedBackdrop,
                topExcluded = topExcluded,
                dark = dark
            )
        }

        val isIos27 = ThemeCoordinator.isIos27(xprefs)
        val iosCompactComposer = isIos27 && xprefs.getBoolean("ios27_compact_composer", true)
        val iosThinIcons = isIos27 && xprefs.getBoolean("ios27_ios_icons", true)
        val iconColor = if (dark) Color.WHITE else 0xFF1C1C1E.toInt()
        val iosAccentBlue = if (dark) 0xFF0A84FF.toInt() else 0xFF007AFF.toInt()

        // --- TOP BAR: sleek floating pills with wide contact name room ---
        val sleekTopH = dp(activity, 43f)
        toolbar?.let { tb ->
            tb.setBackgroundColor(Color.TRANSPARENT)
            tb.elevation = 0f
            tb.clipChildren = false
            tb.clipToPadding = false
            runCatching {
                tb.javaClass.getMethod(
                    "setContentInsetsAbsolute",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType
                ).invoke(tb, 0, 0)
            }
            runCatching {
                tb.javaClass.getMethod("setContentInsetStartWithNavigation", Int::class.javaPrimitiveType)
                    .invoke(tb, 0)
            }
            tb.setPadding(dp(activity, 6f), dp(activity, 5f), dp(activity, 6f), dp(activity, 5f))

            // 1) Compact slim Back + Avatar island
            val backView = findByName(activity, "back") ?: findDirectNavButton(tb)
            findByName(activity, "whatsapp_toolbar_home")?.let { navHome ->
                val lp = navHome.layoutParams
                if (lp != null) {
                    lp.width = dp(activity, 22f)
                    lp.height = dp(activity, 22f)
                    if (lp is ViewGroup.MarginLayoutParams) {
                        lp.marginStart = 0
                        lp.marginEnd = dp(activity, 1f)
                    }
                    navHome.layoutParams = lp
                }
                navHome.setPadding(dp(activity, 1f), dp(activity, 1f), dp(activity, 1f), dp(activity, 1f))
                if (iosThinIcons && navHome is ImageView && navHome.tag != "wp_ios_chevron") {
                    navHome.tag = "wp_ios_chevron"
                    navHome.imageTintList = null
                    navHome.setImageDrawable(
                        IosThinIconDrawable(
                            IosThinIconKind.BACK_CHEVRON,
                            iosAccentBlue,
                            activity.resources.displayMetrics.density
                        )
                    )
                }
            }
            findByName(activity, "contact_photo_view")?.let { photoWrap ->
                val lp = photoWrap.layoutParams
                if (lp != null) {
                    val wrapSz = dp(activity, 34f)
                    lp.width = wrapSz
                    lp.height = wrapSz
                    if (lp is ViewGroup.MarginLayoutParams) {
                        lp.marginStart = dp(activity, 1f)
                        lp.marginEnd = 0
                    }
                    if (lp is LinearLayout.LayoutParams) {
                        lp.gravity = Gravity.CENTER_VERTICAL
                    }
                    photoWrap.layoutParams = lp
                }
                photoWrap.setPadding(0, 0, 0, 0)
            }
            findByName(activity, "conversation_contact_photo")?.let { photo ->
                val lp = photo.layoutParams
                if (lp != null) {
                    val sz = dp(activity, 31f)
                    lp.width = sz
                    lp.height = sz
                    if (lp is ViewGroup.MarginLayoutParams) {
                        lp.marginStart = 0
                        lp.marginEnd = 0
                    }
                    photo.layoutParams = lp
                }
            }
            findByName(activity, "transition_start")?.let { tr ->
                tr.layoutParams?.let { lp ->
                    val sz = dp(activity, 31f)
                    if (lp.width != sz || lp.height != sz) {
                        lp.width = sz
                        lp.height = sz
                        tr.layoutParams = lp
                    }
                }
            }
            if (backView != null && backView.visibility == View.VISIBLE) {
                if (iosThinIcons && backView is ImageView && backView.tag != "wp_ios_chevron") {
                    backView.tag = "wp_ios_chevron"
                    backView.imageTintList = null
                    backView.setImageDrawable(
                        IosThinIconDrawable(
                            IosThinIconKind.BACK_CHEVRON,
                            iosAccentBlue,
                            activity.resources.displayMetrics.density
                        )
                    )
                }
                setSleekIslandHeight(backView, sleekTopH)
                styleIsland(
                    activity = activity,
                    view = backView,
                    backdropRoot = sharedBackdrop,
                    excludeSet = topExcluded,
                    holder = holder,
                    isCircle = backView.width in 1..(dp(activity, 46f)),
                    dark = dark,
                    radiusDp = 21f,
                    padHDp = 4f,
                    padVDp = 2f
                )
            }

            // 2) Wide Contact Name island (RelativeLayout custom_view icinde de tam genisler)
            val contactPill = findByName(activity, "conversation_contact")
                ?: findByName(activity, "conversation_contact_name")?.parent as? View
            if (contactPill != null && contactPill !== tb) {
                setSleekIslandHeight(contactPill, sleekTopH)
                if (contactPill is LinearLayout) {
                    contactPill.gravity = Gravity.CENTER_VERTICAL
                }
                val contactParent = contactPill.parent as? View
                if (contactParent != null && contactParent !== tb && contactParent.parent === tb) {
                    contactParent.layoutParams?.let { pLp ->
                        if (pLp.width != ViewGroup.LayoutParams.MATCH_PARENT) {
                            pLp.width = ViewGroup.LayoutParams.MATCH_PARENT
                            contactParent.layoutParams = pLp
                        }
                    }
                }
                val clp = contactPill.layoutParams
                when {
                    contactParent === tb && clp != null -> {
                        clp.width = ViewGroup.LayoutParams.MATCH_PARENT
                        contactPill.layoutParams = clp
                    }
                    contactParent is RelativeLayout && clp != null -> {
                        clp.width = ViewGroup.LayoutParams.MATCH_PARENT
                        contactPill.layoutParams = clp
                    }
                    contactParent is LinearLayout &&
                        contactParent.orientation == LinearLayout.HORIZONTAL &&
                        clp is LinearLayout.LayoutParams -> {
                        clp.width = 0
                        clp.weight = 1f
                        contactPill.layoutParams = clp
                    }
                }
                (findByName(activity, "conversation_contact_name") as? TextView)?.apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    includeFontPadding = false
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                findByName(activity, "conversation_contact_status_holder")?.apply {
                    setPadding(0, 0, 0, 0)
                    (layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                        lp.marginStart = 0
                        lp.topMargin = 0
                        layoutParams = lp
                    }
                }
                (findByName(activity, "conversation_contact_status") as? TextView)?.apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.8f)
                    includeFontPadding = false
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                styleIsland(
                    activity = activity,
                    view = contactPill,
                    backdropRoot = sharedBackdrop,
                    excludeSet = topExcluded,
                    holder = holder,
                    isCircle = false,
                    dark = dark,
                    radiusDp = 21f,
                    padHDp = 8f,
                    padVDp = 2f
                )
                setHorizontalMargins(contactPill, dp(activity, 3f), dp(activity, 3f))
                if (contactPill.minimumWidth < dp(activity, 140f)) {
                    contactPill.minimumWidth = dp(activity, 140f)
                }
            }

            // 3) Compact Right Action Menu island (basliga ~55dp acar, menuitem_overflow yatay ...)
            val actionMenu = findActionMenuView(tb)
            if (actionMenu != null && actionMenu.childCount > 0) {
                setSleekIslandHeight(actionMenu, sleekTopH)
                (actionMenu.layoutParams as? ViewGroup.MarginLayoutParams)?.let { mlp ->
                    mlp.topMargin = 0
                    mlp.bottomMargin = 0
                    actionMenu.layoutParams = mlp
                }
                val tightPad = dp(activity, 2f)
                val maxGap = dp(activity, 1f)
                for (i in 0 until actionMenu.childCount) {
                    val item = actionMenu.getChildAt(i)
                    val itemEntry = if (item.id != View.NO_ID && item.id > 0) {
                        runCatching { item.resources.getResourceEntryName(item.id) }.getOrDefault("")
                    } else ""
                    val isOverflow = itemEntry == "menuitem_overflow" ||
                        item.javaClass.simpleName.contains("Overflow", ignoreCase = true)

                    item.minimumWidth = 0
                    item.minimumHeight = 0
                    item.scaleX = 0.86f
                    item.scaleY = 0.86f
                    item.setPadding(
                        min(item.paddingLeft, tightPad),
                        0,
                        min(item.paddingRight, tightPad),
                        0
                    )
                    val targetW = when {
                        isOverflow -> dp(activity, 28f)
                        item is ViewGroup -> dp(activity, 36f)
                        item is ImageButton -> dp(activity, 40f)
                        else -> dp(activity, 34f)
                    }
                    item.layoutParams?.let { ilp ->
                        var changed = false
                        if (ilp.width != targetW) {
                            ilp.width = targetW
                            changed = true
                        }
                        if (ilp is ViewGroup.MarginLayoutParams) {
                            if (ilp.marginStart > maxGap) { ilp.marginStart = maxGap; changed = true }
                            if (ilp.marginEnd > maxGap) { ilp.marginEnd = maxGap; changed = true }
                        }
                        if (changed) item.layoutParams = ilp
                    }
                    if (iosThinIcons && isOverflow && item is ImageView && item.tag != "wp_ios_more_dots") {
                        item.tag = "wp_ios_more_dots"
                        item.imageTintList = null
                        item.setImageDrawable(
                            IosThinIconDrawable(
                                IosThinIconKind.MORE_HORIZONTAL,
                                iconColor,
                                activity.resources.displayMetrics.density
                            )
                        )
                    }
                }
                styleIsland(
                    activity = activity,
                    view = actionMenu,
                    backdropRoot = sharedBackdrop,
                    excludeSet = topExcluded,
                    holder = holder,
                    isCircle = false,
                    dark = dark,
                    radiusDp = 21f,
                    padHDp = 4f,
                    padVDp = 0f
                )
            }
        }

        // --- 2) FLOAT LIST BEHIND BOTTOM COMPOSER & ENABLE FULL LIVE REFRACTION ---
        val botLca = if (footer != null && list != null) findLca(footer, list) else null
        val footerBranch = if (botLca != null && footer != null) directChildUnder(botLca, footer) else footer
        val listBotBranch = if (botLca != null && list != null) directChildUnder(botLca, list) else list

        val bottomExcluded = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
        footerBranch?.let { bottomExcluded.add(it) }
        footer?.let { bottomExcluded.add(it) }
        findByName(activity, "footer_container")?.let { bottomExcluded.add(it) }
        findByName(activity, "footer_size")?.let { bottomExcluded.add(it) }

        if (footer != null) {
            clearChainTransparent(footer, footerBranch ?: footer)
            footerBranch?.translationZ = dpf(activity, 24f)
            footer.translationZ = dpf(activity, 24f)

            // Clear intermediate wrapper backgrounds inside footer so nothing dims the glass
            listOf("text_entry_layout", "input_layout", "conversation_entry_action_button", "send_container").forEach { idName ->
                findByName(activity, idName)?.let { v ->
                    if (v !== inputCard && (idName != "conversation_entry_action_button" || v is ViewGroup)) {
                        v.setBackgroundColor(Color.TRANSPARENT)
                        v.backgroundTintList = null
                        v.elevation = 0f
                    }
                }
            }

            val botH = footer.height.takeIf { it > 0 }
                ?: footerBranch?.height?.takeIf { it > 0 }
                ?: 0

            if (!holder.bottomFloated && list != null && botH > 0) {
                holder.bottomFloated = true
                if (list is ViewGroup) list.clipToPadding = false
                if (botLca != null && listBotBranch != null && footerBranch != null && listBotBranch !== footerBranch) {
                    botLca.clipChildren = false
                    botLca.clipToPadding = false
                    when (val llp = listBotBranch.layoutParams) {
                        is RelativeLayout.LayoutParams -> {
                            llp.removeRule(RelativeLayout.ABOVE)
                            llp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
                            llp.bottomMargin = 0
                            listBotBranch.layoutParams = llp
                        }
                        is LinearLayout.LayoutParams -> {
                            val flp = footerBranch.layoutParams as? ViewGroup.MarginLayoutParams
                            if (flp != null) {
                                flp.topMargin = -botH
                                footerBranch.layoutParams = flp
                            }
                        }
                        is FrameLayout.LayoutParams -> {
                            llp.bottomMargin = 0
                            listBotBranch.layoutParams = llp
                        }
                        else -> {
                            val handled = runCatching {
                                if (llp.javaClass.name.contains("ConstraintLayout")) {
                                    llp.javaClass.getField("bottomToTop").setInt(llp, -1)
                                    llp.javaClass.getField("bottomToBottom").setInt(llp, 0)
                                    if (llp is ViewGroup.MarginLayoutParams) llp.bottomMargin = 0
                                    listBotBranch.layoutParams = llp
                                    true
                                } else false
                            }.getOrDefault(false)
                            if (!handled && llp is ViewGroup.MarginLayoutParams) {
                                llp.bottomMargin = -botH
                                listBotBranch.layoutParams = llp
                            }
                        }
                    }
                    val directLp = list.layoutParams
                    if (directLp is RelativeLayout.LayoutParams) {
                        directLp.removeRule(RelativeLayout.ABOVE)
                        directLp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM)
                        directLp.bottomMargin = 0
                        list.layoutParams = directLp
                    } else if (directLp is ViewGroup.MarginLayoutParams && directLp.bottomMargin > 0) {
                        directLp.bottomMargin = 0
                        list.layoutParams = directLp
                    }
                }
                list.setPadding(
                    list.paddingLeft,
                    list.paddingTop,
                    list.paddingRight,
                    maxOf(list.paddingBottom, botH + dp(activity, 12f))
                )
            }
        }

        if (inputCard != null) {
            bottomExcluded.add(inputCard)
            inputCard.backgroundTintList = null
            if (iosCompactComposer) {
                inputCard.minimumHeight = dp(activity, 38f)
                entry?.apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                    setPadding(paddingLeft, dp(activity, 6f), paddingRight, dp(activity, 6f))
                }
            }
            if ((iosThinIcons || iosCompactComposer) && inputCard is ViewGroup) {
                fun styleComposerIcons(node: View, depth: Int) {
                    if (depth > 4) return
                    val entryName = if (node.id != View.NO_ID && node.id > 0) {
                        runCatching { node.resources.getResourceEntryName(node.id) }.getOrDefault("").lowercase()
                    } else ""
                    if (iosThinIcons && node is ImageView) {
                        when {
                            entryName == "input_attach_button" || entryName.contains("attach") -> {
                                if (node.tag != "wp_ios_plus_icon") {
                                    node.tag = "wp_ios_plus_icon"
                                    node.imageTintList = null
                                    node.setImageDrawable(
                                        IosThinIconDrawable(
                                            IosThinIconKind.PLUS,
                                            if (dark) 0xFFE5E5EA.toInt() else 0xFF3A3A3C.toInt(),
                                            activity.resources.displayMetrics.density
                                        )
                                    )
                                }
                            }
                            entryName == "camera_btn" || (entryName.contains("camera") && !entryName.contains("video")) -> {
                                if (node.tag != "wp_ios_cam_icon") {
                                    node.tag = "wp_ios_cam_icon"
                                    node.imageTintList = null
                                    node.setImageDrawable(
                                        IosThinIconDrawable(
                                            IosThinIconKind.CAMERA,
                                            if (dark) 0xFFE5E5EA.toInt() else 0xFF3A3A3C.toInt(),
                                            activity.resources.displayMetrics.density
                                        )
                                    )
                                }
                            }
                        }
                    }
                    if (iosCompactComposer && node is ImageView) {
                        val isComposerIcon = entryName == "emoji_picker_btn" ||
                            entryName == "input_attach_button" ||
                            entryName == "camera_btn" ||
                            entryName.contains("attach") ||
                            entryName.contains("camera") ||
                            entryName.contains("emoji")
                        if (isComposerIcon) {
                            node.minimumWidth = 0
                            node.minimumHeight = 0
                            val targetW = dp(activity, 36f)
                            val targetH = dp(activity, 40f)
                            node.layoutParams?.let { lp ->
                                if (lp.width != targetW || lp.height != targetH) {
                                    lp.width = targetW
                                    lp.height = targetH
                                    node.layoutParams = lp
                                }
                            }
                        }
                    }
                    if (node is ViewGroup) {
                        for (i in 0 until node.childCount) styleComposerIcons(node.getChildAt(i), depth + 1)
                    }
                }
                styleComposerIcons(inputCard, 0)
            }
            styleIsland(
                activity = activity,
                view = inputCard,
                backdropRoot = sharedBackdrop,
                excludeSet = bottomExcluded,
                holder = holder,
                isCircle = false,
                dark = dark,
                radiusDp = if (iosCompactComposer) 20f else 26f,
                padHDp = 6f,
                padVDp = if (iosCompactComposer) 0f else 2f
            )
        }

        fun styleBottomActionButtons() {
            val actionBtnIds = listOf("voice_note_btn", "send", "input_circle_button", "conversation_entry_action_button")
            for (btnName in actionBtnIds) {
                val btn = findByName(activity, btnName) ?: continue
                if (btn === inputCard) continue
                if (btnName == "conversation_entry_action_button" && btn is ViewGroup) continue
                bottomExcluded.add(btn)
                btn.backgroundTintList = null
                val isSendBtn = btnName == "send"
                if (iosCompactComposer) {
                    val compactSz = dp(activity, 40f)
                    btn.minimumWidth = 0
                    btn.minimumHeight = 0
                    btn.layoutParams?.let { lp ->
                        if (lp.width != compactSz || lp.height != compactSz) {
                            lp.width = compactSz
                            lp.height = compactSz
                            if (lp is FrameLayout.LayoutParams) lp.gravity = Gravity.CENTER
                            else if (lp is RelativeLayout.LayoutParams) lp.addRule(RelativeLayout.CENTER_IN_PARENT)
                            btn.layoutParams = lp
                        }
                    }
                    if (!isSendBtn && btn is ImageView) {
                        btn.imageTintList = android.content.res.ColorStateList.valueOf(
                            if (dark) Color.WHITE else 0xFF1C1C1E.toInt()
                        )
                    }
                }
                styleIsland(
                    activity = activity,
                    view = btn,
                    backdropRoot = sharedBackdrop,
                    excludeSet = bottomExcluded,
                    holder = holder,
                    isCircle = true,
                    dark = dark,
                    radiusDp = if (iosCompactComposer) 20f else 24f,
                    padHDp = 0f,
                    padVDp = 0f,
                    preserveAccentTint = if (iosCompactComposer) isSendBtn else true
                )
            }
        }
        styleBottomActionButtons()

        // --- 3) KEEP SCROLL-TO-BOTTOM BUTTON ABOVE LIQUID GLASS FOOTER ---
        fun isDescendantOf(node: View, ancestor: View?): Boolean {
            if (ancestor == null) return false
            var cur: View? = node
            while (cur != null) {
                if (cur === ancestor) return true
                cur = cur.parent as? View
            }
            return false
        }

        fun syncScrollBottomButton() {
            val scrollBtn = listOf("scroll_bottom", "scroll_to_bottom", "scroll_down_button")
                .firstNotNullOfOrNull { findByName(activity, it) }
                ?: return
            if (isDescendantOf(scrollBtn, footer) || scrollBtn === footerBranch) return

            // Unclip parent chain so lifting via bottomMargin never clips the button
            var p: View? = scrollBtn.parent as? View
            while (p != null) {
                if (p is ViewGroup) {
                    p.clipChildren = false
                    p.clipToPadding = false
                }
                if (p === botLca || p === content) break
                p = p.parent as? View
            }

            if (scrollBtn.translationZ < dpf(activity, 28f)) {
                scrollBtn.translationZ = dpf(activity, 28f)
            }
            if (scrollBtn.elevation < dpf(activity, 6f)) {
                scrollBtn.elevation = dpf(activity, 6f)
            }

            val iconBtn = findByName(activity, "scroll_bottom_icon")?.takeIf { isDescendantOf(it, scrollBtn) }
            val visualTarget = iconBtn ?: scrollBtn
            if (visualTarget.tag != "wp_lg_scroll_glass") {
                visualTarget.tag = "wp_lg_scroll_glass"
                if (iconBtn != null) {
                    scrollBtn.background = null
                    scrollBtn.backgroundTintList = null
                    scrollBtn.clipToOutline = false
                }
                visualTarget.backgroundTintList = null
                visualTarget.background = StaticFrostedPillDrawable(
                    dark = dark,
                    density = activity.resources.displayMetrics.density
                )
                visualTarget.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, outline: Outline) {
                        if (v.width <= 0 || v.height <= 0) {
                            ViewOutlineProvider.BACKGROUND.getOutline(v, outline)
                            return
                        }
                        outline.setRoundRect(0, 0, v.width, v.height, min(v.width, v.height) / 2f)
                    }
                }
                visualTarget.clipToOutline = visualTarget.width > 0 && visualTarget.height > 0
            } else if (!visualTarget.clipToOutline && visualTarget.width > 0 && visualTarget.height > 0) {
                visualTarget.clipToOutline = true
                visualTarget.invalidateOutline()
            }

            val footerTopRef = inputCard?.takeIf { it.isShown && it.height > 0 }
                ?: footer?.takeIf { it.isShown && it.height > 0 }
                ?: footerBranch?.takeIf { it.isShown && it.height > 0 }

            if (scrollBtn.visibility == View.VISIBLE && scrollBtn.height > 0 && footerTopRef != null) {
                val fLoc = IntArray(2)
                val sLoc = IntArray(2)
                footerTopRef.getLocationInWindow(fLoc)
                scrollBtn.getLocationInWindow(sLoc)
                val naturalBottom = (sLoc[1] - scrollBtn.translationY.toInt()) + scrollBtn.height
                val desiredBottom = fLoc[1] - dp(activity, 12f)
                val overlap = naturalBottom - desiredBottom
                if (overlap > dp(activity, 2f)) {
                    val mlp = scrollBtn.layoutParams as? ViewGroup.MarginLayoutParams
                    if (mlp != null) {
                        val orig = holder.origScrollBottomMargins.getOrPut(scrollBtn) { mlp.bottomMargin }
                        val maxAllowed = orig + footerTopRef.height + dp(activity, 40f)
                        val nextMargin = (mlp.bottomMargin + overlap).coerceAtMost(maxAllowed)
                        if (nextMargin != mlp.bottomMargin) {
                            mlp.bottomMargin = nextMargin
                            scrollBtn.layoutParams = mlp
                        }
                    } else {
                        scrollBtn.translationY = -overlap.toFloat()
                    }
                }
            }
        }
        syncScrollBottomButton()

        // Watch send_container via addOnLayoutChangeListener (WhatsApp hierarchy listener'ini ezmez)
        if (!holder.sendWatcherAttached) {
            val sendContainer = findByName(activity, "send_container") as? ViewGroup
            if (sendContainer != null) {
                holder.sendWatcherAttached = true
                val restyleBtns = Runnable { runCatching { styleBottomActionButtons() } }
                sendContainer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    sendContainer.removeCallbacks(restyleBtns)
                    sendContainer.post(restyleBtns)
                }
            }
        }

        if (!holder.scrollBottomWatcherAttached) {
            holder.scrollBottomWatcherAttached = true
            holder.contentRef = java.lang.ref.WeakReference(content)
            val gl = ViewTreeObserver.OnGlobalLayoutListener {
                runCatching { syncScrollBottomButton() }
            }
            holder.globalLayoutListener = gl
            content.viewTreeObserver.addOnGlobalLayoutListener(gl)
        }

        if (list != null && !holder.listListenerAttached) {
            holder.listListenerAttached = true
            holder.listRef = java.lang.ref.WeakReference(list)
            val sl = ViewTreeObserver.OnScrollChangedListener {
                runCatching { syncScrollBottomButton() }
                for (d in holder.drawables) d.requestCapture()
            }
            holder.listScrollListener = sl
            list.viewTreeObserver.addOnScrollChangedListener(sl)
        }
        for (d in holder.drawables) d.requestCapture()
    }

    private fun attachDynamicTopOffsetGuard(
        activity: Activity,
        holder: ChatGlassHolder,
        topLca: ViewGroup,
        toolbar: ViewGroup?,
        topAnchor: View?,
        topBranch: View,
        listBranch: View,
        list: View?,
        sharedBackdrop: ViewGroup,
        topExcluded: MutableSet<View>,
        dark: Boolean
    ) {
        val syncRunnable = Runnable {
            runCatching {
                syncTopOffsetsAndBanners(
                    activity, holder, topLca, toolbar, topAnchor, topBranch, listBranch, list,
                    sharedBackdrop, topExcluded, dark
                )
            }
        }
        topBranch.post(syncRunnable)
        topBranch.postDelayed(syncRunnable, 180L)
        topBranch.postDelayed(syncRunnable, 480L)

        if (holder.topOffsetWatcherAttached) return
        holder.topOffsetWatcherAttached = true

        val layoutWatcher = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            topBranch.removeCallbacks(syncRunnable)
            topBranch.post(syncRunnable)
        }
        toolbar?.addOnLayoutChangeListener(layoutWatcher)
        topBranch.addOnLayoutChangeListener(layoutWatcher)
        listBranch.addOnLayoutChangeListener(layoutWatcher)
        topLca.addOnLayoutChangeListener(layoutWatcher)

        holder.topLcaRef = java.lang.ref.WeakReference(topLca)
        val tgl = ViewTreeObserver.OnGlobalLayoutListener {
            topBranch.removeCallbacks(syncRunnable)
            topBranch.post(syncRunnable)
        }
        holder.topGlobalLayoutListener = tgl
        topLca.viewTreeObserver.addOnGlobalLayoutListener(tgl)
    }

    private fun syncTopOffsetsAndBanners(
        activity: Activity,
        holder: ChatGlassHolder,
        topLca: ViewGroup,
        toolbar: ViewGroup?,
        topAnchor: View?,
        topBranch: View,
        listBranch: View,
        list: View?,
        sharedBackdrop: ViewGroup,
        topExcluded: MutableSet<View>,
        dark: Boolean
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val barView = toolbar?.takeIf { it.height > 0 } ?: topAnchor?.takeIf { it.height > 0 } ?: topBranch
        val barH = barView.height
        if (barH <= 0) return

        // Mesaj sabitlenince veya ActionMode kapaninca geri gelen siyah ust bar zeminini temizle
        var topSurfaceFixed = false
        if (clearChainTransparent(toolbar ?: topAnchor ?: topBranch, topBranch)) {
            topSurfaceFixed = true
        }
        if (ensureTransparent(topLca)) topSurfaceFixed = true
        for (wrapperId in listOf(
            "custom_view",
            "search_fragment_and_toolbar_holder",
            "search_fragment_and_toolbar",
            "header",
            "toolbar_container",
            "conversation_header",
            "pinned_messages_container",
            "pin_in_chat_banner_container"
        )) {
            val wv = findByName(activity, wrapperId) ?: continue
            if (wv.tag == "wp_lg_static_pin_v2") continue
            if (ensureTransparent(wv)) topSurfaceFixed = true
        }
        if (topBranch is ViewGroup) {
            for (i in 0 until topBranch.childCount) {
                val c = topBranch.getChildAt(i)
                if (c === toolbar || c.tag == "wp_lg_static_pin_v2") continue
                val cName = if (c.id != View.NO_ID && c.id > 0) {
                    runCatching { c.resources.getResourceEntryName(c.id) }.getOrDefault("").lowercase()
                } else ""
                if (cName.contains("search") && cName != "search_fragment_and_toolbar") continue
                if (ensureTransparent(c)) topSurfaceFixed = true
            }
        }

        // Ust bar haplarini (back, contact, sag aksiyon menusu) ayni dikey merkezde hizala
        if (toolbar != null) {
            val backV = findByName(activity, "back") ?: findDirectNavButton(toolbar)
            val contactV = findByName(activity, "conversation_contact")
                ?: findByName(activity, "conversation_contact_name")?.parent as? View
            val actionV = findActionMenuView(toolbar)
            if (actionV != null && actionV.childCount > 0) {
                val iosThinSync = ThemeCoordinator.isIos27(xprefs) && xprefs.getBoolean("ios27_ios_icons", true)
                val iconColSync = if (dark) Color.WHITE else 0xFF1C1C1E.toInt()
                val tightPadSync = dp(activity, 2f)
                val maxGapSync = dp(activity, 1f)
                for (i in 0 until actionV.childCount) {
                    val item = actionV.getChildAt(i)
                    val itemEntry = if (item.id != View.NO_ID && item.id > 0) {
                        runCatching { item.resources.getResourceEntryName(item.id) }.getOrDefault("")
                    } else ""
                    val isOverflow = itemEntry == "menuitem_overflow" ||
                        item.javaClass.simpleName.contains("Overflow", ignoreCase = true)
                    item.minimumWidth = 0
                    item.minimumHeight = 0
                    item.scaleX = 0.86f
                    item.scaleY = 0.86f
                    item.setPadding(min(item.paddingLeft, tightPadSync), 0, min(item.paddingRight, tightPadSync), 0)
                    val targetW = when {
                        isOverflow -> dp(activity, 28f)
                        item is ViewGroup -> dp(activity, 36f)
                        item is ImageButton -> dp(activity, 40f)
                        else -> dp(activity, 34f)
                    }
                    item.layoutParams?.let { ilp ->
                        var changed = false
                        if (ilp.width != targetW) {
                            ilp.width = targetW
                            changed = true
                        }
                        if (ilp is ViewGroup.MarginLayoutParams) {
                            if (ilp.marginStart > maxGapSync) { ilp.marginStart = maxGapSync; changed = true }
                            if (ilp.marginEnd > maxGapSync) { ilp.marginEnd = maxGapSync; changed = true }
                        }
                        if (changed) item.layoutParams = ilp
                    }
                    if (iosThinSync && isOverflow && item is ImageView && item.tag != "wp_ios_more_dots") {
                        item.tag = "wp_ios_more_dots"
                        item.imageTintList = null
                        item.setImageDrawable(
                            IosThinIconDrawable(
                                IosThinIconKind.MORE_HORIZONTAL,
                                iconColSync,
                                activity.resources.displayMetrics.density
                            )
                        )
                    }
                }
            }
            val refV = backV?.takeIf { it.visibility == View.VISIBLE && it.height > 0 }
                ?: contactV?.takeIf { it.visibility == View.VISIBLE && it.height > 0 }
            if (refV != null) {
                val refLoc = IntArray(2)
                refV.getLocationInWindow(refLoc)
                val refCenterY = refLoc[1] + refV.height / 2f
                listOfNotNull(contactV, actionV).forEach { pill ->
                    if (pill !== refV && pill.visibility == View.VISIBLE && pill.height > 0) {
                        val pLoc = IntArray(2)
                        pill.getLocationInWindow(pLoc)
                        val naturalCenterY = (pLoc[1] - pill.translationY) + pill.height / 2f
                        val targetTy = refCenterY - naturalCenterY
                        if (abs(pill.translationY - targetTy) > 0.5f) {
                            pill.translationY = targetTy
                        }
                    }
                }
            }
        }

        val barLoc = IntArray(2)
        val listBranchLoc = IntArray(2)
        barView.getLocationInWindow(barLoc)
        listBranch.getLocationInWindow(listBranchLoc)

        // Sabit mesaj cikinca duvar kagidi / liste ust barin altina itildiyse tekrar arkasina cek
        if (listBranchLoc[1] > barLoc[1] + dp(activity, 2f)) {
            if (floatListBehindTop(listBranch, barH)) {
                topSurfaceFixed = true
                listBranch.getLocationInWindow(listBranchLoc)
            }
        }

        val visualBarBottomInListBranch = (barLoc[1] + barH - listBranchLoc[1]).coerceAtLeast(barH)
        val gapPx = dp(activity, 4f)

        // Sabitlenen mesaj / duyuru / arama banner'larini bul ve cam barin tam altina oturt
        val banners = collectTopBanners(topLca, topBranch, listBranch, list)
        var cursorY = visualBarBottomInListBranch + gapPx
        var totalBannerH = 0

        for (banner in banners) {
            if (banner.visibility != View.VISIBLE || banner.height <= 0) continue
            // Sabit mesajin dis kapsayicisinda siyah zemin varsa ust bar arkasinda kalmamasi icin temizle
            var bp: View? = banner.parent as? View
            while (bp != null && bp !== topLca && bp !== listBranch && bp !== sharedBackdrop && bp !== list) {
                if (ensureTransparent(bp)) topSurfaceFixed = true
                if (bp is ViewGroup) {
                    if (bp.clipChildren) bp.clipChildren = false
                    if (bp.clipToPadding) bp.clipToPadding = false
                }
                bp = bp.parent as? View
            }
            val bLoc = IntArray(2)
            banner.getLocationInWindow(bLoc)
            val naturalTopInListBranch = (bLoc[1] - banner.translationY.toInt()) - listBranchLoc[1]
            val targetTy = (cursorY - naturalTopInListBranch).coerceAtLeast(0).toFloat()
            if (abs(banner.translationY - targetTy) > 1f) {
                banner.translationY = targetTy
            }
            if (banner.translationZ < dpf(activity, 20f)) {
                banner.translationZ = dpf(activity, 20f)
            }
            // Sifir real-time blur: ince 38dp tam-oval, ortasi gri etrafi buzlu beyaz cam hapi
            if (banner.tag != "wp_lg_static_pin_v2") {
                banner.tag = "wp_lg_static_pin_v2"
                val pillH = dp(activity, 38f)
                val maxIconPx = dp(activity, 18f)
                fun slimAndClearDeep(v: View, depth: Int) {
                    if (depth > 4) return
                    v.background = null
                    v.backgroundTintList = null
                    v.minimumHeight = 0
                    if (depth > 0) {
                        v.setPadding(v.paddingLeft, 0, v.paddingRight, 0)
                        (v.layoutParams as? ViewGroup.MarginLayoutParams)?.let { mlp ->
                            if (mlp.topMargin != 0 || mlp.bottomMargin != 0) {
                                mlp.topMargin = 0
                                mlp.bottomMargin = 0
                                v.layoutParams = mlp
                            }
                        }
                    }
                    if (v is LinearLayout) {
                        v.gravity = Gravity.CENTER_VERTICAL
                    } else if (v is TextView) {
                        if (v.textSize > dpf(activity, 13.5f)) {
                            v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        }
                        v.includeFontPadding = false
                        v.maxLines = 1
                        v.ellipsize = TextUtils.TruncateAt.END
                    } else if (v is ImageView && depth > 0) {
                        val ilp = v.layoutParams
                        if (ilp != null && (ilp.width > maxIconPx || ilp.height > maxIconPx)) {
                            ilp.width = maxIconPx
                            ilp.height = maxIconPx
                            v.layoutParams = ilp
                        }
                    }
                    if (v is ViewGroup) {
                        for (i in 0 until v.childCount) slimAndClearDeep(v.getChildAt(i), depth + 1)
                    }
                }
                slimAndClearDeep(banner, 0)
                banner.layoutParams?.let { lp ->
                    lp.height = pillH
                    if (lp is ViewGroup.MarginLayoutParams) {
                        lp.marginStart = dp(activity, 16f)
                        lp.marginEnd = dp(activity, 16f)
                    }
                    banner.layoutParams = lp
                }
                banner.setPadding(dp(activity, 14f), 0, dp(activity, 14f), 0)
                banner.background = StaticFrostedPillDrawable(
                    dark = dark,
                    density = activity.resources.displayMetrics.density
                )
                banner.elevation = dpf(activity, 5f)
                banner.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, outline: Outline) {
                        if (v.width > 0 && v.height > 0) {
                            val r = min(v.width, v.height) / 2f
                            outline.setRoundRect(0, 0, v.width, v.height, r)
                        }
                    }
                }
                banner.clipToOutline = true
            }
            cursorY += banner.height + gapPx
            totalBannerH += banner.height + gapPx
        }

        if (list != null) {
            if (list is ViewGroup) list.clipToPadding = false
            val targetPadTop = visualBarBottomInListBranch + totalBannerH + dp(activity, 6f)
            if (abs(list.paddingTop - targetPadTop) > dp(activity, 2f)) {
                list.setPadding(
                    list.paddingLeft,
                    targetPadTop,
                    list.paddingRight,
                    list.paddingBottom
                )
            }
        }

        if (topSurfaceFixed) {
            for (d in holder.drawables) d.requestCapture()
        }
    }

    private fun collectTopBanners(
        topLca: ViewGroup,
        topBranch: View,
        listBranch: View,
        list: View?
    ): List<View> {
        val out = mutableListOf<View>()
        val seen = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())

        fun hasTextDescendant(v: View, depth: Int): Boolean {
            if (depth > 4) return false
            if (v is android.widget.TextView && !v.text.isNullOrBlank()) return true
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (hasTextDescendant(v.getChildAt(i), depth + 1)) return true
                }
            }
            return false
        }

        fun isBannerCandidate(v: View): Boolean {
            if (v === topBranch || v === list || v.visibility != View.VISIBLE) return false
            val act = v.context as? Activity ?: return false
            val h = v.height
            if (h < dp(act, 26f) || h > dp(act, 115f)) return false
            val id = v.id
            val name = if (id != View.NO_ID && id > 0) {
                runCatching { v.resources.getResourceEntryName(id) }.getOrDefault("").lowercase()
            } else ""
            if (name.contains("pinned") ||
                name.contains("pin_in_chat") ||
                name.contains("pin_") ||
                name.contains("banner") ||
                name.contains("announcement") ||
                name.contains("ephemeral") ||
                name.contains("conversation_header")
            ) return true

            // Geometrik fallback: ekranin ust bolgesinde, tam genislikli, metin iceren ust serit
            val screenW = act.resources.displayMetrics.widthPixels
            val loc = IntArray(2)
            v.getLocationInWindow(loc)
            val nearTop = loc[1] in dp(act, 32f)..dp(act, 240f)
            val fullWidth = v.width >= (screenW * 0.80f).toInt()
            return nearTop && fullWidth && v is ViewGroup && hasTextDescendant(v, 0)
        }

        fun scanContainer(container: ViewGroup, depth: Int) {
            if (depth > 3) return
            for (i in 0 until container.childCount) {
                val c = container.getChildAt(i)
                if (c === topBranch || c === list) continue
                if (isBannerCandidate(c)) {
                    if (seen.add(c)) out.add(c)
                } else if (c is ViewGroup && c.visibility == View.VISIBLE) {
                    scanContainer(c, depth + 1)
                }
            }
        }

        if (listBranch is ViewGroup) scanContainer(listBranch, 0)
        scanContainer(topLca, 0)
        return out
    }

    private fun findBackdropRoot(activity: Activity, content: ViewGroup): ViewGroup? {
        val candidates = listOf("conversation_background", "root_view", "main_layout")
        for (name in candidates) {
            val v = findByName(activity, name)
            if (v is ViewGroup && v.width > 0 && v.height > 0) return v
        }
        val list = activity.findViewById<View>(android.R.id.list)
        var p = list?.parent as? ViewGroup
        while (p != null && p.parent is ViewGroup && p.parent !== content) {
            if (p.height >= content.height * 0.8f) return p
            p = p.parent as? ViewGroup
        }
        return content.getChildAt(0) as? ViewGroup ?: content
    }

    private fun findDirectNavButton(toolbar: ViewGroup): View? {
        for (i in 0 until toolbar.childCount) {
            val c = toolbar.getChildAt(i)
            if (c is ImageButton || c is ImageView) return c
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

    private fun setHorizontalMargins(view: View, startPx: Int, endPx: Int) {
        val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        lp.marginStart = startPx
        lp.marginEnd = endPx
        view.layoutParams = lp
    }

    private fun styleIsland(
        activity: Activity,
        view: View,
        backdropRoot: ViewGroup,
        excludeSet: MutableSet<View>,
        holder: ChatGlassHolder,
        isCircle: Boolean,
        dark: Boolean,
        radiusDp: Float,
        padHDp: Float,
        padVDp: Float,
        preserveAccentTint: Boolean = false
    ) {
        excludeSet.add(view)
        val radiusPx = dpf(activity, radiusDp)
        if (padHDp > 0f || padVDp > 0f) {
            val ph = dp(activity, padHDp)
            val pv = dp(activity, padVDp)
            view.setPadding(ph, pv, ph, pv)
        }

        view.elevation = dpf(activity, 5f)
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                if (v.width <= 0 || v.height <= 0) {
                    ViewOutlineProvider.BACKGROUND.getOutline(v, outline)
                    return
                }
                val r = if (isCircle) min(v.width, v.height) / 2f else min(radiusPx, min(v.width, v.height) / 2f)
                outline.setRoundRect(0, 0, v.width, v.height, r)
            }
        }
        view.clipToOutline = view.width > 0 && view.height > 0
        if (view.width <= 0 || view.height <= 0) {
            view.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(
                    v: View, l: Int, t: Int, r: Int, b: Int,
                    ol: Int, ot: Int, or: Int, ob: Int
                ) {
                    if (v.width > 0 && v.height > 0) {
                        v.removeOnLayoutChangeListener(this)
                        v.clipToOutline = true
                        v.invalidateOutline()
                        (v.background as? LiquidIslandDrawable)?.requestCapture()
                    }
                }
            })
        }

        val tintColor = when {
            preserveAccentTint && dark -> Color.argb(82, 16, 126, 90)
            preserveAccentTint && !dark -> Color.argb(94, 20, 160, 114)
            dark -> Color.argb(40, 16, 24, 34)
            else -> Color.argb(72, 250, 253, 255)
        }

        val existing = view.background as? LiquidIslandDrawable
        if (existing != null) {
            existing.updateStyle(radiusPx, isCircle, tintColor, dark)
            return
        }

        val drawable = LiquidIslandDrawable(
            target = view,
            backdropRoot = backdropRoot,
            excludeSet = excludeSet,
            radiusPx = radiusPx,
            isCircle = isCircle,
            tintColor = tintColor,
            dark = dark,
            density = activity.resources.displayMetrics.density
        )
        view.background = drawable
        drawable.attach()
        holder.drawables.add(drawable)
    }

    // --- CUSTOMIZABLE BOUNCY LIQUID GEL SPRING ENGINE FOR MESSAGES ---
    private class GelSpringState(
        private val view: View,
        private val cfg: ElasticConfig
    ) : Choreographer.FrameCallback {
        var tx = 0f; var vtx = 0f; var targetTx = 0f
        var ty = 0f; var vty = 0f; var targetTy = 0f
        var sx = 1f; var vsx = 0f; var targetSx = 1f
        var sy = 1f; var vsy = 0f; var targetSy = 1f
        var rot = 0f; var vrot = 0f; var targetRot = 0f
        var rx = 0f; var vrx = 0f; var targetRx = 0f
        var ry = 0f; var vry = 0f; var targetRy = 0f
        var tz = 0f; var vtz = 0f; var targetTz = 0f

        var dragging = false
        private var running = false
        private var lastNanos = 0L

        fun ensureRunning() {
            if (!running) {
                running = true
                lastNanos = System.nanoTime()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        fun resetImmediate() {
            running = false
            Choreographer.getInstance().removeFrameCallback(this)
            tx = 0f; vtx = 0f; targetTx = 0f
            ty = 0f; vty = 0f; targetTy = 0f
            sx = 1f; vsx = 0f; targetSx = 1f
            sy = 1f; vsy = 0f; targetSy = 1f
            rot = 0f; vrot = 0f; targetRot = 0f
            rx = 0f; vrx = 0f; targetRx = 0f
            ry = 0f; vry = 0f; targetRy = 0f
            tz = 0f; vtz = 0f; targetTz = 0f
            applyToView()
        }

        fun releaseBouncy(pullRatio: Float, dirX: Float, releaseVx: Float, releaseVy: Float) {
            dragging = false
            targetTx = 0f; targetTy = 0f
            targetSx = 1f; targetSy = 1f
            targetRot = 0f; targetRx = 0f; targetRy = 0f
            targetTz = 0f

            val bScale = cfg.bounceScale
            val jScale = cfg.jellyScale
            val tScale = cfg.tiltScale

            vtx += releaseVx.coerceIn(-950f, 950f) * (0.12f + 0.16f * bScale)
            vty += releaseVy.coerceIn(-750f, 750f) * (0.10f + 0.15f * bScale)

            val kick = (0.55f + 1.15f * pullRatio) * bScale * jScale
            if (kick > 0.01f) {
                if (abs(tx) >= abs(ty)) {
                    vsx -= 1.85f * kick
                    vsy += 1.75f * kick
                } else {
                    vsx += 1.65f * kick
                    vsy -= 1.80f * kick
                }
            }
            val dir = sign(if (dirX != 0f) dirX else tx)
            vrot -= dir * 11f * pullRatio * bScale * tScale
            vry -= dir * 15f * pullRatio * bScale * tScale
            ensureRunning()
        }

        private fun stepAxis(pos: Float, vel: Float, target: Float, k: Float, c: Float, dt: Float): Pair<Float, Float> {
            val acc = -k * (pos - target) - c * vel
            val nv = vel + acc * dt
            val np = pos + nv * dt
            return np to nv
        }

        override fun doFrame(frameTimeNanos: Long) {
            if (!running || !view.isAttachedToWindow) {
                running = false
                return
            }
            val rawDt = (frameTimeNanos - lastNanos) / 1_000_000_000f
            lastNanos = frameTimeNanos
            val dt = rawDt.coerceIn(0.001f, 0.032f)
            val subDt = dt * 0.5f

            // Map user bounce (0.0..2.0) exponentially onto damping so 0=no bounce, 2=extra boingy jelly
            val bNorm = (cfg.bounceScale / 2f).coerceIn(0f, 1f)
            val relCPos = 36f * (0.11f.pow(bNorm))
            val relCScale = 34f * (0.105f.pow(bNorm))
            val relCTilt = 32f * (0.12f.pow(bNorm))

            val kPos = if (dragging) 410f else 390f
            val cPos = if (dragging) 27f else relCPos
            val kScale = if (dragging) 380f else 440f
            val cScale = if (dragging) 24f else relCScale
            val kTilt = if (dragging) 340f else 360f
            val cTilt = if (dragging) 22f else relCTilt

            repeat(2) {
                stepAxis(tx, vtx, targetTx, kPos, cPos, subDt).let { tx = it.first; vtx = it.second }
                stepAxis(ty, vty, targetTy, kPos, cPos, subDt).let { ty = it.first; vty = it.second }
                stepAxis(sx, vsx, targetSx, kScale, cScale, subDt).let { sx = it.first; vsx = it.second }
                stepAxis(sy, vsy, targetSy, kScale, cScale, subDt).let { sy = it.first; vsy = it.second }
                stepAxis(rot, vrot, targetRot, kTilt, cTilt, subDt).let { rot = it.first; vrot = it.second }
                stepAxis(rx, vrx, targetRx, kTilt, cTilt, subDt).let { rx = it.first; vrx = it.second }
                stepAxis(ry, vry, targetRy, kTilt, cTilt, subDt).let { ry = it.first; vry = it.second }
                stepAxis(tz, vtz, targetTz, 380f, 20f, subDt).let { tz = it.first; vtz = it.second }
            }

            applyToView()

            val settled = !dragging &&
                abs(tx) < 0.08f && abs(vtx) < 0.6f &&
                abs(ty) < 0.08f && abs(vty) < 0.6f &&
                abs(sx - 1f) < 0.0012f && abs(vsx) < 0.012f &&
                abs(sy - 1f) < 0.0012f && abs(vsy) < 0.012f &&
                abs(rot) < 0.04f && abs(vrot) < 0.25f &&
                abs(rx) < 0.04f && abs(ry) < 0.04f &&
                abs(tz) < 0.08f

            if (settled) {
                resetImmediate()
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        private fun applyToView() {
            view.translationX = tx
            view.translationY = ty
            view.scaleX = sx.coerceIn(0.76f, 1.28f)
            view.scaleY = sy.coerceIn(0.76f, 1.28f)
            view.rotation = rot.coerceIn(-9f, 9f)
            view.rotationX = rx.coerceIn(-16f, 16f)
            view.rotationY = ry.coerceIn(-16f, 16f)
            view.translationZ = tz.coerceAtLeast(0f)
        }
    }

    private fun attachElasticMessages(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val holder = holderOf(activity)
        val list = activity.findViewById<ViewGroup>(android.R.id.list) ?: return
        list.clipChildren = false

        bindVisibleMessageRows(activity, list)
        if (holder.elasticAttached) return
        holder.elasticAttached = true
        holder.listRef = java.lang.ref.WeakReference(list)

        val rebindRows = Runnable { runCatching { bindVisibleMessageRows(activity, list) } }
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            list.removeCallbacks(rebindRows)
            list.post(rebindRows)
        }

        if (list is AbsListView) {
            val esl = ViewTreeObserver.OnScrollChangedListener {
                runCatching { bindVisibleMessageRows(activity, list) }
            }
            holder.elasticScrollListener = esl
            list.viewTreeObserver.addOnScrollChangedListener(esl)
        }
    }

    private fun bindVisibleMessageRows(activity: Activity, list: ViewGroup) {
        for (i in 0 until list.childCount) {
            bindElasticToRow(activity, list.getChildAt(i))
        }
    }

    private fun bindElasticToRow(activity: Activity, row: View) {
        if (!elasticViews.add(row)) return
        val cfg = readElasticConfig()
        val density = activity.resources.displayMetrics.density
        row.cameraDistance = 5800f * density
        val maxX = dpf(activity, 40f * cfg.stretchScale)
        val maxY = dpf(activity, 26f * cfg.stretchScale)
        val liftZ = dpf(activity, 9f * min(cfg.stretchScale, 1.5f))
        val quickSwipeThreshold = dpf(activity, 26f)
        val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()

        val spring = GelSpringState(row, cfg)
        row.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                spring.resetImmediate()
            }
        })

        var downX = 0f
        var downY = 0f
        var downMs = 0L
        var prevX = 0f
        var prevY = 0f
        var prevMs = 0L
        var velX = 0f
        var velY = 0f
        var active = false
        var gelReady = false
        var gelLocked = false
        var lastDx = 0f
        var lastPull = 0f
        var readyRunnable: Runnable? = null

        fun cancelTimer() {
            readyRunnable?.let { mainHandler.removeCallbacks(it) }
            readyRunnable = null
        }

        row.setOnTouchListener { target, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    prevX = ev.rawX
                    prevY = ev.rawY
                    downMs = SystemClock.uptimeMillis()
                    prevMs = downMs
                    velX = 0f
                    velY = 0f
                    active = true
                    gelReady = false
                    gelLocked = false
                    lastDx = 0f
                    lastPull = 0f

                    target.pivotX = ev.x.coerceIn(0f, target.width.toFloat().coerceAtLeast(1f))
                    target.pivotY = ev.y.coerceIn(0f, target.height.toFloat().coerceAtLeast(1f))

                    val pressJelly = 0.028f * cfg.jellyScale
                    spring.dragging = true
                    spring.targetSx = 1f - pressJelly
                    spring.targetSy = 1f + pressJelly * 0.7f
                    spring.targetTz = liftZ * 0.25f
                    spring.ensureRunning()

                    cancelTimer()
                    val r = Runnable {
                        if (active && !gelLocked) {
                            gelReady = true
                            val readyJelly = 0.038f * cfg.jellyScale
                            spring.targetSx = 1f + readyJelly
                            spring.targetSy = 1f - readyJelly * 0.85f
                            spring.targetTz = liftZ * 0.55f
                            spring.ensureRunning()
                        }
                    }
                    readyRunnable = r
                    mainHandler.postDelayed(r, cfg.holdDelayMs)
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!active) return@setOnTouchListener false
                    val now = SystemClock.uptimeMillis()
                    val dtSec = ((now - prevMs).coerceAtLeast(4L)) / 1000f
                    val instVx = (ev.rawX - prevX) / dtSec
                    val instVy = (ev.rawY - prevY) / dtSec
                    velX = velX * 0.65f + instVx * 0.35f
                    velY = velY * 0.65f + instVy * 0.35f
                    prevX = ev.rawX
                    prevY = ev.rawY
                    prevMs = now

                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    val dist = hypot(dx, dy)
                    val elapsed = now - downMs

                    if (!gelLocked) {
                        if (!gelReady && elapsed < cfg.holdDelayMs + 10L && dx > quickSwipeThreshold && dx > abs(dy) * 1.7f) {
                            active = false
                            cancelTimer()
                            spring.releaseBouncy(0.22f, dx, 0f, 0f)
                            return@setOnTouchListener false
                        }
                        if (!gelReady && abs(dy) > quickSwipeThreshold && abs(dy) > abs(dx) * 1.6f) {
                            active = false
                            cancelTimer()
                            spring.releaseBouncy(0.16f, 0f, 0f, 0f)
                            return@setOnTouchListener false
                        }
                        val engagePull = (gelReady && dist > touchSlop * 0.35f) ||
                            (dx < -touchSlop * 0.85f && abs(dx) > abs(dy))
                        if (engagePull) {
                            gelLocked = true
                            cancelTimer()
                            target.cancelLongPress()
                            target.parent?.requestDisallowInterceptTouchEvent(true)
                            if (cfg.hapticEnabled) {
                                runCatching { target.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
                            }
                        }
                    }

                    if (gelLocked) {
                        val tx = (tanh((dx / (maxX * 1.55f)).toDouble()) * maxX).toFloat()
                        val ty = (tanh((dy / (maxY * 1.75f)).toDouble()) * maxY).toFloat()
                        val pull = (hypot(tx / maxX.coerceAtLeast(1f), ty / maxY.coerceAtLeast(1f))).coerceIn(0f, 1.3f)
                        val domX = (abs(tx) - abs(ty)) / (abs(tx) + abs(ty) + 1f)

                        val deform = 0.135f * cfg.jellyScale * pull * (0.30f + 0.70f * domX)
                        val stretchX = (1f + deform).coerceIn(0.82f, 1.24f)
                        val stretchY = (1f / stretchX).coerceIn(0.80f, 1.22f)

                        spring.dragging = true
                        spring.targetTx = tx
                        spring.targetTy = ty
                        spring.targetSx = stretchX
                        spring.targetSy = stretchY
                        spring.targetRot = (tx / maxX.coerceAtLeast(1f)) * 3.2f * cfg.tiltScale
                        spring.targetRy = (tx / maxX.coerceAtLeast(1f)) * 8.0f * cfg.tiltScale
                        spring.targetRx = -(ty / maxY.coerceAtLeast(1f)) * 6.8f * cfg.tiltScale
                        spring.targetTz = liftZ * (0.45f + 0.55f * min(pull, 1f))
                        spring.ensureRunning()

                        lastDx = dx
                        lastPull = min(pull, 1.2f)
                        return@setOnTouchListener true
                    }
                    false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasLocked = gelLocked
                    active = false
                    gelReady = false
                    gelLocked = false
                    cancelTimer()
                    if (wasLocked) {
                        target.parent?.requestDisallowInterceptTouchEvent(false)
                        if (cfg.hapticEnabled && lastPull > 0.35f) {
                            runCatching { target.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                        }
                        spring.releaseBouncy(lastPull.coerceAtLeast(0.45f), lastDx, velX, velY)
                        return@setOnTouchListener true
                    } else {
                        spring.releaseBouncy(0.28f, lastDx, 0f, 0f)
                        false
                    }
                }
                else -> false
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private object ChatLiquidAgsl {
        private const val ISLAND_SHADER = """
            uniform shader content;
            uniform float2 center;
            uniform float2 halfSize;
            uniform float radius;
            uniform float2 texSize;
            uniform float refractPx;
            uniform float dispersion;
            uniform float bezel;
            uniform float isDark;

            float sdRoundedBox(float2 p, float2 b, float r) {
                float2 q = abs(p) - b + float2(r);
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
            }

            half4 main(float2 fragCoord) {
                float2 p = fragCoord - center;
                float d = sdRoundedBox(p, halfSize, radius);
                if (d > 1.5) {
                    return half4(0.0, 0.0, 0.0, 0.0);
                }
                float alpha = 1.0 - smoothstep(-0.8, 0.7, d);
                float edgeDist = max(-d, 0.0);

                float2 grad = float2(
                    sdRoundedBox(p + float2(1.0, 0.0), halfSize, radius) - sdRoundedBox(p - float2(1.0, 0.0), halfSize, radius),
                    sdRoundedBox(p + float2(0.0, 1.0), halfSize, radius) - sdRoundedBox(p - float2(0.0, 1.0), halfSize, radius)
                );
                float2 n = grad / max(length(grad), 0.0001);
                float rim = 1.0 - smoothstep(0.0, max(bezel, 1.0), edgeDist);
                float rim2 = rim * rim;

                float2 baseCoord = fragCoord - n * (rim2 * refractPx);
                float2 disp = n * (rim2 * dispersion);
                float2 lo = float2(1.0, 1.0);
                float2 hi = max(texSize - float2(1.0, 1.0), lo);

                half4 cR = content.eval(clamp(baseCoord - disp, lo, hi));
                half4 cG = content.eval(clamp(baseCoord, lo, hi));
                half4 cB = content.eval(clamp(baseCoord + disp, lo, hi));
                half3 rgb = half3(cR.r, cG.g, cB.b);

                float2 light1 = normalize(float2(-0.35, -0.94));
                float2 light2 = normalize(float2(0.35, 0.94));
                float rimBand = 1.0 - smoothstep(0.0, max(bezel * 0.48, 2.0), edgeDist);
                float spec1 = pow(max(dot(-n, light1), 0.0), 2.0) * rimBand;
                float spec2 = pow(max(dot(-n, light2), 0.0), 2.8) * rimBand * 0.48;
                float crisp = 1.0 - smoothstep(0.0, 2.2, edgeDist);
                float normY = clamp((p.y + halfSize.y) / max(halfSize.y * 2.0, 1.0), 0.0, 1.0);
                float sheen = pow(1.0 - normY, 2.2) * (isDark > 0.5 ? 0.12 : 0.19);

                half h = half(spec1 * 0.46 + spec2 * 0.26 + crisp * (isDark > 0.5 ? 0.26 : 0.36) + sheen);
                rgb = clamp(rgb + half3(h, h, h), half3(0.0, 0.0, 0.0), half3(1.0, 1.0, 1.0));
                return half4(rgb * half(alpha), half(alpha));
            }
        """

        fun create(): RuntimeShader = RuntimeShader(ISLAND_SHADER)

        fun update(
            shader: Any,
            content: BitmapShader,
            rect: RectF,
            radius: Float,
            density: Float,
            dark: Boolean
        ): Shader {
            val rs = shader as RuntimeShader
            rs.setInputShader("content", content)
            rs.setFloatUniform("center", rect.centerX(), rect.centerY())
            rs.setFloatUniform("halfSize", rect.width() * 0.5f, rect.height() * 0.5f)
            rs.setFloatUniform("radius", min(radius, min(rect.width(), rect.height()) * 0.5f))
            rs.setFloatUniform("texSize", rect.width(), rect.height())
            rs.setFloatUniform("refractPx", 13.0f * density)
            rs.setFloatUniform("dispersion", 2.8f * density)
            rs.setFloatUniform("bezel", 17.5f * density)
            rs.setFloatUniform("isDark", if (dark) 1f else 0f)
            return rs
        }
    }

    private class LiquidIslandDrawable(
        private val target: View,
        private val backdropRoot: ViewGroup,
        private val excludeSet: Set<View>,
        private var radiusPx: Float,
        private var isCircle: Boolean,
        private var tintColor: Int,
        private var dark: Boolean,
        private val density: Float
    ) : Drawable() {

        private val rect = RectF()
        private val edgeRect = RectF()
        private val matrix = Matrix()
        private val backdropPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.60f) })
        }
        private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tintColor }
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.25f * density
        }

        private var agslShader: Any? = null
        private var workBmp: Bitmap? = null
        private var shownBmp: Bitmap? = null
        private var bmpShader: BitmapShader? = null
        private var pixelsBuf: IntArray? = null
        private var tmpBuf: IntArray? = null
        private var lastHash = 0
        private var lastCaptureMs = 0L
        private var lastDrawW = -1
        private var lastDrawH = -1
        private var pending = false
        private var capturing = false
        private var detached = false
        private var observer: ViewTreeObserver? = null
        private val scrollListener = ViewTreeObserver.OnScrollChangedListener { requestCapture() }
        private val captureDelayed = Runnable {
            pending = false
            lastCaptureMs = SystemClock.uptimeMillis()
            capture()
        }
        private val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                detached = false
                attachScrollObserver()
                requestCapture()
            }
            override fun onViewDetachedFromWindow(v: View) {
                detach()
            }
        }

        init {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                agslShader = runCatching { ChatLiquidAgsl.create() }.getOrNull()
            }
        }

        fun updateStyle(newRadiusPx: Float, newIsCircle: Boolean, newTintColor: Int, newDark: Boolean) {
            val changed = radiusPx != newRadiusPx || isCircle != newIsCircle || tintColor != newTintColor || dark != newDark
            radiusPx = newRadiusPx
            isCircle = newIsCircle
            tintColor = newTintColor
            dark = newDark
            tintPaint.color = newTintColor
            if (changed) {
                lastDrawW = -1
                lastDrawH = -1
                lastHash = 0
                invalidateSelf()
            }
            requestCapture()
        }

        private fun attachScrollObserver() {
            observer?.let { if (it.isAlive) it.removeOnScrollChangedListener(scrollListener) }
            observer = target.viewTreeObserver
            observer?.addOnScrollChangedListener(scrollListener)
        }

        fun attach() {
            detached = false
            target.removeOnAttachStateChangeListener(attachListener)
            target.addOnAttachStateChangeListener(attachListener)
            attachScrollObserver()
            target.postDelayed({ if (!detached) capture() }, 120L)
            target.postDelayed({ if (!detached) capture() }, 500L)
        }

        fun detach() {
            detached = true
            pending = false
            target.removeCallbacks(captureDelayed)
            observer?.let { if (it.isAlive) it.removeOnScrollChangedListener(scrollListener) }
            val curVto = target.viewTreeObserver
            if (curVto != null && curVto.isAlive) {
                curVto.removeOnScrollChangedListener(scrollListener)
            }
            observer = null
        }

        fun release() {
            target.removeOnAttachStateChangeListener(attachListener)
            workBmp = null
            shownBmp = null
            bmpShader = null
            pixelsBuf = null
            tmpBuf = null
        }

        fun requestCapture() {
            if (detached) return
            val now = SystemClock.uptimeMillis()
            if (now - lastCaptureMs >= 45L) {
                lastCaptureMs = now
                capture()
            } else if (!pending) {
                pending = true
                target.postDelayed(captureDelayed, 45L)
            }
        }

        private fun collectExcludedAncestors(): Set<View> {
            val set = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
            fun markAncestors(v: View) {
                var p = v.parent
                while (p is View) {
                    set.add(p)
                    if (p === backdropRoot) break
                    p = p.parent
                }
            }
            markAncestors(target)
            for (ex in excludeSet) markAncestors(ex)
            return set
        }

        private fun drawBackdropNode(canvas: Canvas, node: View, excludedAncestors: Set<View>) {
            if (node.visibility != View.VISIBLE || node === target || node in excludeSet) return
            if (node !in excludedAncestors) {
                runCatching { node.draw(canvas) }
                return
            }
            node.background?.let { bg ->
                bg.setBounds(0, 0, node.width, node.height)
                runCatching { bg.draw(canvas) }
            }
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) {
                    val child = node.getChildAt(i)
                    if (child.visibility != View.VISIBLE || child === target || child in excludeSet) continue
                    canvas.save()
                    canvas.translate(
                        child.left - node.scrollX + child.translationX,
                        child.top - node.scrollY + child.translationY
                    )
                    drawBackdropNode(canvas, child, excludedAncestors)
                    canvas.restore()
                }
            }
        }

        private fun capture() {
            if (capturing || detached) return
            try {
                val w = target.width
                val h = target.height
                if (w <= 0 || h <= 0 || !target.isAttachedToWindow) return
                capturing = true

                val scale = 4
                val sw = (w / scale).coerceAtLeast(2)
                val sh = (h / scale).coerceAtLeast(2)
                val bmp = workBmp?.takeIf { it.width == sw && it.height == sh }
                    ?: Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888).also { workBmp = it }

                val canvas = Canvas(bmp)
                canvas.drawColor(if (dark) 0xFF0E141B.toInt() else 0xFFE9EFF5.toInt())

                val tLoc = IntArray(2)
                val rLoc = IntArray(2)
                target.getLocationInWindow(tLoc)
                backdropRoot.getLocationInWindow(rLoc)

                canvas.scale(1f / scale, 1f / scale)
                canvas.translate(-(tLoc[0] - rLoc[0]).toFloat(), -(tLoc[1] - rLoc[1]).toFloat())

                val excludedAncestors = collectExcludedAncestors()
                drawBackdropNode(canvas, backdropRoot, excludedAncestors)

                val needed = sw * sh
                val pixels = pixelsBuf?.takeIf { it.size == needed } ?: IntArray(needed).also { pixelsBuf = it }
                bmp.getPixels(pixels, 0, sw, 0, 0, sw, sh)
                var hash = 1
                var k = 0
                while (k < pixels.size) {
                    hash = 31 * hash + pixels[k]
                    k += 7
                }
                if (hash == lastHash && shownBmp != null) return
                lastHash = hash

                val tmp = tmpBuf?.takeIf { it.size == needed } ?: IntArray(needed).also { tmpBuf = it }
                repeat(2) {
                    boxPass(pixels, tmp, sw, sh, 2, true)
                    boxPass(tmp, pixels, sw, sh, 2, false)
                }
                val out = shownBmp?.takeIf { it.width == sw && it.height == sh }
                    ?: Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888).also { shownBmp = it }
                out.setPixels(pixels, 0, sw, 0, 0, sw, sh)
                bmpShader = BitmapShader(out, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                invalidateSelf()
            } catch (_: Throwable) {
            } finally {
                capturing = false
            }
        }

        private fun boxPass(src: IntArray, dst: IntArray, w: Int, h: Int, rad: Int, horiz: Boolean) {
            val win = rad * 2 + 1
            if (horiz) {
                for (y in 0 until h) {
                    val row = y * w
                    var r = 0; var g = 0; var b = 0
                    for (i in -rad..rad) {
                        val c = src[row + i.coerceIn(0, w - 1)]
                        r += (c ushr 16) and 0xFF; g += (c ushr 8) and 0xFF; b += c and 0xFF
                    }
                    for (x in 0 until w) {
                        dst[row + x] = (0xFF shl 24) or ((r / win) shl 16) or ((g / win) shl 8) or (b / win)
                        val addC = src[row + (x + rad + 1).coerceAtMost(w - 1)]
                        val remC = src[row + (x - rad).coerceAtLeast(0)]
                        r += ((addC ushr 16) and 0xFF) - ((remC ushr 16) and 0xFF)
                        g += ((addC ushr 8) and 0xFF) - ((remC ushr 8) and 0xFF)
                        b += (addC and 0xFF) - (remC and 0xFF)
                    }
                }
            } else {
                for (x in 0 until w) {
                    var r = 0; var g = 0; var b = 0
                    for (i in -rad..rad) {
                        val c = src[i.coerceIn(0, h - 1) * w + x]
                        r += (c ushr 16) and 0xFF; g += (c ushr 8) and 0xFF; b += c and 0xFF
                    }
                    for (y in 0 until h) {
                        dst[y * w + x] = (0xFF shl 24) or ((r / win) shl 16) or ((g / win) shl 8) or (b / win)
                        val addC = src[(y + rad + 1).coerceAtMost(h - 1) * w + x]
                        val remC = src[(y - rad).coerceAtLeast(0) * w + x]
                        r += ((addC ushr 16) and 0xFF) - ((remC ushr 16) and 0xFF)
                        g += ((addC ushr 8) and 0xFF) - ((remC ushr 8) and 0xFF)
                        b += (addC and 0xFF) - (remC and 0xFF)
                    }
                }
            }
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val bw = b.width()
            val bh = b.height()
            if (bw <= 0 || bh <= 0) return
            rect.set(b)
            val rad = if (isCircle) min(rect.width(), rect.height()) * 0.5f
            else min(radiusPx, min(rect.width(), rect.height()) * 0.5f)

            if (bw != lastDrawW || bh != lastDrawH) {
                lastDrawW = bw
                lastDrawH = bh
                sheenPaint.shader = LinearGradient(
                    0f, rect.top, 0f, rect.bottom,
                    if (dark) 0x26FFFFFF else 0x52FFFFFF,
                    0x00FFFFFF,
                    Shader.TileMode.CLAMP
                )
                edgePaint.shader = LinearGradient(
                    0f, rect.top, 0f, rect.bottom,
                    if (dark) 0x64FFFFFF else 0xB2FFFFFF.toInt(),
                    if (dark) 0x1EFFFFFF else 0x32FFFFFF,
                    Shader.TileMode.CLAMP
                )
            }

            val bs = bmpShader
            val bmp = shownBmp
            if (bs != null && bmp != null) {
                matrix.reset()
                matrix.setScale(rect.width() / bmp.width.toFloat(), rect.height() / bmp.height.toFloat())
                bs.setLocalMatrix(matrix)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && agslShader != null) {
                    backdropPaint.shader = ChatLiquidAgsl.update(agslShader!!, bs, rect, rad, density, dark)
                } else {
                    backdropPaint.shader = bs
                }
                canvas.drawRoundRect(rect, rad, rad, backdropPaint)
            }

            canvas.drawRoundRect(rect, rad, rad, tintPaint)
            canvas.drawRoundRect(rect, rad, rad, sheenPaint)

            val inset = edgePaint.strokeWidth * 0.5f
            edgeRect.set(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
            canvas.drawRoundRect(edgeRect, rad, rad, edgePaint)
        }

        override fun setAlpha(alpha: Int) {
            backdropPaint.alpha = alpha
            tintPaint.alpha = alpha
            edgePaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            backdropPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class StaticFrostedPillDrawable(
        private val dark: Boolean,
        private val density: Float
    ) : Drawable() {
        private val rect = RectF()
        private val clipPath = android.graphics.Path()
        private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (dark) Color.argb(176, 24, 30, 38) else Color.argb(198, 232, 238, 245)
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bottomSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.25f * density
        }
        private var lastW = 0
        private var lastH = 0

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            rect.set(b)
            val rad = min(rect.width(), rect.height()) * 0.5f

            if (b.width() != lastW || b.height() != lastH) {
                lastW = b.width()
                lastH = b.height()
                clipPath.reset()
                clipPath.addRoundRect(rect, rad, rad, android.graphics.Path.Direction.CW)

                sheenPaint.shader = LinearGradient(
                    0f, rect.top, 0f, rect.top + rect.height() * 0.48f,
                    if (dark) 0x3AFFFFFF else 0x72FFFFFF,
                    0x00FFFFFF,
                    Shader.TileMode.CLAMP
                )
                bottomSheenPaint.shader = LinearGradient(
                    0f, rect.bottom, 0f, rect.bottom - rect.height() * 0.42f,
                    if (dark) 0x2AFFFFFF else 0x52FFFFFF,
                    0x00FFFFFF,
                    Shader.TileMode.CLAMP
                )
                edgePaint.shader = LinearGradient(
                    0f, rect.top, 0f, rect.bottom,
                    intArrayOf(
                        if (dark) 0x8CFFFFFF.toInt() else 0xCCFFFFFF.toInt(),
                        if (dark) 0x2EFFFFFF else 0x55FFFFFF,
                        if (dark) 0x6AFFFFFF else 0xAAFFFFFF.toInt()
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP
                )
            }

            canvas.save()
            canvas.clipPath(clipPath)

            // 1) Ortasi koyu gri yari saydam cam dolgu
            canvas.drawRoundRect(rect, rad, rad, basePaint)

            // 2) Etrafinda ice dogru yumusakca sonen buzlu beyaz cam halesi (sifir blur/bitmap maliyeti)
            val glowSteps = if (dark) {
                arrayOf(
                    13f to 8,
                    10f to 11,
                    7.5f to 15,
                    5.2f to 20,
                    3.2f to 28,
                    1.6f to 40
                )
            } else {
                arrayOf(
                    13f to 14,
                    10f to 18,
                    7.5f to 24,
                    5.2f to 32,
                    3.2f to 42,
                    1.6f to 58
                )
            }
            for ((dpW, alpha) in glowSteps) {
                glowPaint.strokeWidth = dpW * density
                glowPaint.color = Color.argb(alpha, 255, 255, 255)
                canvas.drawRoundRect(rect, rad, rad, glowPaint)
            }

            // 3) Ust ve alt cam parlama seritleri
            canvas.drawRoundRect(rect, rad, rad, sheenPaint)
            canvas.drawRoundRect(rect, rad, rad, bottomSheenPaint)
            canvas.restore()

            // 4) Keskin dis cam kenar cizgisi
            val inset = edgePaint.strokeWidth * 0.5f
            val er = RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset)
            canvas.drawRoundRect(er, rad, rad, edgePaint)
        }

        override fun setAlpha(alpha: Int) {
            basePaint.alpha = alpha
            edgePaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            basePaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private enum class IosThinIconKind {
        BACK_CHEVRON,
        PLUS,
        CAMERA,
        MORE_HORIZONTAL,
    }

    private class IosThinIconDrawable(
        private val kind: IosThinIconKind,
        private val color: Int,
        private val density: Float,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = this@IosThinIconDrawable.color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 2.0f * density
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = this@IosThinIconDrawable.color
            style = Paint.Style.FILL
        }
        private val path = android.graphics.Path()
        private val rect = RectF()

        override fun getIntrinsicWidth(): Int = (22f * density).toInt()
        override fun getIntrinsicHeight(): Int = (22f * density).toInt()

        override fun draw(canvas: Canvas) {
            val b = bounds
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val s = min(b.width(), b.height()).toFloat().coerceAtLeast(16f * density)

            when (kind) {
                IosThinIconKind.BACK_CHEVRON -> {
                    paint.strokeWidth = 2.25f * density
                    val dx = s * 0.18f
                    val dy = s * 0.32f
                    path.reset()
                    path.moveTo(cx + dx, cy - dy)
                    path.lineTo(cx - dx, cy)
                    path.lineTo(cx + dx, cy + dy)
                    canvas.drawPath(path, paint)
                }
                IosThinIconKind.PLUS -> {
                    paint.strokeWidth = 1.95f * density
                    val arm = s * 0.34f
                    canvas.drawLine(cx - arm, cy, cx + arm, cy, paint)
                    canvas.drawLine(cx, cy - arm, cx, cy + arm, paint)
                }
                IosThinIconKind.CAMERA -> {
                    paint.strokeWidth = 1.65f * density
                    val bw = s * 0.68f
                    val bh = s * 0.48f
                    val top = cy - bh * 0.42f
                    rect.set(cx - bw * 0.5f, top, cx + bw * 0.5f, top + bh)
                    canvas.drawRoundRect(rect, 3.2f * density, 3.2f * density, paint)
                    // Ust vizor cizgisi
                    val bumpW = bw * 0.36f
                    val bumpH = bh * 0.22f
                    path.reset()
                    path.moveTo(cx - bumpW * 0.5f, top)
                    path.lineTo(cx - bumpW * 0.32f, top - bumpH)
                    path.lineTo(cx + bumpW * 0.32f, top - bumpH)
                    path.lineTo(cx + bumpW * 0.5f, top)
                    canvas.drawPath(path, paint)
                    // Lens dairesi
                    canvas.drawCircle(cx, rect.centerY(), bh * 0.25f, paint)
                }
                IosThinIconKind.MORE_HORIZONTAL -> {
                    val r = 1.65f * density
                    val step = 5.4f * density
                    canvas.drawCircle(cx - step, cy, r, fillPaint)
                    canvas.drawCircle(cx, cy, r, fillPaint)
                    canvas.drawCircle(cx + step, cy, r, fillPaint)
                }
            }
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            fillPaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            fillPaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
