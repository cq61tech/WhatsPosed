package com.wmods.wppenhacer.xposed.features.general

import android.content.Intent
import android.content.SharedPreferences
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.net.toUri
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.utils.HomeButton
import android.app.Activity
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.components.AlertDialogWpp
import com.wmods.wppenhacer.xposed.features.customization.ThemeCoordinator
import com.wmods.wppenhacer.xposed.features.others.MenuHome
import com.wmods.wppenhacer.xposed.utils.DesignUtils
import com.wmods.wppenhacer.xposed.utils.Utils

class NewChat(loader: ClassLoader, preferences: SharedPreferences) : Feature(loader, preferences) {

    override fun doHook() {
        if (!xprefs.getBoolean("newchat", true)) return

        MenuHome.addQuickTool { activity ->
            MenuHome.QuickToolEntry(
                id = "new_chat",
                order = 40,
                title = activity.getString(R.string.new_chat),
                subtitle = activity.getString(R.string.quick_tools_new_chat_sum),
                icon = DesignUtils.getDrawableByName("vec_ic_chat_add"),
                active = null,
                onClick = { showNewChatDialog(activity) }
            )
        }
        if (ThemeCoordinator.isIos27(xprefs) && xprefs.getBoolean("ios27_header_search", true)) return
        MenuHome.addMenuItem(HomeButton.NEW_CHAT) { menu, activity ->
            val item = menu.add(0, 0, 0, R.string.new_chat)
            item.icon = DesignUtils.getDrawableByName("vec_ic_chat_add")
            item.setOnMenuItemClickListener {
                val view = LinearLayout(activity)
                view.gravity = Gravity.CENTER
                view.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
                val edt = EditText(view.context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        1.0f
                    )
                    inputType = InputType.TYPE_CLASS_PHONE
                    transformationMethod = null
                    setHint(R.string.number_with_country_code)
                    view.addView(this)
                }


                AlertDialogWpp(activity)
                    .setTitle(activity.getString(R.string.new_chat))
                    .setView(view)
                    .setPositiveButton(
                        activity.getString(R.string.message)
                    ) { _, _ ->
                        val number = edt.text.toString()
                        val numberFomatted =
                            number.replace("[+\\-()/\\s]".toRegex(), "")
                        val intent = Intent(Intent.ACTION_VIEW)
                        intent.data = ("https://wa.me/$numberFomatted").toUri()
                        intent.setPackage(Utils.application.packageName)
                        activity.startActivity(intent)
                    }
                    .setNegativeButton(activity.getString(R.string.cancel), null)
                    .show()
                true
            }
            item
        }
    }

    private fun showNewChatDialog(activity: Activity) {
        val view = LinearLayout(activity)
        view.gravity = Gravity.CENTER
        view.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
        val edt = EditText(view.context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT,
                1.0f
            )
            inputType = InputType.TYPE_CLASS_PHONE
            transformationMethod = null
            setHint(R.string.number_with_country_code)
            view.addView(this)
        }

        AlertDialogWpp(activity)
            .setTitle(activity.getString(R.string.new_chat))
            .setView(view)
            .setPositiveButton(
                activity.getString(R.string.message)
            ) { _, _ ->
                val number = edt.text.toString()
                val numberFormatted = number.replace(Regex("""[+\-()/\s]"""), "")
                val intent = Intent(Intent.ACTION_VIEW)
                intent.data = ("https://wa.me/$numberFormatted").toUri()
                intent.setPackage(Utils.application.packageName)
                activity.startActivity(intent)
            }
            .setNegativeButton(activity.getString(R.string.cancel), null)
            .show()
    }

    public override fun getPluginName(): String {
        return "New Chat"
    }
}
