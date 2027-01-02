package app.rimokon.ui

import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import app.rimokon.MainActivity
import app.rimokon.Player
import app.rimokon.R
import app.rimokon.Settings

class QueueScreen(activity: MainActivity) : Screen(activity) {
    private val list = activity.list()
    private val empty = EmptyView(activity)
    private val adapter = QueueAdapter()
    private val frame = DragFrame(activity, list, ::move)
    private var items = Player.visibleQueue

    override val view: View = build()

    private fun build(): View {
        val c = activity
        val top = c.row {
            setPadding(c.dp(MARGIN), c.dp(8), 0, c.dp(8))
            put(c.label(20f, bold = true).apply { setText(R.string.queue) }, 0, WRAP, 1f)
            put(c.iconButton(R.drawable.ic_clear_all, R.string.clear) {
                if (items.isNotEmpty())
                    c.confirm(c.getString(R.string.clear_queue_question), R.string.clear) { Player.clearQueue() }
            }, 48, 48)
        }
        frame.addView(empty)
        empty.show(c.getString(R.string.empty_queue))
        list.emptyView = empty
        list.adapter = adapter
        list.setOnItemClickListener { _, _, i, _ ->
            val item = adapter.getItem(i)
            val keep = Settings.keepQueuedAhead
            Player.load({ it.playFromQueue(i, item, keep) }, {})
        }
        list.setOnItemLongClickListener { _, _, i, _ -> showMenu(i); true }
        return HeaderFrame(c, top, frame, list) {
            list.setTopSpace(it)
            empty.setTopSpace(it)
        }.apply { frame.covered = { covered } }
    }

    override fun show() {
        items = Player.visibleQueue
        frame.canDrag = items.size > 1
        adapter.notifyDataSetChanged()
    }

    private fun move(from: Int, to: Int) {
        val before = items
        items = before.toMutableList().apply { add(to, removeAt(from)) }
        adapter.notifyDataSetChanged()
        Player.load({ it.moveInQueue(from, to, before) }, {}) { activity.toast(it); show() }
    }

    private fun showMenu(position: Int) {
        val item = items.getOrNull(position) ?: return
        val moves = ArrayList<Pair<Int, () -> Unit>>()
        if (position > 0) moves += R.string.play_next to { move(position, 0) }
        if (position < items.lastIndex) moves += R.string.move_to_end to { move(position, items.lastIndex) }
        activity.menu(
            item.title, *moves.toTypedArray(),
            R.string.remove_from_queue to { Player.run { it.removeFromQueue(position) } },
            R.string.track_info to { activity.showDetails { it.playlistDetails(item.playlistId, item.itemIndex) } }
        )
    }

    override fun update(change: Player.Change) {
        if (change == Player.Change.QUEUE) show()
    }

    private inner class QueueAdapter : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? RowView ?: RowView(activity, R.drawable.ic_close, hasHandle = true)
            val item = getItem(position)
            row.bind(item.title, item.artist, "", R.drawable.ic_note)
            row.handle?.visibility = if (items.size > 1) View.VISIBLE else View.GONE
            row.button?.contentDescription = activity.getString(R.string.remove_from_queue)
            row.button?.setOnClickListener { Player.run { it.removeFromQueue(position) } }
            return row
        }
    }
}
