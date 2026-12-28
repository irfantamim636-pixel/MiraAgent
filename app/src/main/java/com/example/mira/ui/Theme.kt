package com.example.mira.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

val Violet = Color(0xFF7C5CFF)
val Coral = Color(0xFFFF6F91)

private val Dark = darkColorScheme(
    primary = Color(0xFFB7A6FF), onPrimary = Color(0xFF1E1147), primaryContainer = Color(0xFF3A2B7A), onPrimaryContainer = Color(0xFFE8E1FF),
    secondary = Color(0xFFFF9DB4), secondaryContainer = Color(0xFF5A2840), onSecondaryContainer = Color(0xFFFFD9E2),
    background = Color(0xFF0F0D1A), surface = Color(0xFF0F0D1A), surfaceVariant = Color(0xFF221E35),
    surfaceContainer = Color(0xFF1A1729), surfaceContainerHigh = Color(0xFF231F36), surfaceContainerHighest = Color(0xFF2A2640)
)
private val Light = lightColorScheme(
    primary = Color(0xFF5B3FD6), primaryContainer = Color(0xFFE6DEFF), onPrimaryContainer = Color(0xFF1C0F5C),
    secondary = Color(0xFFB4385C), secondaryContainer = Color(0xFFFFD9E2), onSecondaryContainer = Color(0xFF3F0019),
    background = Color(0xFFFBF8FF), surface = Color(0xFFFBF8FF), surfaceVariant = Color(0xFFEDE9F7)
)

@Composable
fun MiraTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)

/** The animated face: glow and mouth follow speech output and microphone amplitude. */
@Composable
fun MiraLogo(level: Float, modifier: Modifier = Modifier) {
    val l by animateFloatAsState(level, label = "level")
    Canvas(modifier.aspectRatio(1f).semantics { contentDescription = "Mira" }) {
        val c = center
        val max = size.minDimension / 2
        val r = max * (0.70f + 0.08f * l)
        drawCircle(Brush.radialGradient(listOf(Coral.copy(alpha = 0.35f + 0.6f * l), Color.Transparent), c, max), max, c)
        drawCircle(Brush.linearGradient(listOf(Violet, Coral), Offset.Zero, Offset(size.width, size.height)), r, c)
        drawCircle(Color.White, r * 0.11f, Offset(c.x - r * 0.35f, c.y - r * 0.2f))
        drawCircle(Color.White, r * 0.11f, Offset(c.x + r * 0.35f, c.y - r * 0.2f))
        val h = r * (0.07f + 0.34f * l)
        drawRoundRect(Color.White, Offset(c.x - r * 0.32f, c.y + r * 0.3f - h / 2), Size(r * 0.64f, h), CornerRadius(h, h))
    }
}

@Composable
fun <T> ChipRow(options: List<T>, selected: T, label: (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    Row(modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        options.forEach { FilterChip(it == selected, { onSelect(it) }, { Text(label(it)) }) }
    }
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier.fillMaxWidth(), secret: Boolean = false,
          lines: Int = 1, number: Boolean = false) {
    OutlinedTextField(
        value, onChange, modifier, label = { Text(label) }, singleLine = lines == 1, minLines = lines,
        maxLines = if (lines == 1) 1 else 10,
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else if (secret) KeyboardType.Password else KeyboardType.Text)
    )
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier.fillMaxWidth()) { Column(Modifier.padding(14.dp), Arrangement.spacedBy(10.dp), content = content) }
}
