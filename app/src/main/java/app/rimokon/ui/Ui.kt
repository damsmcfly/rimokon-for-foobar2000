package app.rimokon.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import app.rimokon.Player
import app.rimokon.R
import app.rimokon.Settings
import app.rimokon.core.Colors
import app.rimokon.core.Playback

const val FILL = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/** Space at the sides of the screen, in dp. Icons have as much air inside their buttons, so those go right to the edge. */
const val MARGIN = 12

val Context.isLandscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

/** A color of the app; the accent depends on the settings. */
fun Context.color(resource: Int): Int = when (resource) {
    R.color.background -> palette.background
    R.color.surface -> palette.surface
    R.color.text -> palette.text
    R.color.text_dim -> palette.dim
    R.color.text_faint -> palette.faint
    R.color.accent -> ownAccent() ?: run {
        val value = TypedValue()
        theme.resolveAttribute(android.R.attr.colorAccent, value, true)
        if (value.resourceId != 0) getColor(value.resourceId) else value.data
    }
    R.color.on_accent -> contrasting(color(R.color.accent))
    else -> getColor(resource)
}

/** White or nearly black, whichever is readable on [background]. */
fun contrasting(background: Int): Int = if (Color.luminance(background) < 0.183f) Color.WHITE else 0xFF1C1210.toInt()

fun Context.column(build: LinearLayout.() -> Unit = {}) =
    LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; build() }

fun Context.row(build: LinearLayout.() -> Unit = {}) =
    LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; build() }

/** Adds a child; sizes other than [FILL] and [WRAP] are in dp. */
fun <V : View> LinearLayout.put(view: V, width: Int = WRAP, height: Int = WRAP, weight: Float = 0f): V {
    fun px(v: Int) = if (v > 0) context.dp(v) else v
    addView(view, LinearLayout.LayoutParams(px(width), px(height), weight))
    return view
}

fun Context.label(size: Float = 16f, color: Int = R.color.text, bold: Boolean = false, lines: Int = 1) =
    TextView(this).apply {
        textSize = size
        setTextColor(context.color(color))
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
    }

/** Scrolls by itself, forever, if the text doesn't fit. Change the text with [show]. */
fun TextView.marquee() = apply {
    setSingleLine(true)
    ellipsize = TextUtils.TruncateAt.MARQUEE
    marqueeRepeatLimit = -1
    isHorizontalFadingEdgeEnabled = true
    setFadingEdgeLength(context.dp(16))
    // Android only scrolls text which is focused or selected
    isSelected = true
}

/** Setting the same text again would make a marquee start over. */
fun TextView.show(value: String) { if (text.toString() != value) text = value }

fun Context.rounded(color: Int, radius: Int) = GradientDrawable().apply {
    setColor(color(color))
    cornerRadius = dp(radius).toFloat()
}

private fun Context.ripple(content: GradientDrawable?, radius: Int) =
    RippleDrawable(ColorStateList.valueOf(color(R.color.ripple)), content, rounded(R.color.text, radius))

fun Context.icon(image: Int, tint: Int = R.color.text) = ImageView(this).apply {
    setImageResource(image)
    tint(tint)
    scaleType = ImageView.ScaleType.CENTER
}

fun ImageView.tint(color: Int) { imageTintList = ColorStateList.valueOf(context.color(color)) }

/** An icon that can be pressed. Give it at least 48 dp. */
fun Context.iconButton(image: Int, description: Int, tint: Int = R.color.text, action: () -> Unit) =
    icon(image, tint).apply {
        contentDescription = getString(description)
        background = ripple(null, 28)
        setOnClickListener { action() }
    }

fun Context.button(text: Int, primary: Boolean = true, action: () -> Unit) =
    label(15f, if (primary) R.color.on_accent else R.color.text, bold = true).apply {
        setText(text)
        gravity = Gravity.CENTER
        minHeight = dp(48)
        setPadding(dp(20), 0, dp(20), 0)
        background = ripple(rounded(if (primary) R.color.accent else R.color.surface, 24), 24)
        setOnClickListener { action() }
    }

fun Context.input(hint: Int, type: Int = InputType.TYPE_CLASS_TEXT) = EditText(this).apply {
    setHint(hint)
    inputType = type
    textSize = 16f
    setTextColor(context.color(R.color.text))
    setHintTextColor(context.color(R.color.text_dim))
    background = rounded(R.color.surface, 12)
    minHeight = dp(52)
    setPadding(dp(16), 0, dp(16), 0)
}

fun Context.slider(description: Int, steps: Int) = SeekBar(this).apply {
    max = steps
    contentDescription = getString(description)
    minimumHeight = dp(40)
    context.ownAccent()?.let { tint(it) }
}

fun SeekBar.tint(color: Int) {
    val colors = states(android.R.attr.state_enabled, color, context.color(R.color.text_faint))
    progressTintList = colors
    thumbTintList = colors
}

/** Android colors these by the theme, which can't be done with the user's own color. */
fun CompoundButton.tintIfCustom() {
    val accent = context.ownAccent() ?: return
    val checked = android.R.attr.state_checked
    if (this is Switch) {
        thumbTintList = states(checked, accent, context.color(R.color.text_dim))
        trackTintList = states(checked, accent and 0xFFFFFF or (0x80 shl 24), context.color(R.color.text_faint))
    } else {
        buttonTintList = states(checked, accent, context.color(R.color.text_dim))
    }
}

private fun states(state: Int, on: Int, off: Int) = ColorStateList(arrayOf(intArrayOf(state), intArrayOf()), intArrayOf(on, off))

/** A small rounded badge, 28 dp high in a view of 40 dp, which leaves enough room for a finger. Set the padding afterwards. */
fun Context.badge() = InsetDrawable(ripple(rounded(R.color.surface, 8), 8), 0, dp(6), 0, dp(6))

/** Small badges in a row, in this case without a function. Hidden if there are none. */
@SuppressLint("ViewConstructor")
class BadgesView(context: Context, private val size: Float, private val color: Int) : LinearLayout(context) {
    private var shown = emptyList<String>()

    init { visibility = GONE }

    fun show(texts: List<String>) {
        visibility = if (texts.isEmpty()) GONE else VISIBLE
        if (texts == shown) return
        shown = texts
        removeAllViews()
        texts.forEachIndexed { i, text ->
            addView(context.label(size, R.color.text_dim).apply {
                this.text = text
                background = context.rounded(color, 5)
                setPadding(context.dp(6), context.dp(2), context.dp(6), context.dp(2))
            }, LayoutParams(WRAP, WRAP).apply { if (i > 0) marginStart = context.dp(6) })
        }
    }
}

/** One of several, which can be scrolled sideways if there are many. [tapped] gets the position. */
@SuppressLint("ViewConstructor")
class TabsView(context: Context, private val tapped: (Int) -> Unit) : HorizontalScrollView(context) {
    private val row = context.row()

    init {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        setPadding(context.dp(MARGIN), context.dp(4), context.dp(MARGIN), context.dp(4))
        addView(row, LayoutParams(WRAP, WRAP))
        visibility = GONE
    }

    /** Names, each with a number of results if there is one. */
    fun show(tabs: List<Pair<String, Int?>>, selected: Int) {
        visibility = if (tabs.isEmpty()) GONE else VISIBLE
        row.removeAllViews()
        tabs.forEachIndexed { i, (name, count) ->
            val isSelected = i == selected
            val text = if (count == null) name else "$name $count"
            row.addView(context.label(14f, if (isSelected) R.color.on_accent else R.color.text).apply {
                this.text = SpannableString(text).apply {
                    if (!isSelected) setSpan(ForegroundColorSpan(context.color(R.color.text_dim)), name.length, text.length, 0)
                }
                gravity = Gravity.CENTER
                this.isSelected = isSelected
                background = InsetDrawable(context.rounded(if (isSelected) R.color.accent else R.color.surface, 8), 0, context.dp(6), 0, context.dp(6))
                setPadding(context.dp(12), 0, context.dp(12), 0)
                setOnClickListener { tapped(i) }
            }, LinearLayout.LayoutParams(WRAP, context.dp(44)).apply { if (i > 0) marginStart = context.dp(8) })
        }
        // The chosen one may be outside
        post { row.getChildAt(selected)?.let { if (it.left < scrollX || it.right > scrollX + width - 2 * paddingLeft) smoothScrollTo(it.left, 0) } }
    }
}

/** Marks the current tab, in the color of a [badge]. */
fun Context.tabBackground() = InsetDrawable(rounded(R.color.surface, 8), dp(4), dp(4), dp(4), dp(4))

/** Plays a random album of what is on the screen. */
fun Context.randomBadge(clicked: () -> Unit) = label(13f).apply {
    val dice = context.getDrawable(R.drawable.ic_dice)!!.mutate()
    dice.setTint(context.color(R.color.text))
    dice.setBounds(0, 0, context.dp(18), context.dp(18))
    setText(R.string.random)
    contentDescription = context.getString(R.string.random_album)
    background = context.badge()
    setPadding(context.dp(8), 0, context.dp(10), 0)
    gravity = Gravity.CENTER_VERTICAL
    compoundDrawablePadding = context.dp(6)
    setCompoundDrawablesRelative(dice, null, null, null)
    setOnClickListener { clicked() }
}

/** Pressed effect for a part of a [badge]. */
fun Context.badgePart() = InsetDrawable(ripple(null, 8), 0, dp(6), 0, dp(6))

/** Pressed effect for a whole row outside of a ListView. */
fun Context.rowBackground() = RippleDrawable(ColorStateList.valueOf(color(R.color.ripple)), null, ColorDrawable(Color.WHITE))

fun Context.list() = PlacedList(this).apply {
    divider = null
    dividerHeight = 0
    clipToPadding = false
    isVerticalFadingEdgeEnabled = false
    setPadding(0, 0, 0, dp(12))
}

/** A two-line list row, reused by every list in the app. */
class RowView(context: Context, trailing: Int = 0, extra: Int = 0, private val artwork: Boolean = false, hasIcon: Boolean = true, hasHandle: Boolean = false) : LinearLayout(context) {
    val icon = context.icon(R.drawable.ic_note, R.color.text_dim)
    /** For dragging inside a [DragFrame]. */
    val handle = if (hasHandle) context.icon(R.drawable.ic_drag, R.color.text_dim) else null
    val title = context.label(16f)
    val subtitle = context.label(13f, R.color.text_dim)
    val side = context.label(13f, R.color.text_dim)
    /** For the current track: on top of its artwork, or beside its title if there is none. */
    private val coverBars by lazy { BarsDrawable(context.dp(20), Color.WHITE, 3, wave = false) }
    private val titleBars by lazy { BarsDrawable(context.dp(14), context.color(R.color.accent), 3, wave = false) }
    private val playing by lazy {
        LayerDrawable(arrayOf(ColorDrawable(0x99000000.toInt()), coverBars)).apply {
            setLayerGravity(1, Gravity.CENTER)
            setLayerSize(1, context.dp(20), context.dp(20))
        }
    }
    /** Comes before [button]. */
    val extraButton = if (extra != 0) context.icon(extra, R.color.text_dim) else null
    val button = if (trailing != 0) context.icon(trailing, R.color.text_dim) else null

    init {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = context.dp(60)
        setPadding(context.dp(MARGIN), context.dp(8), context.dp(if (button != null) 0 else MARGIN), context.dp(8))
        if (artwork) {
            icon.setBackgroundColor(context.color(R.color.surface))
            icon.outlineProvider = ArtworkOutline
            icon.clipToOutline = true
        }
        if (handle != null) {
            put(handle, 36, 48)
            // The lines start at the margin
            handle.scaleType = ImageView.ScaleType.FIT_START
            handle.setPadding(0, context.dp(12), context.dp(12), context.dp(12))
        }
        val size = if (artwork) 48 else 24
        put(icon, size, size)
        put(context.column {
            setPadding(context.dp(if (artwork) 12 else if (hasIcon) 16 else 0), 0, context.dp(12), 0)
            put(title, FILL)
            put(subtitle, FILL)
        }, 0, WRAP, 1f)
        put(side)
        for (b in listOfNotNull(extraButton, button)) {
            b.background = RippleDrawable(ColorStateList.valueOf(context.color(R.color.ripple)), null, null)
            // Keeps clicks on the row itself working inside a ListView
            b.isFocusable = false
            put(b, 48, 48)
        }
    }

    /** Whether [button] goes to the left if the user wants that. */
    var followsHand = extra == 0
    private var isLeft = false

    private fun arrange() {
        val b = button ?: return
        isLeft = !isLeft
        removeView(b)
        // The handle stays at the edge, where it can be dragged
        addView(b, if (!isLeft) childCount else if (handle != null) 1 else 0)
        setPadding(if (isLeft && handle == null) 0 else context.dp(MARGIN), paddingTop, if (isLeft) context.dp(MARGIN) else 0, paddingBottom)
    }

    fun bind(titleText: CharSequence, subtitleText: String, sideText: String = "", iconImage: Int = 0, active: Boolean = false) {
        if ((followsHand && Settings.rowButtonsLeft) != isLeft) arrange()
        // May have been used for a row which was dragged, see DragFrame
        alpha = 1f
        translationY = 0f
        title.text = titleText
        title.setTextColor(context.color(if (active) R.color.accent else R.color.text))
        subtitle.text = subtitleText
        subtitle.visibility = if (subtitleText.isEmpty()) View.GONE else View.VISIBLE
        side.text = sideText
        icon.visibility = if (iconImage == 0) View.GONE else View.VISIBLE
        if (iconImage != 0) icon.setImageResource(iconImage)
        icon.tint(if (active && !artwork) R.color.accent else R.color.text_dim)
        val onCover = active && iconImage != 0
        val onTitle = active && iconImage == 0
        val isPlaying = active && Player.state?.playback == Playback.PLAYING
        if (onCover) coverBars.isRunning = isPlaying
        if (onTitle) titleBars.isRunning = isPlaying
        if (artwork) icon.foreground = if (onCover) playing else null
        title.compoundDrawablePadding = context.dp(8)
        title.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, if (onTitle) titleBars else null, null)
    }
}

/** Message in the middle of an empty list, with an optional button. */
class EmptyView(context: Context) : LinearLayout(context) {
    private val text = context.label(15f, R.color.text_dim, lines = 8).apply { gravity = Gravity.CENTER }
    private val slot = FrameLayout(context)
    private val bars = ImageView(context).apply {
        setImageDrawable(BarsDrawable(context.dp(32), context.color(R.color.accent), 5, wave = true))
        visibility = View.GONE
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        setPadding(context.dp(32), context.dp(32), context.dp(32), context.dp(32))
        put(bars, 32, 32)
        put(text)
        slot.setPadding(0, context.dp(20), 0, 0)
        put(slot)
    }

    fun setTopSpace(height: Int) = setPadding(paddingLeft, context.dp(32) + height, paddingRight, paddingBottom)

    /** [isBusy] is for anything that takes care of itself if the user waits. */
    fun show(message: String, button: View? = null, isBusy: Boolean = message == context.getString(R.string.loading)) {
        text.text = message
        text.setPadding(0, if (isBusy) context.dp(16) else 0, 0, 0)
        if (isBusy != (bars.visibility == View.VISIBLE)) {
            bars.animate().cancel()
            bars.visibility = if (isBusy) View.VISIBLE else View.GONE
            // Most things are there sooner, and then it would only flicker
            bars.alpha = 0f
            if (isBusy) bars.animate().alpha(1f).setStartDelay(200).setDuration(200).start()
        }
        slot.removeAllViews()
        if (button != null) slot.addView(button)
    }
}

// --- Dialogs. All of them do nothing if the activity is already gone ---

private val Activity.usable get() = !isFinishing && !isDestroyed

fun Activity.menu(title: String, vararg items: Pair<Int, () -> Unit>) {
    if (!usable) return
    AlertDialog.Builder(this).setTitle(title)
        .setItems(items.map { getString(it.first) }.toTypedArray<CharSequence>()) { _, i -> items[i].second() }
        .show().applyLook()
}

fun Activity.choose(title: String, names: List<String>, selected: Int, chosen: (Int) -> Unit) {
    if (!usable) return
    AlertDialog.Builder(this).setTitle(title)
        .setSingleChoiceItems(names.toTypedArray<CharSequence>(), selected) { d, i -> d.dismiss(); chosen(i) }
        .setNegativeButton(R.string.cancel, null)
        .show().applyLook()
}

fun Activity.share(text: String) =
    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

fun Activity.openLink(url: String) = try {
    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
} catch (e: ActivityNotFoundException) {
    Toast.makeText(this, R.string.no_browser, Toast.LENGTH_LONG).show()
}

fun Activity.explain(title: Int, message: String, action: Int, chosen: () -> Unit) {
    if (!usable) return
    AlertDialog.Builder(this).setTitle(title).setMessage(message)
        .setPositiveButton(action) { _, _ -> chosen() }
        .setNegativeButton(R.string.close, null)
        .show().applyLook()
}

fun Activity.confirm(message: String, action: Int, confirmed: () -> Unit) {
    if (!usable) return
    AlertDialog.Builder(this).setMessage(message)
        .setPositiveButton(action) { _, _ -> confirmed() }
        .setNegativeButton(R.string.cancel, null)
        .show().applyLook()
}

fun Activity.ask(title: Int, initial: String, hint: Int, allowEmpty: Boolean = false, done: (String) -> Unit) {
    if (!usable) return
    val field = input(hint, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
    field.background = rounded(R.color.background, 12)
    field.setText(initial)
    field.setSelection(initial.length)
    val frame = FrameLayout(this)
    frame.setPadding(dp(20), dp(12), dp(20), 0)
    frame.addView(field)
    AlertDialog.Builder(this).setTitle(title).setView(frame)
        .setPositiveButton(R.string.ok) { _, _ ->
            val text = field.text.toString().trim()
            if (text.isNotEmpty() || allowEmpty) done(text)
        }
        .setNegativeButton(R.string.cancel, null)
        .show().applyLook()
}

/** Sliders for red, green and blue, and a field for the code of the color. There is a button for [reset] unless it is null. */
fun Activity.pickColor(title: Int, initial: Int, reset: (() -> Unit)?, done: (Int) -> Unit) {
    if (!usable) return
    var color = initial
    var updating = false
    val sample = GradientDrawable().apply { cornerRadius = dp(12).toFloat() }
    val code = input(R.string.color_code, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
    code.background = rounded(R.color.background, 12)
    val sliders = listOf(R.string.red to 0xFFE53935, R.string.green to 0xFF43A047, R.string.blue to 0xFF1E88E5)
        .map { (name, tint) -> slider(name, 255).apply { tint(tint.toInt()) } }
    val values = sliders.map { label(13f, R.color.text_dim).apply { gravity = Gravity.END; fontFeatureSettings = "tnum" } }

    fun show(value: Int, typed: Boolean = false) {
        color = value
        updating = true
        sample.setColor(value)
        Colors.parts(value).forEachIndexed { i, part ->
            sliders[i].progress = part
            values[i].text = part.toString()
        }
        // The cursor would jump while typing
        if (!typed) code.setText(Colors.format(value))
        updating = false
    }

    for (slider in sliders) slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
            if (!updating) show(Colors.of(sliders[0].progress, sliders[1].progress, sliders[2].progress))
        }
        override fun onStartTrackingTouch(bar: SeekBar) {}
        override fun onStopTrackingTouch(bar: SeekBar) {}
    })
    code.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) {
            if (!updating) Colors.parse(s.toString())?.let { show(it, typed = true) }
        }
    })
    show(initial)
    val content = column {
        setPadding(dp(20), dp(12), dp(20), 0)
        put(row {
            put(View(context).apply { background = sample }, 0, 52, 1f)
            put(View(context), 12, 1)
            put(code, 0, 52, 1f)
        }, FILL)
        put(View(context), FILL, 8)
        sliders.forEachIndexed { i, slider -> put(row { put(slider, 0, 44, 1f); put(values[i], 32) }, FILL) }
        put(label(13f, R.color.text_dim, lines = 4).apply { setText(R.string.color_help) }, FILL).setPadding(0, dp(8), 0, 0)
    }
    AlertDialog.Builder(this).setTitle(title).setView(ScrollView(this).apply { addView(content) })
        .setPositiveButton(R.string.ok) { _, _ -> done(color) }
        .apply { if (reset != null) setNeutralButton(R.string.reset) { _, _ -> reset() } }
        .setNegativeButton(R.string.cancel, null)
        .show().applyLook()
}
