package dev.logit.app

import android.annotation.SuppressLint
import android.app.Activity
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged

// Created by the two activities in code. The form owns a dialog and needs its host window.
@SuppressLint("ViewConstructor")
internal class TrackingForm(private val host: Activity) : LinearLayout(host) {
    init {
        orientation = VERTICAL
    }

    fun field(caption: String, value: String, number: Boolean = false,
        maxLength: Int = if (number) 4 else 80, showLabel: Boolean = true, capitalize: Boolean = false): EditText {
        if (showLabel) addView(host.label(caption, 13f, Theme.muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = host.dp(8) })
        return EditText(host).apply {
            inputType = when {
                number -> InputType.TYPE_CLASS_NUMBER
                capitalize -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                else -> InputType.TYPE_CLASS_TEXT
            }
            setSingleLine(true)
            setText(value)
            contentDescription = caption
            textSize = 15f
            typeface = Theme.regular
            setTextColor(Theme.text)
            host.applyMonochromeCursor(this)
            filters = arrayOf(InputFilter.LengthFilter(maxLength))
            background = Theme.bordered(Theme.bg, Theme.controlBorder, host.dp(10).toFloat(), host.dp(1))
            setPadding(host.dp(12), host.dp(10), host.dp(12), host.dp(10))
            minimumHeight = host.dp(48)
            addView(this, LinearLayout.LayoutParams(-1, -2))
        }
    }

    fun error() = host.label("", 13f, Theme.destructive).also { error ->
        error.visibility = View.GONE
        error.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        error.doAfterTextChanged { error.visibility = if (it.isNullOrBlank()) View.GONE else View.VISIBLE }
        addView(error)
    }

    fun show(title: String, save: String, onSave: (PrettyDialog) -> Unit): PrettyDialog {
        val dialog = PrettyDialog.Builder(host).setTitle(title).setCompact().setView(this)
            .setNegativeButton("Cancel", null).setPositiveButton(save, null).create()
        dialog.setOnShowListener { dialog.getButton(-1).setOnClickListener { onSave(dialog) } }
        dialog.show()
        return dialog
    }
}
