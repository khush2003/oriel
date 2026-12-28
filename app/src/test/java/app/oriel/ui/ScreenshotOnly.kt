package app.oriel.ui

import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.roborazziSystemPropertyTaskType

/** Manual captures, including theme variants of behaviour covered by another test. */
internal interface ScreenshotOnly

// Artwork is drawn off the main thread. Only image captures need to wait for it.
@OptIn(ExperimentalRoborazziApi::class)
internal fun waitForArtwork(millis: Long) {
    if (roborazziSystemPropertyTaskType().isEnabled()) Thread.sleep(millis)
}
