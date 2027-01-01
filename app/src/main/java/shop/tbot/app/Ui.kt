package shop.tbot.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/**
 * The app's building blocks. Sizes: 4dp grid, cards 20dp round with 20dp inside, controls 12dp round,
 * text 24/16/14/12sp. Depth comes from surface colour only. Times: 150ms feedback, 250ms travel.
 */
class Ui(private val c: Context) {
    companion object {
        /** Fast start, soft landing. */
        val TRAVEL = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    }

    fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
    fun color(id: Int) = c.getColor(id)
    val medium: Typeface = Typeface.create(Typeface.DEFAULT, 500, false)

    fun column() = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    fun round(fill: Int, radius: Int) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(radius).toFloat() }

    fun text(s: CharSequence, size: Float, colorId: Int = R.color.ink, strong: Boolean = false) = TextView(c).apply {
        text = s; textSize = size; setTextColor(color(colorId))
        if (strong) typeface = medium
    }

    fun card(parent: LinearLayout, top: Int = 12): LinearLayout = column().also {
        it.background = round(color(R.color.card), 20)
        it.setPadding(dp(20), dp(8), dp(20), dp(8))
        parent.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) })
    }

    fun heading(parent: LinearLayout, s: String) = parent.addView(
        text(s, 14f, R.color.ink_soft, true).apply { isAccessibilityHeading = true },
        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(28); marginStart = dp(20) })

    private fun pressable(v: View) {
        v.setOnTouchListener { _, e ->
            val to = when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> 0.96f
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 1f
                else -> return@setOnTouchListener false
            }
            if (v.isEnabled) v.animate().scaleX(to).scaleY(to).setDuration(150).setInterpolator(DecelerateInterpolator()).start()
            false
        }
    }

    fun button(s: String, primary: Boolean, go: () -> Unit) = Button(c).apply {
        text = s; isAllCaps = false; textSize = 16f; typeface = medium
        stateListAnimator = null; minHeight = dp(if (primary) 56 else 48)
        setPadding(dp(16), dp(8), dp(16), dp(8))
        setTextColor(color(if (primary) R.color.on_leaf else R.color.ink))
        val shape = round(color(if (primary) R.color.leaf else R.color.ground), 12)
        background = RippleDrawable(ColorStateList.valueOf(0x33888888), shape, null)
        pressable(this)
        setOnClickListener { go() }
    }

    fun twoLines(title: String, sub: String): CharSequence {
        if (sub.isEmpty()) return title
        val t = SpannableStringBuilder(title).append('\n')
        val at = t.length
        t.append(sub)
        t.setSpan(ForegroundColorSpan(color(R.color.ink_soft)), at, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        t.setSpan(RelativeSizeSpan(0.875f), at, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return t
    }

    private fun pill(id: Int, w: Int, h: Int) = round(color(id), h / 2).apply { setSize(dp(w), dp(h)) }
    // not an InsetDrawable: Switch reads its inset as padding and stretches the knob over it
    private fun knob(id: Int) = LayerDrawable(arrayOf<Drawable>(pill(id, 24, 24))).apply { setLayerInset(0, dp(4), dp(4), dp(4), dp(4)) }
    private fun onOff(on: Drawable, off: Drawable) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_checked), on); addState(intArrayOf(), off)
    }

    fun toggle(title: String, sub: String, on: Boolean, change: (Boolean) -> Unit) = Switch(c).apply {
        text = twoLines(title, sub); textSize = 16f; setTextColor(color(R.color.ink))
        setLineSpacing(0f, 1.1f)
        minHeight = dp(64); setPadding(0, dp(10), 0, dp(10)); switchPadding = dp(16)
        trackDrawable = onOff(pill(R.color.leaf, 52, 32), pill(R.color.tile_wait, 52, 32))
        thumbDrawable = onOff(knob(R.color.on_leaf), knob(R.color.ink_soft))
        background = RippleDrawable(ColorStateList.valueOf(0x33888888), null, round(-1, 12))
        isChecked = on
        setOnCheckedChangeListener { _, v -> change(v) }
    }

    /** Tap the text for the task's page, or the switch to turn it on or off. */
    fun taskRow(title: String, sub: String, on: Boolean, change: (Boolean) -> Unit, open: () -> Unit) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(text(twoLines(title, sub), 16f).apply {
            tag = "text"; setLineSpacing(0f, 1.1f); gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(68); setPadding(0, dp(10), dp(8), dp(10))
            val arrow = c.getDrawable(R.drawable.chevron)!!.mutate().apply { setTint(color(R.color.ink_soft)) }
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, arrow, null)
            compoundDrawablePadding = dp(8)
            background = RippleDrawable(ColorStateList.valueOf(0x33888888), null, round(-1, 12))
            setOnClickListener { open() }
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(toggle("", "", on, change).apply {
            tag = "switch"; contentDescription = title; minWidth = dp(64); gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
    }

    fun back(label: String, go: () -> Unit) = text(label, 16f, R.color.leaf, true).apply {
        gravity = Gravity.CENTER_VERTICAL; minWidth = dp(48); setPadding(0, 0, dp(16), 0)
        val arrow = c.getDrawable(R.drawable.back)!!.mutate().apply { setTint(color(R.color.leaf)) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(arrow, null, null, null)
        contentDescription = "Back to $label"
        background = RippleDrawable(ColorStateList.valueOf(0x33888888), null, round(-1, 12))
        setOnClickListener { go() }
    }

    /** A choice with its place in the order, 0 when it is not chosen. */
    fun ranked(title: String, place: Int, go: () -> Unit) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(56)
        background = RippleDrawable(ColorStateList.valueOf(0x33888888), null, round(-1, 12))
        addView(text(title, 16f, strong = place > 0), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(text(if (place > 0) "$place" else "", 14f, R.color.on_leaf, true).apply {
            gravity = Gravity.CENTER
            background = round(color(if (place > 0) R.color.leaf else R.color.tile_wait), 14)
        }, LinearLayout.LayoutParams(dp(28), dp(28)))
        contentDescription = if (place > 0) "$title, number $place" else "$title, not chosen"
        setOnClickListener { go() }
    }

    fun field(parent: LinearLayout, label: String, hint: String, secret: Boolean): EditText {
        val f = EditText(c).apply {
            id = View.generateViewId()
            textSize = 16f; setTextColor(color(R.color.ink)); setSingleLine(); minimumHeight = dp(52) // setSingleLine clears minHeight
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = round(color(R.color.ground), 12).apply { setStroke(dp(1), color(R.color.ink_soft)) }
            inputType = InputType.TYPE_CLASS_TEXT or
                if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            typeface = Typeface.DEFAULT
            setAutofillHints(hint)
            filters = arrayOf(InputFilter.LengthFilter(if (secret) 128 else 24))
        }
        parent.addView(text(label, 14f, R.color.ink, true).apply { labelFor = f.id },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12); bottomMargin = dp(6) })
        parent.addView(f, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return f
    }

    /** A setting that opens a list. The chevron and the value show that it can be tapped. */
    fun choice(title: String, value: String, go: (TextView) -> Unit) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(64)
        background = RippleDrawable(ColorStateList.valueOf(0x33888888), null, round(-1, 12))
        addView(text(title, 16f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val v = text(value, 16f, R.color.leaf, true).apply { gravity = Gravity.END }
        addView(v, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(16) })
        addView(text("›", 20f, R.color.ink_soft).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        setOnClickListener { go(v) }
    }
}
