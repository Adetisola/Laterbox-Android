package com.laterbox.app.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.navigation.NavBackStackEntry
import com.laterbox.app.ui.theme.LaterboxMotion

/**
 * Explicit navigation destination classification controlling motion language across Laterbox:
 * - [PRIMARY_TAB]: Home, Inbox, Watch, Profile — cross-fade tab switch.
 * - [CHILD_SCREEN]: Contextual and nested child screens (Liked Titles, Watchlist, Viewing History,
 *   Downloads, Collections, Settings, Detail, etc.) — shared Liked Titles slide+fade entrance
 *   and reverse pop transition.
 * - [IMMERSIVE_PLAYER]: Full-screen playback surface — clean fade.
 */
enum class LaterboxDestinationClass {
    PRIMARY_TAB,
    CHILD_SCREEN,
    IMMERSIVE_PLAYER
}

object LaterboxNavigationTransitions {

    private val primaryTabRoutes: Set<String> = setOf(
        LaterboxDestination.Home.route,
        LaterboxDestination.Inbox.route,
        LaterboxDestination.Movies.route,
        LaterboxDestination.Profile.route,
        LaterboxDestination.Archive.route
    )

    fun classifyRoute(route: String?): LaterboxDestinationClass = when {
        route == null -> LaterboxDestinationClass.PRIMARY_TAB
        route == LaterboxDestination.MoviePlayer.route -> LaterboxDestinationClass.IMMERSIVE_PLAYER
        route in primaryTabRoutes -> LaterboxDestinationClass.PRIMARY_TAB
        else -> LaterboxDestinationClass.CHILD_SCREEN
    }

    fun isPrimaryTabSwitch(fromRoute: String?, toRoute: String?): Boolean =
        classifyRoute(fromRoute) == LaterboxDestinationClass.PRIMARY_TAB &&
            classifyRoute(toRoute) == LaterboxDestinationClass.PRIMARY_TAB

    fun shouldUseChildSlideTransition(fromRoute: String?, toRoute: String?): Boolean {
        val fromClass = classifyRoute(fromRoute)
        val toClass = classifyRoute(toRoute)
        if (fromClass == LaterboxDestinationClass.IMMERSIVE_PLAYER || toClass == LaterboxDestinationClass.IMMERSIVE_PLAYER) {
            return false
        }
        return !isPrimaryTabSwitch(fromRoute, toRoute)
    }

    private const val PRIMARY_TAB_FADE_IN_MS = 140
    private const val PRIMARY_TAB_FADE_OUT_MS = 90

    fun AnimatedContentTransitionScope<NavBackStackEntry>.enterTransition(
        reducedMotion: Boolean
    ): EnterTransition {
        val fromRoute = initialState.destination.route
        val toRoute = targetState.destination.route
        return when {
            reducedMotion -> fadeIn(
                animationSpec = LaterboxMotion.tweenSpec(0, reducedMotion = true)
            )
            !shouldUseChildSlideTransition(fromRoute, toRoute) -> fadeIn(
                animationSpec = LaterboxMotion.tweenSpec(
                    PRIMARY_TAB_FADE_IN_MS,
                    LaterboxMotion.decelerateEasing
                )
            )
            classifyRoute(toRoute) == LaterboxDestinationClass.PRIMARY_TAB &&
                classifyRoute(fromRoute) == LaterboxDestinationClass.CHILD_SCREEN -> {
                // Returning from a child screen (e.g. Downloads/Watchlist) back to a primary tab
                slideIntoContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                    animationSpec = LaterboxMotion.tweenSpec(
                        LaterboxMotion.durationMedium,
                        LaterboxMotion.emphasizedDecelerate
                    ),
                    initialOffset = { fullWidth -> -fullWidth / 6 }
                ) + fadeIn(
                    animationSpec = LaterboxMotion.tweenSpec(
                        LaterboxMotion.durationMedium,
                        LaterboxMotion.decelerateEasing
                    )
                )
            }
            else -> {
                // Shared Liked Titles child-screen entrance animation
                slideIntoContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.Start,
                    animationSpec = LaterboxMotion.tweenSpec(
                        LaterboxMotion.durationMedium,
                        LaterboxMotion.emphasizedDecelerate
                    ),
                    initialOffset = { fullWidth -> fullWidth / 6 }
                ) + fadeIn(
                    animationSpec = LaterboxMotion.tweenSpec(
                        LaterboxMotion.durationMedium,
                        LaterboxMotion.decelerateEasing
                    )
                )
            }
        }
    }

    fun AnimatedContentTransitionScope<NavBackStackEntry>.exitTransition(
        reducedMotion: Boolean
    ): ExitTransition {
        val fromRoute = initialState.destination.route
        val toRoute = targetState.destination.route
        return when {
            reducedMotion -> fadeOut(
                animationSpec = LaterboxMotion.tweenSpec(0, reducedMotion = true)
            )
            !shouldUseChildSlideTransition(fromRoute, toRoute) -> fadeOut(
                animationSpec = LaterboxMotion.tweenSpec(
                    PRIMARY_TAB_FADE_OUT_MS,
                    LaterboxMotion.standardEasing
                )
            )
            classifyRoute(toRoute) == LaterboxDestinationClass.PRIMARY_TAB &&
                classifyRoute(fromRoute) == LaterboxDestinationClass.CHILD_SCREEN -> {
                slideOutOfContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                    animationSpec = LaterboxMotion.tweenSpec(
                        LaterboxMotion.durationMedium,
                        LaterboxMotion.emphasizedAccelerate
                    ),
                    targetOffset = { fullWidth -> fullWidth / 6 }
                ) + fadeOut(
                    animationSpec = LaterboxMotion.tweenSpec(
                        LaterboxMotion.durationShort,
                        LaterboxMotion.standardEasing
                    )
                )
            }
            else -> {
                slideOutOfContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.Start,
                    animationSpec = LaterboxMotion.tweenSpec(
                        LaterboxMotion.durationMedium,
                        LaterboxMotion.emphasizedAccelerate
                    ),
                    targetOffset = { fullWidth -> -fullWidth / 6 }
                ) + fadeOut(
                    animationSpec = LaterboxMotion.tweenSpec(
                        LaterboxMotion.durationShort,
                        LaterboxMotion.standardEasing
                    )
                )
            }
        }
    }

    fun AnimatedContentTransitionScope<NavBackStackEntry>.popEnterTransition(
        reducedMotion: Boolean
    ): EnterTransition {
        val fromRoute = initialState.destination.route
        val toRoute = targetState.destination.route
        return when {
            reducedMotion -> fadeIn(
                animationSpec = LaterboxMotion.tweenSpec(0, reducedMotion = true)
            )
            !shouldUseChildSlideTransition(fromRoute, toRoute) -> fadeIn(
                animationSpec = LaterboxMotion.tweenSpec(
                    PRIMARY_TAB_FADE_IN_MS,
                    LaterboxMotion.decelerateEasing
                )
            )
            else -> {
                slideIntoContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                    animationSpec = LaterboxMotion.tweenSpec(
                        LaterboxMotion.durationMedium,
                        LaterboxMotion.emphasizedDecelerate
                    ),
                    initialOffset = { fullWidth -> -fullWidth / 6 }
                ) + fadeIn(
                    animationSpec = LaterboxMotion.tweenSpec(
                        LaterboxMotion.durationMedium,
                        LaterboxMotion.decelerateEasing
                    )
                )
            }
        }
    }

    fun AnimatedContentTransitionScope<NavBackStackEntry>.popExitTransition(
        reducedMotion: Boolean
    ): ExitTransition {
        val fromRoute = initialState.destination.route
        val toRoute = targetState.destination.route
        return when {
            reducedMotion -> fadeOut(
                animationSpec = LaterboxMotion.tweenSpec(0, reducedMotion = true)
            )
            !shouldUseChildSlideTransition(fromRoute, toRoute) -> fadeOut(
                animationSpec = LaterboxMotion.tweenSpec(
                    PRIMARY_TAB_FADE_OUT_MS,
                    LaterboxMotion.standardEasing
                )
            )
            else -> {
                slideOutOfContainer(
                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                    animationSpec = LaterboxMotion.tweenSpec(
                        LaterboxMotion.durationMedium,
                        LaterboxMotion.emphasizedAccelerate
                    ),
                    targetOffset = { fullWidth -> fullWidth / 6 }
                ) + fadeOut(
                    animationSpec = LaterboxMotion.tweenSpec(
                        LaterboxMotion.durationShort,
                        LaterboxMotion.standardEasing
                    )
                )
            }
        }
    }
}
