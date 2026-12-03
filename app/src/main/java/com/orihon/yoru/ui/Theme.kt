package com.orihon.yoru.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.orihon.yoru.R

val Night = Color(0xFF0D1018)
val PaperShadow = Color(0xFF151A24)
val PaperEdge = Color(0xFFECE7DD)
val Mist = Color(0xFFA8A4C6)
val Lamplight = Color(0xFFC8A87B)
val QuietText = Color(0xFFB4B5C0)

private val DisplayFont = FontFamily(
    Font(R.font.fraunces_light, FontWeight.Light),
    Font(R.font.fraunces_light_italic, FontWeight.Light, FontStyle.Italic),
)
private val ReadingFont = FontFamily(
    Font(R.font.instrument_sans, FontWeight.Normal),
    Font(R.font.instrument_medium, FontWeight.Medium),
)

/** Yoru has one fixed dark palette, including dialogs and inverse/snackbar surfaces. */
@Composable
fun YoruTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Lamplight, onPrimary = Night,
            primaryContainer = Color(0xFF30291F), onPrimaryContainer = PaperEdge,
            secondary = Mist, onSecondary = Night,
            secondaryContainer = Color(0xFF272636), onSecondaryContainer = PaperEdge,
            tertiary = Mist, onTertiary = Night,
            background = Night, onBackground = PaperEdge,
            surface = Night, onSurface = PaperEdge,
            surfaceVariant = PaperShadow, onSurfaceVariant = QuietText,
            surfaceContainerLowest = Night, surfaceContainerLow = PaperShadow,
            surfaceContainer = PaperShadow, surfaceContainerHigh = Color(0xFF1D2230),
            surfaceContainerHighest = Color(0xFF282D3B),
            surfaceBright = Color(0xFF282D3B), surfaceDim = Night,
            outline = Color(0xFF717383), outlineVariant = Color(0xFF343947),
            error = Color(0xFFE9A5A1), onError = Night,
            errorContainer = Color(0xFF382126), onErrorContainer = Color(0xFFF1C6C2),
            inverseSurface = Color(0xFF282D3B), inverseOnSurface = PaperEdge,
            inversePrimary = Lamplight, surfaceTint = Color.Transparent,
        ),
        typography = Typography(
            displayLarge = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Light,
                fontStyle = FontStyle.Italic, fontSize = 44.sp, lineHeight = 50.sp),
            headlineLarge = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Light,
                fontStyle = FontStyle.Italic, fontSize = 34.sp, lineHeight = 40.sp),
            headlineMedium = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Light,
                fontSize = 28.sp, lineHeight = 34.sp),
            headlineSmall = TextStyle(fontFamily = DisplayFont, fontWeight = FontWeight.Light,
                fontSize = 24.sp, lineHeight = 30.sp),
            titleLarge = TextStyle(fontFamily = ReadingFont, fontSize = 20.sp, lineHeight = 27.sp),
            titleMedium = TextStyle(fontFamily = ReadingFont, fontWeight = FontWeight.Medium,
                fontSize = 16.sp, lineHeight = 23.sp),
            titleSmall = TextStyle(fontFamily = ReadingFont, fontWeight = FontWeight.Medium,
                fontSize = 14.sp, lineHeight = 21.sp),
            bodyLarge = TextStyle(fontFamily = ReadingFont, fontSize = 16.sp, lineHeight = 25.sp),
            bodyMedium = TextStyle(fontFamily = ReadingFont, fontSize = 14.sp, lineHeight = 22.sp),
            bodySmall = TextStyle(fontFamily = ReadingFont, fontSize = 12.sp, lineHeight = 18.sp),
            labelLarge = TextStyle(fontFamily = ReadingFont, fontWeight = FontWeight.Medium,
                fontSize = 14.sp, lineHeight = 20.sp),
            labelMedium = TextStyle(fontFamily = ReadingFont, fontWeight = FontWeight.Medium,
                fontSize = 12.sp, lineHeight = 18.sp),
            labelSmall = TextStyle(fontFamily = ReadingFont, fontSize = 11.sp, lineHeight = 16.sp,
                letterSpacing = 1.4.sp),
        ),
        content = content,
    )
}
