package com.netbox.app.ui.components

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith

fun horizontalTabTransitionSpec(): AnimatedContentTransitionScope<Int>.() -> ContentTransform = {
    if (targetState > initialState) {
        slideInHorizontally(animationSpec = tween(260, easing = FastOutSlowInEasing)) { it }
            .togetherWith(
                slideOutHorizontally(animationSpec = tween(260, easing = FastOutSlowInEasing)) { -it },
            )
    } else {
        slideInHorizontally(animationSpec = tween(260, easing = FastOutSlowInEasing)) { -it }
            .togetherWith(
                slideOutHorizontally(animationSpec = tween(260, easing = FastOutSlowInEasing)) { it },
            )
    }.using(SizeTransform(clip = false))
}

fun pageSlideEnter(): EnterTransition =
    slideInHorizontally(animationSpec = tween(260, easing = FastOutSlowInEasing)) { it }

fun pageSlideExit(): ExitTransition =
    slideOutHorizontally(animationSpec = tween(240, easing = FastOutSlowInEasing)) { it }
