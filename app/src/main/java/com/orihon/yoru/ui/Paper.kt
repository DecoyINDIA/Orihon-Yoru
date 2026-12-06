package com.orihon.yoru.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.random.Random

// Orihon Yoru keeps its own night palette. These tokens carry the roles of the
// folded-paper system shared with Orihon; they are not Orihon's palette.
internal val PaperStock = Night
internal val PaperLeaf = PaperShadow
internal val PaperWashi = Color(0xFF1F2533)
internal val PaperInk = PaperEdge
internal val PaperMuted = QuietText
internal val PaperAccent = Lamplight
internal val PaperHighlight = Color(0xFF3A4152)
internal val CutEdge = Color(0xFF07090E)
internal val Contact = Color(0xFF000000)

internal enum class PaperLevel { STOCK, LEAF, STACK }

private val fibreBrush by lazy {
    val random = Random(71)
    val pixels = IntArray(64 * 64) {
        val alpha = random.nextInt(0, 13) shl 24
        alpha or if (random.nextBoolean()) 0x00FFFFFF else 0x00262B3A
    }
    val tile = Bitmap.createBitmap(pixels, 64, 64, Bitmap.Config.ARGB_8888)
    ShaderBrush(ImageShader(tile.asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}

/** The visible edge and contact strip sit below and to the right of the face. */
internal fun Modifier.paper(
    tone: Color,
    level: PaperLevel = PaperLevel.LEAF,
    folded: Boolean = false,
    grain: Boolean = true,
): Modifier = drawWithCache {
    val edge = when (level) {
        PaperLevel.STOCK -> 0f
        PaperLevel.LEAF -> 2.dp.toPx()
        PaperLevel.STACK -> 4.dp.toPx()
    }
    val w = (size.width - edge).coerceAtLeast(0f)
    val h = (size.height - edge).coerceAtLeast(0f)
    val corner = if (folded) minOf(15.dp.toPx(), w / 3, h / 3) else 0f
    val face = Path().apply {
        moveTo(0f, 0f)
        lineTo(w - corner, 0f)
        lineTo(w, corner)
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }
    val flap = Path().apply {
        moveTo(w - corner, 0f)
        lineTo(w, corner)
        lineTo(w - corner, corner)
        close()
    }
    val softShadow = if (edge > 0f && Build.VERSION.SDK_INT >= 28) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = tone.toArgb()
            setShadowLayer(edge * 1.45f, edge * .48f, edge * .84f, Contact.copy(alpha = .33f).toArgb())
        }
    } else null
    onDrawBehind {
        if (edge > 0f) {
            if (softShadow != null) drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawPath(face.asAndroidPath(), softShadow)
            }
            drawLine(Contact.copy(alpha = .32f), Offset(w, corner + edge), Offset(w, h), edge * .65f)
            drawRect(CutEdge, Offset(1.dp.toPx(), h), Size(w, edge * .57f))
        }
        clipPath(face) {
            drawRect(tone)
            if (grain) drawRect(fibreBrush)
            if (edge > 0f) {
                drawLine(PaperHighlight.copy(alpha = .55f), Offset.Zero, Offset(w - corner, 0f), 1.dp.toPx())
                drawLine(Contact.copy(alpha = .24f), Offset(w, corner), Offset(w, h), 1.dp.toPx())
            }
        }
        if (folded) {
            drawPath(flap, Brush.linearGradient(
                listOf(PaperLeaf, PaperWashi, CutEdge), start = Offset(w - corner, 0f), end = Offset(w, corner),
            ))
            if (grain) clipPath(flap) { drawRect(fibreBrush) }
            drawLine(Contact.copy(alpha = .31f), Offset(w - corner, corner), Offset(w, corner), 1.dp.toPx())
        }
    }
}

internal fun Modifier.crease(vertical: Boolean = false, strength: Float = 1f): Modifier = drawWithCache {
    val width = 1.dp.toPx()
    onDrawBehind {
        if (vertical) {
            drawLine(PaperHighlight.copy(alpha = .6f * strength), Offset(width / 2, 0f), Offset(width / 2, size.height), width)
            drawLine(Contact.copy(alpha = .36f * strength), Offset(width * 1.5f, 0f), Offset(width * 1.5f, size.height), width)
        } else {
            drawLine(Contact.copy(alpha = .36f * strength), Offset(0f, width / 2), Offset(size.width, width / 2), width)
            drawLine(PaperHighlight.copy(alpha = .6f * strength), Offset(0f, width * 1.5f), Offset(size.width, width * 1.5f), width)
        }
    }
}

internal enum class PaperActionStyle { INK, LEAF, LINK }

@Composable
internal fun PaperAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    style: PaperActionStyle = PaperActionStyle.INK,
    content: @Composable RowScope.() -> Unit,
) {
    val tone = when (style) {
        PaperActionStyle.INK -> if (enabled) PaperInk else PaperWashi
        PaperActionStyle.LEAF -> if (enabled) PaperLeaf else PaperWashi
        PaperActionStyle.LINK -> Color.Transparent
    }
    val surface = if (style == PaperActionStyle.LINK) Modifier else Modifier.paper(
        tone, folded = style == PaperActionStyle.LEAF, grain = style == PaperActionStyle.LEAF,
    )
    Row(
        modifier.heightIn(min = 48.dp).then(surface).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProviderForPaper(
            if (style == PaperActionStyle.INK && enabled) PaperLeaf else PaperInk.copy(alpha = if (enabled) 1f else .58f),
            content = { content() },
        )
    }
}

@Composable
private fun CompositionLocalProviderForPaper(color: Color, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalContentColor provides color) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(textAlign = TextAlign.Center), content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PaperSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        shape = RectangleShape,
        containerColor = PaperLeaf,
        tonalElevation = 0.dp,
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().paper(PaperLeaf, PaperLevel.STOCK)) {
            Box(Modifier.fillMaxWidth().height(6.dp).crease())
            content()
        }
    }
}


/** Visible action labels supply semantics when a glyph accompanies text. */
@Composable
internal fun PaperIcon(icon: Int, description: String? = null, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Icon(painterResource(icon), description, modifier.size(24.dp), tint)
}
