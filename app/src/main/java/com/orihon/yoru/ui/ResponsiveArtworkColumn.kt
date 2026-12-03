package com.orihon.yoru.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Measures the actual copy and primary controls before allocating artwork space.
 * Short windows and enlarged type keep a usable image and scroll as one column.
 * Optional secondary content follows the first viewport instead of shrinking art.
 */
@Composable
internal fun ResponsiveArtworkColumn(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues,
    maximumArtworkHeight: Dp,
    hasArtwork: Boolean = true,
    header: @Composable ColumnScope.() -> Unit,
    artwork: @Composable () -> Unit,
    footer: @Composable ColumnScope.() -> Unit,
    trailing: @Composable ColumnScope.() -> Unit = {},
) {
    BoxWithConstraints(modifier) {
        val viewportHeight = maxHeight - contentPadding.calculateTopPadding() - contentPadding.calculateBottomPadding()
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
                val textConstraints = Constraints(maxWidth = constraints.maxWidth)
                val heading = subcompose("header") {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, content = header)
                }.single().measure(textConstraints)
                val caption = subcompose("footer") {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, content = footer)
                }.single().measure(textConstraints)
                val availableHeight = viewportHeight.roundToPx() - heading.height - caption.height
                val artHeight = if (hasArtwork) {
                    availableHeight.coerceAtLeast(160.dp.roundToPx())
                        .coerceAtMost(maximumArtworkHeight.roundToPx())
                        .coerceAtMost((constraints.maxWidth * 20f / 9f).roundToInt())
                } else 0
                val artWidth = (artHeight * 9f / 20f).roundToInt().coerceAtMost(constraints.maxWidth)
                val image = if (hasArtwork) {
                    subcompose("artwork", artwork).single().measure(Constraints.fixed(artWidth, artHeight))
                } else null
                layout(constraints.maxWidth, heading.height + artHeight + caption.height) {
                    heading.placeRelative(0, 0)
                    image?.placeRelative((constraints.maxWidth - artWidth) / 2, heading.height)
                    caption.placeRelative(0, heading.height + artHeight)
                }
            }
            trailing()
        }
    }
}
