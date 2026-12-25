package io.github.nekomizus.mytube.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.nekomizus.mytube.R

val Gold = Color(0xFFFFCF18)
val Ink = Color(0xFF141413)
private val Night = darkColorScheme(
    primary = Gold, onPrimary = Ink, primaryContainer = Color(0xFF514200), onPrimaryContainer = Color(0xFFFFE99D),
    secondary = Gold, onSecondary = Ink, secondaryContainer = Color(0xFF433910), onSecondaryContainer = Gold,
    background = Color(0xFF101010), onBackground = Color(0xFFF8F8F8),
    surface = Color(0xFF101010), onSurface = Color(0xFFF8F8F8),
    surfaceContainerLowest = Color(0xFF0C0C0C), surfaceContainerLow = Color(0xFF191919),
    surfaceContainer = Color(0xFF202020), surfaceContainerHigh = Color(0xFF292929),
    surfaceContainerHighest = Color(0xFF333333), surfaceVariant = Color(0xFF292929),
    onSurfaceVariant = Color(0xFFB7B7B7), outline = Color(0xFF828282), outlineVariant = Color(0xFF484848),
    surfaceTint = Color.Transparent,
)
private val Day = lightColorScheme(
    primary = Color(0xFF765A00), onPrimary = Color.White, primaryContainer = Color(0xFFFFEDAC),
    onPrimaryContainer = Color(0xFF483600), secondary = Color(0xFF765900), onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFEFBD), onSecondaryContainer = Color(0xFF302500),
    background = Color(0xFFFFFEFB), onBackground = Ink, surface = Color(0xFFFFFEFB), onSurface = Ink,
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF8F7F3),
    surfaceContainer = Color(0xFFF2F1EC), surfaceContainerHigh = Color(0xFFECEBE6),
    surfaceContainerHighest = Color(0xFFE0DFD9), surfaceVariant = Color(0xFFEFEDE7),
    onSurfaceVariant = Color(0xFF63625E), outline = Color(0xFF85837E), outlineVariant = Color(0xFFD1D0C9),
    surfaceTint = Color.Transparent,
)

@Composable
fun MyTubeTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Night else Day, content = content)
}

@Composable
fun Brand(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Image(painterResource(R.drawable.brand), null, Modifier.width(34.dp))
        Text(stringResource(R.string.app_name), fontSize = 23.sp, fontWeight = FontWeight.Black, letterSpacing = (-1).sp)
    }
}
