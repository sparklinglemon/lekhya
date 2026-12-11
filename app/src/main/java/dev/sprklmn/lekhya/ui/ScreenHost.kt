package dev.sprklmn.lekhya.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * Shows the back stack's top screen and handles Back. Keeps scroll positions and local controls with their
 * destination while another screen is open. A back swipe previews the previous screen as it goes; letting go
 * pops to it, and cancelling the swipe settles back on the current one.
 */
@Composable
internal fun ScreenHost(backStack: BackStack, content: @Composable (Screen) -> Unit) {
    val state = rememberSaveableStateHolder()
    var savedKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val destination = backStack.destination
    val retained = backStack.retainedStateKeys
    LaunchedEffect(destination, retained) {
        // removeState also prevents an outgoing, still animating screen from saving stale state.
        savedKeys.filter { it !in retained }.forEach(state::removeState)
        savedKeys = (savedKeys.filter { it in retained } + destination.key).distinct()
    }

    var backProgress by remember { mutableFloatStateOf(0f) }
    var inBackGesture by remember { mutableStateOf(false) }
    PredictiveBackHandler(enabled = backStack.canGoBack) { events ->
        try {
            events.collect {
                inBackGesture = true
                backProgress = it.progress
            }
            inBackGesture = false
            backStack.pop()
        } catch (e: CancellationException) {
            inBackGesture = false
            throw e
        }
    }

    val transitionState = remember { SeekableTransitionState(destination) }
    val transition = rememberTransition(transitionState, label = "Screen navigation")
    if (inBackGesture) {
        LaunchedEffect(backProgress) {
            backStack.previous?.let { transitionState.seekTo(backProgress, it) }
        }
    } else {
        LaunchedEffect(destination) {
            if (transitionState.currentState != destination) {
                // A tap, or a released back swipe: runs on from wherever the swipe left the transition.
                transitionState.animateTo(destination)
            } else if (transitionState.targetState != destination) {
                // A cancelled back swipe: winds the preview back down, then settles on the current screen.
                val millis = (transitionState.fraction * transition.totalDurationNanos / 1_000_000).toInt()
                animate(transitionState.fraction, 0f, animationSpec = tween(millis)) { value, _ ->
                    launch { transitionState.seekTo(value) }
                }
                // Queued after the last seek, so it lands last.
                launch { transitionState.snapTo(destination) }
            }
        }
    }

    transition.AnimatedContent(
        modifier = Modifier.fillMaxSize().background(Lekhya.Page),
        contentKey = { it.key },
        transitionSpec = {
            if (initialState.screen in Screen.tabs && targetState.screen in Screen.tabs) {
                fadeIn(tween(180)) togetherWith fadeOut(tween(120))
            } else {
                val direction = if (targetState.depth > initialState.depth) 1 else -1
                (slideInHorizontally(tween(260)) { direction * it / 8 } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(220)) { -direction * it / 12 } + fadeOut(tween(160)))
            }.using(sizeTransform = null)
        },
    ) { entry ->
        state.SaveableStateProvider(entry.key) { content(entry.screen) }
    }
}
