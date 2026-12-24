package io.nekohasekai.sagernet.widget

import android.content.Context
import android.text.InputType
import android.util.AttributeSet
import android.widget.EditText
import android.widget.FrameLayout
import androidx.core.content.res.TypedArrayUtils
import androidx.preference.Preference
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.ktx.USER_AGENT

/**
 * Subscription User-Agent preference with one-tap presets
 * (ClashMeta / sing-box / clash-verge / NekoBox / HiddifyNext / v2ray)
 * plus a custom value dialog. An empty value means the built-in default UA.
 */
class UserAgentPreference
@JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = TypedArrayUtils.getAttr(
        context, R.attr.editTextPreferenceStyle, android.R.attr.editTextPreferenceStyle
    )
) : Preference(context, attrs, defStyle) {

    private val presets: Array<String>
        get() = context.resources.getStringArray(R.array.user_agent_presets)

    private fun currentValue(): String {
        return getPersistedString("").orEmpty()
    }

    private fun saveValue(value: String) {
        val normalized = value.trim()
        if (callChangeListener(normalized)) {
            persistString(normalized)
            notifyChanged()
        }
    }

    override fun onSetInitialValue(defaultValue: Any?) {
        getPersistedString((defaultValue as? String).orEmpty())
    }

    override fun getSummary(): CharSequence? {
        val value = currentValue()
        return value.ifBlank { USER_AGENT }
    }

    override fun onClick() {
        super.onClick()
        val entries = presets + context.getString(R.string.user_agent_custom)
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.subscription_user_agent)
            .setItems(entries) { _, which ->
                if (which < presets.size) {
                    saveValue(presets[which])
                } else {
                    showCustomDialog()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showCustomDialog() {
        val padding = (16 * context.resources.displayMetrics.density).toInt()
        val editText = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            hint = context.getString(R.string.user_agent_hint)
            setText(currentValue().ifBlank { USER_AGENT })
            setSelection(text.length)
        }
        val container = FrameLayout(context).apply {
            setPadding(padding, padding / 2, padding, 0)
            addView(editText)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.user_agent_custom_title)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                saveValue(editText.text?.toString().orEmpty())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

}
