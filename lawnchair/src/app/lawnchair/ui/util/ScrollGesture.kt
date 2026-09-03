package app.lawnchair.ui.util

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView

/**
 * Keeps a drag that [state] can still consume inside the scroll container.
 *
 * Compose never tells the surrounding views to stop intercepting, so a launcher bottom sheet reads
 * every downward drag over its content as a swipe to dismiss and closes in the middle of a scroll
 * back to the top. Claiming the gesture while the container can scroll back leaves the sheet only
 * the drags the container cannot use.
 */
@Composable
fun Modifier.keepScrollGesture(state: ScrollableState): Modifier {
    val view = LocalView.current
    return pointerInput(state, view) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial)
                if (state.canScrollBackward) {
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
        }
    }
}
