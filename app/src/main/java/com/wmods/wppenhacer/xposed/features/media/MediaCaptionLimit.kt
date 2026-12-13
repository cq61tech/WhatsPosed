package com.wmods.wppenhacer.xposed.features.media

import android.app.Activity
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.text.InputFilter
import android.view.View
import android.widget.EditText
import android.widget.TextView
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hookAll
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.utils.Utils

class MediaCaptionLimit(classLoader: ClassLoader, preferences: SharedPreferences) :
    Feature(classLoader, preferences) {

    override fun doHook() {
        if (!xprefs.getBoolean("remove_caption_limit", false)) return

        TextView::class.java.resolve().method {
            name = "setFilters"
        }.hookAll {
            before {
                val editText = instance as? EditText ?: return@before
                if (args.isEmpty()) return@before
                val rawFilters = args[0] as? Array<*> ?: return@before
                if (rawFilters.isEmpty()) return@before
                if (!isCaptionInput(editText)) return@before

                val inputFilters = rawFilters.filterIsInstance<InputFilter>()
                if (inputFilters.isEmpty()) return@before

                val kept = inputFilters.filterNot { isCaptionLengthFilter(it) }
                if (kept.size != inputFilters.size) {
                    logDebug("Removed ${inputFilters.size - kept.size} caption length filter(s) on ${editText.javaClass.simpleName}")
                    args[0] = kept.toTypedArray()
                    hideCounterView(editText)
                }
            }
        }
    }

    private fun isCaptionInput(editText: EditText): Boolean {
        val resName = runCatching {
            if (editText.id != View.NO_ID) editText.resources.getResourceEntryName(editText.id) else ""
        }.getOrDefault("")
        if (resName.contains("caption", ignoreCase = true)) return true

        val activityName = findActivityName(editText)
            ?: WppCore.getCurrentActivity()?.javaClass?.name.orEmpty()
        return activityName.contains("MediaComposer", ignoreCase = true) ||
            activityName.contains("StatusComposer", ignoreCase = true) ||
            activityName.contains("DocumentPreview", ignoreCase = true) ||
            activityName.contains("Caption", ignoreCase = true)
    }

    private fun findActivityName(view: View): String? {
        var ctx = view.context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx.javaClass.name
            ctx = ctx.baseContext
        }
        return null
    }

    private fun isCaptionLengthFilter(filter: InputFilter): Boolean {
        if (filter is InputFilter.LengthFilter) {
            val max = runCatching { filter.max }.getOrDefault(-1)
            return max in 700..1024
        }

        val clsName = filter.javaClass.name
        if (clsName.startsWith("android.")) return false

        var clazz: Class<*>? = filter.javaClass
        while (clazz != null && clazz != Any::class.java) {
            for (field in clazz.declaredFields) {
                val type = field.type
                if (type == Int::class.javaPrimitiveType || type == Int::class.javaObjectType) {
                    val value = runCatching {
                        field.isAccessible = true
                        (field.get(filter) as? Number)?.toInt()
                    }.getOrNull()
                    if (value == 1024 || value == 700) {
                        return true
                    }
                }
            }
            clazz = clazz.superclass
        }
        return false
    }

    private fun hideCounterView(editText: EditText) {
        editText.post {
            runCatching {
                val counterId = Utils.getID("counter", "id")
                if (counterId > 0) {
                    editText.rootView?.findViewById<View>(counterId)?.visibility = View.GONE
                }
            }
        }
    }

    override fun getPluginName(): String = "Media Caption Limit"
}
