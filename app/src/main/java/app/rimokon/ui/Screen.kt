package app.rimokon.ui

import android.view.View
import app.rimokon.MainActivity
import app.rimokon.Player

/** One tab of the main activity. */
abstract class Screen(protected val activity: MainActivity) {
    abstract val view: View

    /** For screens which are a list. */
    val header get() = view as? HeaderFrame

    /** Called for changes of the player while this screen is visible. */
    abstract fun update(change: Player.Change)

    /** Called when the screen becomes visible, and should bring everything up to date. */
    abstract fun show()

    /** Called just before something else takes its place, or the app is left. */
    open fun hide() {}

    /** Called when the app connected to another player. */
    open fun reset() {}

    /** Leaves everything that was opened inside of the screen. Takes effect with [show]. */
    open fun toTop() {}

    /** Returns true if the back button was used up. */
    open fun back() = false
}
