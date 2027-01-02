package dev.tvapkpush

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

internal class AppUi(val activity: Activity) {
    val wide get() = activity.resources.configuration.let { it.screenHeightDp < 480 && it.screenWidthDp >= 520 }
    fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    fun weight() = LinearLayout.LayoutParams(0, -2, 1f)
    fun fill() = LinearLayout.LayoutParams(-1, 0, 1f)

    fun panel(body: LinearLayout, controls: LinearLayout, content: View) {
        if (wide) {
            body.orientation = LinearLayout.HORIZONTAL
            val options = ScrollView(activity).apply { addView(controls) }
            body.addView(options, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(16) })
            body.addView(content, LinearLayout.LayoutParams(0, -1, 1.1f))
        } else {
            body.addView(controls, margin())
            body.addView(content, fill())
        }
    }
    fun margin(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = dp(top)
        bottomMargin = dp(bottom)
    }
    fun dp(value: Int) = (activity.resources.displayMetrics.density * value).toInt()
    fun rounded(color: Int = AppPalette.SURFACE, radius: Int = 14) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    fun ripple(color: Int = Color.TRANSPARENT, radius: Int = 14) =
        RippleDrawable(ColorStateList.valueOf(0x18007AFF), rounded(color, radius), rounded(Color.WHITE, radius))

    fun icon(kind: UiIcon.Kind, color: Int) = ImageView(activity).apply {
        setImageDrawable(UiIcon(kind, color))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun tile(kind: UiIcon.Kind, color: Int) = icon(kind, Color.WHITE).apply {
        setPadding(dp(5), dp(5), dp(5), dp(5))
        background = rounded(color, 8)
        layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
    }

    fun insetGroup() = column().apply {
        background = rounded(Color.WHITE, 16)
        clipToOutline = true
    }

    fun separator(group: LinearLayout, start: Int = 56) {
        if (group.childCount == 0) return
        group.addView(View(activity).apply { setBackgroundColor(AppPalette.LINE) },
            margin().apply { height = 1; marginStart = dp(start) })
    }

    fun menuAction(group: LinearLayout, title: String, kind: UiIcon.Kind, destructive: Boolean = false, action: () -> Unit) {
        separator(group)
        val color = if (destructive) AppPalette.DANGER else AppPalette.BLUE
        group.addView(button(title, action = action).apply {
            setTextColor(if (destructive) color else AppPalette.INK)
            textSize = 16f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            minimumHeight = dp(50)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = ripple(radius = 0)
            compoundDrawablePadding = dp(18)
            setCompoundDrawablesRelative(UiIcon(kind, color).apply { setBounds(0, 0, dp(22), dp(22)) }, null, null, null)
        }, margin())
    }

    fun iconButton(kind: UiIcon.Kind, description: String, action: (View) -> Unit) = ImageButton(activity).apply {
        setImageDrawable(UiIcon(kind, AppPalette.SECONDARY))
        setPadding(dp(11), dp(11), dp(11), dp(11))
        background = ripple(radius = 22)
        contentDescription = description
        setOnClickListener { action(it) }
    }

    fun header(title: String, description: String, kind: UiIcon.Kind = UiIcon.Kind.MORE, action: (View) -> Unit) = row().apply {
        val compact = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        addView(label(title, if (compact) 26 else 32, AppPalette.INK, true), weight())
        addView(iconButton(kind, description, action), LinearLayout.LayoutParams(dp(44), dp(44)))
    }

    fun label(value: String, size: Int = 13, color: Int = AppPalette.SECONDARY, medium: Boolean = false) = TextView(activity).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        typeface = Typeface.create(if (medium) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        includeFontPadding = false
    }

    fun button(title: String, primary: Boolean = false, action: () -> Unit) = Button(activity).apply {
        text = title
        isAllCaps = false
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(if (primary) Color.WHITE else AppPalette.BLUE, if (primary) 0x99FFFFFF.toInt() else AppPalette.SECONDARY)))
        val inset = dp(if (resources.configuration.fontScale > 1.3f) 8 else 12)
        setPadding(inset, dp(10), inset, dp(10))
        stateListAnimator = null
        minHeight = dp(44)
        minimumHeight = dp(44)
        minWidth = dp(44)
        minimumWidth = dp(44)
        background = ripple(if (primary) AppPalette.BLUE else Color.TRANSPARENT)
        setOnClickListener { action() }
    }

    fun segments(vararg titles: String, select: (Int) -> Unit) = row().apply {
        background = rounded(AppPalette.LINE, 10)
        setPadding(dp(3), dp(3), dp(3), dp(3))
        fun mark(selected: Int) {
            for (index in 0 until childCount) {
                val option = getChildAt(index) as Button
                option.isSelected = index == selected
                option.setTextColor(if (option.isSelected) AppPalette.INK else AppPalette.SECONDARY)
                option.background = ripple(if (option.isSelected) Color.WHITE else Color.TRANSPARENT, 8)
            }
        }
        titles.forEachIndexed { index, title ->
            addView(button(title) { mark(index); select(index) }.apply {
                textSize = 14f
                setPadding(dp(4), dp(6), dp(4), dp(6))
                minimumHeight = dp(34)
                minHeight = dp(34)
            }, weight())
        }
        mark(0)
    }

    fun field(placeholder: String) = EditText(activity).apply {
        hint = placeholder
        contentDescription = placeholder
        textSize = 15f
        setTextColor(AppPalette.INK)
        setHintTextColor(AppPalette.SECONDARY)
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        isSaveEnabled = false
        importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
        background = rounded()
        setPadding(dp(12), dp(13), dp(12), dp(13))
    }

    fun watch(field: EditText, action: () -> Unit) {
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { action() }
        })
    }

    fun searchBox(field: EditText, clearDescription: String) = row().apply {
        background = rounded()
        setPadding(dp(14), 0, dp(4), 0)
        addView(icon(UiIcon.Kind.SEARCH, AppPalette.SECONDARY),
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
        field.background = null
        field.setPadding(0, dp(12), 0, dp(12))
        addView(field, weight())
        val clear = iconButton(UiIcon.Kind.CLOSE, clearDescription) {
            field.text.clear()
            field.requestFocus()
        }.apply {
            visibility = View.GONE
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        addView(clear, LinearLayout.LayoutParams(dp(44), dp(44)))
        watch(field) { clear.visibility = if (field.text.isEmpty()) View.GONE else View.VISIBLE }
    }

    fun copy(text: String) {
        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ADB", text))
        toast("已复制")
    }

    fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_SHORT).show()
}
