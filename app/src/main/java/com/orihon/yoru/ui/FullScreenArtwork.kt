package com.orihon.yoru.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.orihon.yoru.R
import com.orihon.yoru.data.YoruScene

/** The complete composition, fitted without cropping, in its existing dialog window. */
@Composable
internal fun FullScreenArtwork(scene: YoruScene, onClose: () -> Unit) {
    val view = LocalView.current
    var controlsVisible by rememberSaveable(scene.id) { mutableStateOf(true) }
    val closeDescription = stringResource(R.string.close_full_preview)
    val toggleDescription = stringResource(if (controlsVisible) R.string.hide_preview_controls else R.string.show_preview_controls)

    DisposableEffect(view) {
        val window = (view.parent as? DialogWindowProvider)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val previousBehavior = controller?.systemBarsBehavior
        val insets = window?.let { ViewCompat.getRootWindowInsets(it.decorView) }
        val statusWasVisible = insets?.isVisible(WindowInsetsCompat.Type.statusBars()) ?: true
        val navigationWasVisible = insets?.isVisible(WindowInsetsCompat.Type.navigationBars()) ?: true
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            // Only this dialog changes. Returning to detail restores its previous bars.
            if (statusWasVisible) controller?.show(WindowInsetsCompat.Type.statusBars())
            if (navigationWasVisible) controller?.show(WindowInsetsCompat.Type.navigationBars())
            if (previousBehavior != null) controller?.systemBarsBehavior = previousBehavior
        }
    }

    Box(Modifier.fillMaxSize().background(Night).testTag("fullscreen_artwork")) {
        ArtworkImage(scene, Modifier.fillMaxSize().testTag("fullscreen_image")
            .clickable(role = Role.Button, onClickLabel = toggleDescription) { controlsVisible = !controlsVisible }
            .semantics {
                // Remains available to accessibility services when visual controls are hidden.
                customActions = listOf(CustomAccessibilityAction(closeDescription) { onClose(); true })
            })
        if (controlsVisible) {
            IconButton(onClick = onClose,
                modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp)
                    .size(48.dp).background(Night.copy(alpha = .8f), CircleShape)
                    .testTag("fullscreen_close").semantics { contentDescription = closeDescription }) {
                Canvas(Modifier.size(20.dp)) {
                    val inset = size.width * .23f
                    drawLine(PaperEdge, Offset(inset, inset), Offset(size.width - inset, size.height - inset),
                        1.6.dp.toPx(), StrokeCap.Round)
                    drawLine(PaperEdge, Offset(size.width - inset, inset), Offset(inset, size.height - inset),
                        1.6.dp.toPx(), StrokeCap.Round)
                }
            }
        }
    }
}
