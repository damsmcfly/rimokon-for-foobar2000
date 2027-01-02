package app.rimokon.ui

import android.graphics.Typeface
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.Menu
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import app.rimokon.MainActivity
import app.rimokon.Player
import app.rimokon.R
import app.rimokon.Settings
import app.rimokon.core.Playback
import app.rimokon.core.PlayMode
import app.rimokon.core.PlayerOption
import app.rimokon.core.formatTime
import kotlin.math.ceil

class PlayingScreen(activity: MainActivity) : Screen(activity) {
    private val cover = CoverView(activity)
    private val info = DetailsView(activity)
    private val coverFrame = FrameLayout(activity)
    private var infoKey: String? = null
    private var viewer: ArtworkViewer? = null
    private val title = activity.label(22f, bold = true).marquee()
    private val artist = activity.label(16f, R.color.accent).marquee()
    private val album = activity.label(14f, R.color.text_dim).marquee()
    private val format = BadgesView(activity, 12f, R.color.surface)
    private val elapsed = activity.label(12f, R.color.text_dim)
    private val duration = activity.label(12f, R.color.text_dim)
    private val infoButton = activity.iconButton(R.drawable.ic_info, R.string.info) { toggleInfo() }
    private val sleepText = activity.label(13f, R.color.accent)
    /** Only while there is none at the top of the app. */
    private val sleepButton: ImageView = activity.iconButton(R.drawable.ic_sleep, R.string.sleep_timer) { chooseSleep() }
    private val seek = activity.slider(R.string.position, SEEK_STEPS)
    private val playPause = activity.iconButton(R.drawable.ic_play, R.string.play, R.color.on_accent) { Player.run { it.playPause() } }
    private val mute = activity.iconButton(R.drawable.ic_mute, R.string.mute) { Player.toggleMute() }
    private val volume = activity.slider(R.string.volume, 100)
    private val volumeText = activity.label(12f, R.color.text_dim)
    private val steps = activity.row()
    private val volumeRow = activity.row()
    private var portrait: CoverWithDetails? = null
    private val order = activity.iconButton(R.drawable.ic_order, R.string.playback_order) { showOptions() }
    private var seeking = false
    private var changingVolume = false
    private val tick = object : Runnable {
        override fun run() {
            showPosition()
            Player.main.removeCallbacks(this)
            if (activity.isShowing(this@PlayingScreen) && Player.state?.playback == Playback.PLAYING) Player.main.postDelayed(this, 500)
        }
    }

    override val view: View = build()

    private fun build(): View {
        val c = activity
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                elapsed.text = formatTime(target(progress))
                // Accessibility services and keyboards change the value without touching the bar
                if (!seeking) Player.seek(target(progress))
            }
            override fun onStartTrackingTouch(bar: SeekBar) { seeking = true }
            override fun onStopTrackingTouch(bar: SeekBar) { seeking = false; Player.seek(target(bar.progress)) }
            private fun target(progress: Int) = (Player.state?.item?.duration ?: 0.0) * progress / SEEK_STEPS
        })
        volume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) Player.setVolumePercent(progress)
            }
            override fun onStartTrackingTouch(bar: SeekBar) { changingVolume = true }
            override fun onStopTrackingTouch(bar: SeekBar) { changingVolume = false }
        })
        steps.gravity = Gravity.CENTER
        steps.put(c.iconButton(R.drawable.ic_minus, R.string.volume_down) { Player.changeVolume(-1) }, 56, 48)
        steps.put(c.iconButton(R.drawable.ic_add, R.string.volume_up) { Player.changeVolume(1) }, 56, 48)
        playPause.background = c.rounded(R.color.accent, 36)

        val landscape = c.isLandscape
        coverFrame.addView(cover, FrameLayout.LayoutParams(FILL, FILL, Gravity.CENTER))
        coverFrame.addView(info, FrameLayout.LayoutParams(FILL, FILL))
        coverFrame.contentDescription = c.getString(R.string.enlarge)
        coverFrame.setOnClickListener { enlarge() }
        info.visibility = View.GONE
        info.onTap { toggleInfo() }
        for (text in listOf(elapsed, duration, volumeText)) {
            // Digits of equal width in a view of fixed width: the sliders don't move, and the marquees aren't disturbed
            text.fontFeatureSettings = "tnum"
        }
        fitWidth(volumeText, "100 %")
        duration.gravity = Gravity.END
        volumeText.gravity = Gravity.END
        val details = c.row {
            setPadding(c.dp(MARGIN), 0, 0, 0)
            put(c.column {
                put(title, FILL)
                put(artist, FILL).setPadding(0, c.dp(2), 0, 0)
                put(album, FILL)
                put(format, FILL).setPadding(0, c.dp(6), 0, 0)
                artist.background = c.rowBackground()
                artist.setOnClickListener { openArtist() }
                album.background = c.rowBackground()
                album.setOnClickListener { openAlbum() }
            }, 0, WRAP, 1f)
            put(sleepText)
            put(sleepButton, 48, 48)
            put(infoButton, 48, 48)
        }
        val controls = c.column {
            setPadding(0, 0, 0, c.dp(4))
            if (landscape) {
                put(details, FILL)
                put(View(c), FILL, 8)
            }
            put(c.row {
                setPadding(c.dp(MARGIN), 0, c.dp(MARGIN), 0)
                put(elapsed)
                put(seek, 0, 40, 1f)
                put(duration)
            }, FILL)
            // Slider to buttons: 40 / 2 + 8 above, 48 / 2 + 4 below
            put(View(c), FILL, 8)
            put(c.row {
                gravity = Gravity.CENTER
                put(order, 48, 48)
                put(View(c), 0, 1, 1f)
                put(c.iconButton(R.drawable.ic_previous, R.string.previous) { Player.run { it.previous() } }, 56, 56)
                put(View(c), 12, 1)
                put(playPause, 72, 72)
                put(View(c), 12, 1)
                put(c.iconButton(R.drawable.ic_next, R.string.next) { Player.run { it.next() } }, 56, 56)
                put(View(c), 0, 1, 1f)
                put(c.iconButton(R.drawable.ic_stop, R.string.stop) { Player.run { it.stop() } }, 48, 48)
            }, FILL)
            put(volumeRow.apply {
                setPadding(0, c.dp(4), c.dp(MARGIN), 0)
                put(mute, 48, 48)
                put(volume, 0, 48, 1f)
                put(steps, 0, WRAP, 1f)
                put(volumeText)
            }, FILL)
        }
        return if (landscape) c.row {
            put(SquareFrame(c, coverFrame).apply { setPadding(c.dp(4), 0, 0, c.dp(4)) }, WRAP, FILL)
            put(ScrollView(c).apply { isFillViewport = true; controls.gravity = Gravity.CENTER_VERTICAL; addView(controls) }, 0, FILL, 1f)
        } else CoverWithDetails(c, coverFrame, details, controls).apply { setPadding(0, c.dp(4), 0, 0); portrait = this }
    }

    override fun show() {
        update(Player.Change.PLAYER)
        update(Player.Change.ARTWORK)
        volumeRow.visibility = if (Settings.showVolume) View.VISIBLE else View.GONE
        portrait?.hasSpaceBelow = !Settings.showVolume
        val space = activity.dp(Settings.artworkPadding)
        coverFrame.setPadding(space, space, space, space)
        cover.invalidateOutline()
        info.invalidateOutline()
    }

    override fun update(change: Player.Change) {
        when (change) {
            Player.Change.ARTWORK -> cover.show(Player.artwork)
            Player.Change.PLAYER -> showState()
            else -> {}
        }
    }

    private fun showState() {
        val state = Player.state
        val item = state?.item
        title.show(item?.title ?: activity.getString(R.string.nothing_playing))
        artist.show(item?.artist.orEmpty())
        album.show(if (item == null) "" else item.album + if (item.year.isEmpty()) "" else " (${item.year})")
        format.show(if (Settings.showFormat) item?.format.orEmpty() else emptyList())
        infoButton.visibility = if (item == null) View.INVISIBLE else View.VISIBLE
        if (info.visibility == View.VISIBLE && item?.key != infoKey) {
            if (item == null) toggleInfo() else loadInfo()
        }
        val playing = state?.playback == Playback.PLAYING
        playPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        playPause.contentDescription = activity.getString(if (playing) R.string.pause else R.string.play)
        val mode = PlayMode.of(state?.options.orEmpty())
        order.setImageResource(when (mode) {
            PlayMode.IN_ORDER -> R.drawable.ic_order
            PlayMode.REPEAT_ALL -> R.drawable.ic_repeat
            PlayMode.REPEAT_TRACK -> R.drawable.ic_repeat_one
            PlayMode.SHUFFLE -> R.drawable.ic_shuffle
        })
        order.tint(if (mode == PlayMode.IN_ORDER) R.color.text else R.color.accent)
        val current = state?.options?.find { it.enumNames != null }?.valueName.orEmpty()
        order.contentDescription = listOf(activity.getString(R.string.playback_order), current).filter { it.isNotEmpty() }.joinToString(": ")
        val v = state?.volume
        val muted = v?.isMuted == true
        mute.tint(if (muted) R.color.accent else R.color.text)
        mute.contentDescription = activity.getString(if (muted) R.string.unmute else R.string.mute)
        volume.visibility = if (v?.isStepOnly == true) View.GONE else View.VISIBLE
        steps.visibility = if (v?.isStepOnly == true) View.VISIBLE else View.GONE
        if (!changingVolume) volume.progress = Player.volumePercent
        volumeText.show(if (v == null || v.isStepOnly) "" else "${Player.volumePercent} %")
        tick.run()
    }

    override fun back(): Boolean {
        if (info.visibility != View.VISIBLE) return false
        toggleInfo()
        return true
    }

    private fun chooseSleep() = activity.chooseSleep(sleepButton)

    fun showSleep(visible: Boolean, end: String, active: Boolean) {
        sleepButton.visibility = if (visible) View.VISIBLE else View.GONE
        sleepText.visibility = if (visible && end.isNotEmpty()) View.VISIBLE else View.GONE
        sleepText.show(end)
        sleepButton.tint(if (active) R.color.accent else R.color.text)
    }

    private fun openArtist() {
        val artist = Player.state?.item?.artist.orEmpty()
        if (artist.isNotEmpty()) activity.openArtist(artist)
    }

    private fun openAlbum() {
        val item = Player.state?.item ?: return
        if (item.album.isNotEmpty()) Player.load({ it.currentDetails() }, { activity.openAlbum(it?.albumArtist.orEmpty().ifEmpty { item.artist }, item.album) })
    }

    fun close() { viewer?.dismiss() }

    private fun enlarge() {
        val art = Player.artwork ?: return
        viewer?.dismiss()
        viewer = ArtworkViewer(activity, art).also { it.show() }
    }

    private fun toggleInfo() {
        val visible = info.visibility != View.VISIBLE
        info.visibility = if (visible) View.VISIBLE else View.GONE
        infoButton.tint(if (visible) R.color.accent else R.color.text)
        if (visible) loadInfo()
    }

    private fun loadInfo() {
        val key = Player.state?.item?.key
        infoKey = key
        Player.load({ it.currentDetails() }, { if (key == infoKey && it != null) info.show(it) }) {
            if (key == infoKey) info.message(it)
        }
    }

    /** Makes room for [longest], or for the icons above and below if those are wider. */
    private fun fitWidth(view: TextView, longest: String) {
        val width = maxOf(activity.dp(36), ceil(view.paint.measureText(longest)).toInt() + 1)
        if (view.maxWidth != width) view.width = width
    }

    private fun showPosition() {
        val item = Player.state?.item
        val length = item?.duration ?: 0.0
        seek.isEnabled = length > 0
        duration.show(if (length > 0) formatTime(length) else "")
        fitWidth(elapsed, formatTime(length))
        fitWidth(duration, formatTime(length))
        if (seeking) return
        elapsed.show(if (item == null) "" else formatTime(Player.position))
        seek.progress = if (length > 0) (Player.position / length * SEEK_STEPS).toInt() else 0
    }

    /** Every choice of every option in one menu, with the current ones in the accent color. */
    private fun showOptions() {
        val options = Player.state?.options.orEmpty()
        if (options.isEmpty()) return
        val menu = PopupMenu(activity, order)
        val actions = ArrayList<() -> Unit>()
        fun add(text: String, selected: Boolean, action: () -> Unit) {
            val title = SpannableString(text)
            if (selected) {
                title.setSpan(ForegroundColorSpan(activity.color(R.color.accent)), 0, text.length, 0)
                title.setSpan(StyleSpan(Typeface.BOLD), 0, text.length, 0)
            }
            val item = menu.menu.add(Menu.NONE, actions.size, Menu.NONE, title)
            if (selected) item.contentDescription = activity.getString(R.string.selected, text)
            actions += action
        }
        val lists = options.count { it.enumNames != null }
        for (option in options) {
            val names = option.enumNames
            if (names == null) {
                add(option.name, option.value != 0) { set(option, 1 - option.value) }
            } else {
                // A single list needs no title
                if (lists > 1) menu.menu.add(Menu.NONE, -1, Menu.NONE, option.name).isEnabled = false
                names.forEachIndexed { i, name -> add(name, i == option.value) { set(option, i) } }
            }
        }
        menu.setOnMenuItemClickListener { actions.getOrNull(it.itemId)?.invoke(); true }
        menu.show()
    }

    private fun set(option: PlayerOption, value: Int) = Player.run { it.setOption(option, value) }

    private companion object {
        const val SEEK_STEPS = 1000
    }
}
