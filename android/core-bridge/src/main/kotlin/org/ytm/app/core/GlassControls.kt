package org.ytm.app.core

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/**
 * Standardized modal bottom sheet that harmonizes with both New UI (crisp elevated tonal surface)
 * and Glass UI (translucent frosted surface with luminous top edge).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaraneSheet(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    onDismiss: () -> Unit,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = LocalGlass.current
    val sheetBg = if (glass.style == UiStyle.GLASS) {
        if (glass.dark) glass.raised.copy(alpha = 0.96f) else glass.raised.copy(alpha = 0.97f)
    } else {
        glass.raised
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = sheetBg,
        contentColor = glass.ink,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(glass.hairlineStrong),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .imePadding()
                .navigationBarsPadding()
                .padding(start = Dimens.gutter, end = Dimens.gutter, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (icon != null) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(glass.glow.copy(alpha = 0.18f))
                            .border(1.dp, glass.glow.copy(alpha = 0.35f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon, null, Modifier.size(19.dp), tint = glass.glow)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, color = glass.ink)
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
                    }
                }
                trailing?.invoke()
            }
            content()
        }
    }
}

/**
 * Styled switch row matching Tarane's accent glow and active UI style (replaces raw Material3 Switch).
 */
@Composable
fun GlassSwitchRow(
    title: String,
    checked: Boolean,
    subtitle: String? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onCheckedChange: (Boolean) -> Unit,
) {
    val glass = LocalGlass.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) glass.ink else glass.inkFaint)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = glass.inkDim)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title },
            colors = SwitchDefaults.colors(
                checkedTrackColor = glass.glow,
                checkedThumbColor = Color.White,
                checkedBorderColor = Color.Transparent,
                uncheckedTrackColor = glass.fillStrong,
                uncheckedThumbColor = glass.inkDim,
                uncheckedBorderColor = glass.hairlineStrong,
            ),
        )
    }
}

/**
 * Styled slider with header label, value pill badge, and cover-glow active track.
 */
@Composable
fun GlassSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueLabel: (Float) -> String,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeLive: ((Float) -> Unit)? = null,
    onValueChangeFinished: (Float) -> Unit,
) {
    val glass = LocalGlass.current
    var preview by remember(value, valueRange) { mutableFloatStateOf(value.coerceIn(valueRange)) }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, style = MaterialTheme.typography.titleSmall, color = if (enabled) glass.ink else glass.inkFaint)
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (enabled) glass.fillStrong else glass.fill)
                    .border(1.dp, glass.hairline, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                Text(
                    valueLabel(preview),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (enabled) glass.glow else glass.inkFaint,
                )
            }
        }
        Slider(
            value = preview,
            onValueChange = {
                preview = it
                onValueChangeLive?.invoke(it)
            },
            onValueChangeFinished = { onValueChangeFinished(preview) },
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { contentDescription = label },
            colors = SliderDefaults.colors(
                thumbColor = if (glass.dark) Color.White else glass.glow,
                activeTrackColor = glass.glow,
                inactiveTrackColor = glass.fillStrong,
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
        )
    }
}

/**
 * Rounded frosted/tonal text field matching Tarane's input language (replaces boxy OutlinedTextField).
 */
@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 5,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    leadingIcon: ImageVector? = null,
) {
    val glass = LocalGlass.current
    var focused by remember { mutableStateOf(false) }
    val shape = if (singleLine) Shapes.art else Shapes.card
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!label.isNullOrBlank()) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = glass.inkDim)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (singleLine) 48.dp else 96.dp)
                .clip(shape)
                .background(glass.fillStrong)
                .border(
                    width = if (focused) 1.5.dp else 1.dp,
                    color = if (focused) glass.glow.copy(alpha = 0.75f) else glass.hairlineStrong,
                    shape = shape,
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (leadingIcon != null) {
                Icon(leadingIcon, null, Modifier.size(18.dp), tint = if (focused) glass.glow else glass.inkDim)
            }
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(
                        placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = glass.inkFaint,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = singleLine,
                    minLines = minLines,
                    maxLines = maxLines,
                    keyboardOptions = keyboardOptions,
                    visualTransformation = visualTransformation,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = glass.ink),
                    cursorBrush = SolidColor(glass.glow),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused },
                )
            }
        }
    }
}

/**
 * Styled surface card that renders with a luminous frosted sheen in Glass UI and a crisp tonal surface in New UI.
 */
@Composable
fun StyledCard(
    modifier: Modifier = Modifier,
    strong: Boolean = false,
    accent: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val glass = LocalGlass.current
    val bgModifier = if (glass.style == UiStyle.GLASS) {
        val top = (accent ?: Color.White).copy(alpha = if (strong) 0.14f else 0.08f)
        val bot = if (strong) glass.fillStrong else glass.fill
        Modifier
            .clip(Shapes.card)
            .background(Brush.linearGradient(listOf(top, bot)))
            .border(1.dp, if (strong) glass.hairlineStrong else glass.hairline, Shapes.card)
    } else {
        val fill = if (strong) glass.fillStrong else glass.fill
        val border = accent?.copy(alpha = 0.30f) ?: if (strong) glass.hairlineStrong else glass.hairline
        Modifier
            .clip(Shapes.card)
            .background(fill)
            .border(1.dp, border, Shapes.card)
    }
    Column(
        modifier = modifier.then(bgModifier).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}
