package com.wmods.wppenhacer.xposed.features.general

import android.content.SharedPreferences
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import java.util.Locale

class WhatsAppPlusSpoof(classLoader: ClassLoader, preferences: SharedPreferences) :
    Feature(classLoader, preferences) {

    companion object {
        const val PREF_ENABLED = "wa_plus_spoof"
        const val PREF_ALL = "wa_plus_spoof_all"
        const val PREF_APP_THEMES = "wa_plus_spoof_app_themes"
        const val PREF_APP_ICONS = "wa_plus_spoof_app_icons"
        const val PREF_STICKERS = "wa_plus_spoof_stickers"
        const val PREF_OTHER = "wa_plus_spoof_other"
        const val PREF_WARNING_DISMISSED = "wa_plus_spoof_warning_dismissed"
    }

    override fun doHook() {
        if (!xprefs.getBoolean(PREF_ENABLED, false)) return

        val methods = runCatching {
            Unobfuscator.loadWhatsAppPlusCheckMethods(classLoader)
        }.onFailure {
            logDebug("WhatsApp Plus entitlement lookup failed", it)
        }.getOrNull().orEmpty()

        if (methods.isEmpty()) {
            logDebug("WhatsApp Plus entitlement methods not found in this WhatsApp build")
            return
        }

        methods.forEach { method ->
            method.hook {
                before {
                    if (shouldSpoofFeature(args.getOrNull(0))) {
                        result = true
                    }
                }
            }
        }
        logDebug("Hooked ${methods.size} WhatsApp Plus entitlement method(s)")
    }

    private fun shouldSpoofFeature(featureObj: Any?): Boolean {
        if (xprefs.getBoolean(PREF_ALL, true)) return true
        val name = (featureObj as? Enum<*>)?.name ?: featureObj?.toString() ?: return false
        return when (name.uppercase(Locale.ROOT)) {
            "APP_THEMES" -> xprefs.getBoolean(PREF_APP_THEMES, true)
            "APP_ICONS" -> xprefs.getBoolean(PREF_APP_ICONS, true)
            "STICKERS" -> xprefs.getBoolean(PREF_STICKERS, true)
            else -> xprefs.getBoolean(PREF_OTHER, true)
        }
    }

    override fun getPluginName(): String = "WhatsApp Plus Spoof"
}
