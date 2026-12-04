package com.wmods.wppenhacer.preference

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import androidx.preference.PreferenceViewHolder
import com.wmods.wppenhacer.R
import rikka.material.preference.MaterialSwitchPreference

class ReactionHistorySwitchPreference : MaterialSwitchPreference {

    var onOpenDetails: (() -> Unit)? = null

    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)
    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(
        context,
        attrs,
        defStyleAttr
    )

    override fun setChecked(checked: Boolean) {
        super.setChecked(checked)
        syncSummary(checked)
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        syncSummary(isChecked)

        val widgetFrame = holder.findViewById(android.R.id.widget_frame) as? ViewGroup ?: return
        val switchView = findCompoundButton(widgetFrame) ?: return

        switchView.setOnCheckedChangeListener(null)
        switchView.isChecked = isChecked
        switchView.isClickable = true
        switchView.isFocusable = true
        switchView.setOnCheckedChangeListener { buttonView, newValue ->
            if (newValue == isChecked) return@setOnCheckedChangeListener
            if (callChangeListener(newValue)) {
                isChecked = newValue
            } else {
                buttonView.isChecked = isChecked
            }
        }
    }

    override fun onClick() {
        if (isChecked) {
            onOpenDetails?.invoke()
        } else if (callChangeListener(true)) {
            isChecked = true
        }
    }

    private fun syncSummary(checked: Boolean) {
        summary = context.getString(
            if (checked) R.string.reaction_history_sum_on else R.string.reaction_history_sum_off
        )
    }

    private fun findCompoundButton(view: View): CompoundButton? {
        if (view is CompoundButton) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findCompoundButton(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }
}
