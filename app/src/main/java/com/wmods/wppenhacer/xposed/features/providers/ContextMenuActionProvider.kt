package com.wmods.wppenhacer.xposed.features.providers

import android.app.Activity
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import androidx.annotation.DrawableRes
import androidx.core.view.children
import com.google.android.material.button.MaterialButton
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hookAll
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.core.components.FMessageWpp
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import com.wmods.wppenhacer.xposed.utils.DesignUtils
import com.wmods.wppenhacer.xposed.utils.ModuleContextWrapper
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.TextView
import com.wmods.wppenhacer.xposed.features.customization.ThemeCoordinator
import com.wmods.wppenhacer.xposed.utils.Utils
import java.util.concurrent.CopyOnWriteArraySet
import com.google.android.material.R as MaterialR

class ContextMenuActionProvider(
    classLoader: ClassLoader,
    xprefs: SharedPreferences
) : Feature(classLoader, xprefs) {

    fun interface Provider {
        fun createAction(
            activity: Activity,
            popupWindow: PopupWindow,
            fMessage: FMessageWpp
        ): ContextMenuAction?
    }

    data class ContextMenuAction(
        val title: String,
        @param:DrawableRes val icon: Int = -1,
        val autoDismiss: Boolean = true,
        val onClick: () -> Unit
    )

    companion object {
        private val providers = CopyOnWriteArraySet<Provider>()

        fun register(provider: Provider) {
            providers += provider
        }

        fun unregister(provider: Provider) {
            providers -= provider
        }
    }

    override fun doHook() {
        val popupWindowMessage = Unobfuscator.loadPopupWindowMessageClass(classLoader)
        popupWindowMessage.resolve().constructor { }.hookAll {
            after {
                if (providers.isEmpty()) return@after
                val activity = WppCore.getCurrentActivity() ?: run {
                    return@after
                }
                val mainPopupWindow = instance as PopupWindow
                val viewGroup = mainPopupWindow.contentView as ViewGroup

                val fMessageObj = args.filterIsInstance(FMessageWpp.TYPE).first()
                val fMessage = FMessageWpp(fMessageObj)

                val actions = mutableListOf<ContextMenuAction>()
                for (provider in providers) {
                    try {
                        provider.createAction(activity, mainPopupWindow, fMessage)?.let { actions.add(it) }
                    } catch (e: Exception) {
                        logDebug(e)
                    }
                }
                if (actions.isEmpty()) return@after

                val layout =
                    viewGroup.findViewById<LinearLayout>(Utils.getID("reactions_tray_layout", "id"))
                        ?: return@after

                val isIos27 = ThemeCoordinator.isIos27(xprefs)
                if (isIos27) {
                    // iOS 27: Tepki tepsisine HIC dokunma! Popup icerigini dikey bir sarmalayiciya alip
                    // aksiyon ciplerini en altta ayri ve cakismasiz cam serit olarak goster.
                    val dp = { v: Float -> Utils.dipToPixels(v) }
                    val row = LinearLayout(viewGroup.context).apply {
                        tag = "wp_ios27_ctx_actions_row"
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
                    }
                    val dark = (activity.resources.configuration.uiMode and
                        android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                        android.content.res.Configuration.UI_MODE_NIGHT_YES
                    val pillFill = if (dark) 0xD9222429.toInt() else 0xF0FFFFFF.toInt()
                    val pillStroke = if (dark) 0x3DFFFFFF else 0x24000000
                    val pillText = if (dark) Color.WHITE else Color.BLACK

                    for (action in actions) {
                        val chip = TextView(viewGroup.context).apply {
                            tag = "wp_ios27_ctx_chip"
                            text = action.title
                            setTextColor(pillText)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            gravity = Gravity.CENTER
                            setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = dp(18f).toFloat()
                                setColor(pillFill)
                                setStroke(dp(1f).coerceAtLeast(1), pillStroke)
                            }
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply {
                                marginEnd = dp(6f)
                            }
                            isClickable = true
                            isFocusable = true
                            setOnClickListener {
                                if (action.autoDismiss) {
                                    runCatching { mainPopupWindow.dismiss() }
                                }
                                action.onClick()
                            }
                        }
                        row.addView(chip)
                    }

                    val hScroll = HorizontalScrollView(viewGroup.context).apply {
                        tag = "wp_ios27_ctx_scroll"
                        isHorizontalScrollBarEnabled = false
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            topMargin = dp(8f)
                            gravity = Gravity.CENTER_HORIZONTAL
                        }
                        addView(row)
                    }

                    val wrapper = LinearLayout(viewGroup.context).apply {
                        tag = "wp_ios27_popup_wrapper"
                        orientation = LinearLayout.VERTICAL
                        clipChildren = false
                        clipToPadding = false
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    }
                    (viewGroup.parent as? ViewGroup)?.removeView(viewGroup)
                    wrapper.addView(
                        viewGroup,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                    )
                    wrapper.addView(hScroll)
                    mainPopupWindow.contentView = wrapper
                    return@after
                }

                layout.orientation = LinearLayout.VERTICAL
                        val parentItems = layout.children.toList()
                        layout.removeAllViews()
                        val emojiRow = LinearLayout(viewGroup.context).apply {
                            tag = "wp_ios27_emoji_row"
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            parentItems.forEach { addView(it) }
                        }
                        layout.addView(emojiRow)
                        layout
                    }

                    val row = LinearLayout(viewGroup.context).apply {
                        tag = "wp_ios27_ctx_actions_row"
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
                    }
                    val dark = (activity.resources.configuration.uiMode and
                        android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                        android.content.res.Configuration.UI_MODE_NIGHT_YES
                    val pillFill = if (dark) 0xCC26282E.toInt() else 0xEBFFFFFF.toInt()
                    val pillStroke = if (dark) 0x45FFFFFF else 0x26000000
                    val pillText = if (dark) Color.WHITE else Color.BLACK

                    for (action in actions) {
                        val chip = TextView(viewGroup.context).apply {
                            tag = "wp_ios27_ctx_chip"
                            text = action.title
                            setTextColor(pillText)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                            gravity = Gravity.CENTER
                            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = dp(18f).toFloat()
                                setColor(pillFill)
                                setStroke(dp(1f).coerceAtLeast(1), pillStroke)
                            }
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply {
                                marginEnd = dp(6f)
                            }
                            isClickable = true
                            isFocusable = true
                            setOnClickListener {
                                if (action.autoDismiss) {
                                    runCatching { mainPopupWindow.dismiss() }
                                }
                                action.onClick()
                            }
                        }
                        row.addView(chip)
                    }

                    val hScroll = HorizontalScrollView(viewGroup.context).apply {
                        tag = "wp_ios27_ctx_scroll"
                        isHorizontalScrollBarEnabled = false
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            topMargin = dp(6f)
                        }
                        addView(row)
                    }
                    val insertIdx = if (targetHost === parent) (parent.indexOfChild(layout) + 1) else targetHost.childCount
                    targetHost.addView(hScroll, insertIdx)
                    return@after
                }

                layout.orientation = LinearLayout.VERTICAL
                val parentItems = layout.children.toList()
                layout.removeAllViews()
                val newLLContainer = LinearLayout(viewGroup.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    parentItems.forEach {
                        addView(it)
                    }
                }
                layout.addView(newLLContainer)
                val buttonLayout = LinearLayout(viewGroup.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                val scrollView = ScrollView(viewGroup.context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    addView(buttonLayout)
                }
                layout.addView(scrollView)

                for (action in actions) {
                    val button = buildActionPill(
                        activity = activity,
                        action = action,
                        onActionClick = {
                            if (action.autoDismiss) {
                                runCatching { mainPopupWindow.dismiss() }
                            }
                            action.onClick()
                        }
                    )
                    buttonLayout.addView(button)
                }
            }
        }
    }

    private fun buildActionPill(
        activity: Activity,
        action: ContextMenuAction,
        onActionClick: () -> Unit
    ): MaterialButton {
        val ctx = ModuleContextWrapper(activity)
        val textColor = DesignUtils.getPrimaryTextColor()
        val strokeColor =
            Color.argb(80, Color.red(textColor), Color.green(textColor), Color.blue(textColor))
        return MaterialButton(
            ctx, null, MaterialR.attr.materialButtonOutlinedStyle
        ).apply {
            text = action.title
            if (action.icon != -1) {
                setIconResource(action.icon)
            }
            setTextColor(textColor)
            setStrokeColor(ColorStateList.valueOf(strokeColor))
            cornerRadius = Utils.dipToPixels(50f)
            setOnClickListener { onActionClick() }
        }
    }

    override fun getPluginName(): String = "ContextMenuActionProvider"
}
