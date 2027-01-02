package app.rimokon.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.ScrollView
import app.rimokon.R
import app.rimokon.Settings
import app.rimokon.core.TrackDetails
import kotlin.math.min

/** Facts about a track, on top of its darkened artwork or, if [isPlain], in a dialog. */
class DetailsView(context: Context, private val isPlain: Boolean = false) : ScrollView(context) {
    /** In landscape the artwork is smaller, and so is everything on it. */
    private val compact = context.isLandscape
    private val rows = context.column { gravity = Gravity.CENTER_VERTICAL }

    init {
        if (!isPlain) setBackgroundColor(0xC8000000.toInt())
        isFillViewport = true
        clipToOutline = !isPlain
        // Rounded like the artwork, but not so much that text gets cut off
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(
                0, 0, view.width, view.height, min(view.width, view.height) * min(Settings.corners, 8) / 100f
            )
        }
        context.dp(if (compact) 16 else 24).let { rows.setPadding(it, context.dp(if (compact) 10 else 16), it, context.dp(if (compact) 10 else 16)) }
        addView(rows, LayoutParams(FILL, WRAP))
    }

    /** Taps anywhere, including on the text, which would otherwise be lost to scrolling. */
    fun onTap(action: () -> Unit) = rows.setOnClickListener { action() }

    fun message(text: String) {
        rows.removeAllViews()
        rows.put(text(text, false), FILL)
    }

    fun show(d: TrackDetails) {
        rows.removeAllViews()
        for ((name, value) in listOf(
            R.string.info_title to d.title,
            R.string.info_artist to d.artist,
            R.string.info_album_artist to d.albumArtist,
            R.string.info_album to d.album,
            R.string.info_track to d.track,
            R.string.info_disc to d.disc,
            R.string.info_year to d.year,
            R.string.info_genre to d.genre,
            R.string.info_publisher to d.publisher,
            R.string.info_specs to d.specs,
            // Too long for the artwork
            R.string.info_file to if (isPlain) d.file else ""
        )) {
            if (value.isEmpty()) continue
            rows.put(LinearLayout(context).apply {
                context.dp(if (compact) 3 else 5).let { setPadding(0, it, 0, it) }
                put(text(context.getString(name), true), if (compact) 88 else 108)
                put(text(value, false), 0, WRAP, 1f)
            }, FILL)
        }
    }

    private fun text(value: String, bold: Boolean) = context.label(if (compact) 13f else 16f, bold = bold, lines = if (isPlain) 8 else if (compact) 2 else 4).apply {
        text = value
        if (!isPlain) setTextColor(Color.WHITE)
    }
}
