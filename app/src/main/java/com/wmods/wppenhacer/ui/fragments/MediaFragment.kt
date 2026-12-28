package com.wmods.wppenhacer.ui.fragments

import android.content.Intent
import android.content.res.Resources
import android.os.Bundle
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.activities.CallRecordingSettingsActivity
import com.wmods.wppenhacer.ui.fragments.base.BasePreferenceFragment
import com.wmods.wppenhacer.xposed.utils.tinyasr.TinyAsrModels
import java.text.Collator

class MediaFragment : BasePreferenceFragment() {
    override fun onResume() {
        super.onResume()
        setDisplayHomeAsUpEnabled(false)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        super.onCreatePreferences(savedInstanceState, rootKey)
        setPreferencesFromResource(R.xml.fragment_media, rootKey)

        findPreference<Preference>("call_recording_settings")?.setOnPreferenceClickListener {
            startActivity(Intent(requireContext(), CallRecordingSettingsActivity::class.java))
            true
        }
        findPreference<Preference>("video_call_screen_rec")?.isEnabled = false
        setupTinyAsrLanguages()
    }

    private fun setupTinyAsrLanguages() {
        val preference = findPreference<MultiSelectListPreference>("tinyasr_languages") ?: return
        val locale = resources.configuration.locales[0]
        val languages = TinyAsrModels.languages
            .map { it to TinyAsrModels.displayName(it, locale) }
            .sortedWith(compareBy(Collator.getInstance(locale)) { it.second })
        preference.entries = languages.map { it.second }.toTypedArray()
        preference.entryValues = languages.map { it.first }.toTypedArray()
        preference.summaryProvider =
            Preference.SummaryProvider<MultiSelectListPreference> { current ->
                val selected = TinyAsrModels.resolveSelection(
                    current.values,
                    Resources.getSystem().configuration.locales[0]
                )
                getString(
                    R.string.tinyasr_languages_sum,
                    selected.joinToString { TinyAsrModels.displayName(it, locale) }
                )
            }
    }
}
