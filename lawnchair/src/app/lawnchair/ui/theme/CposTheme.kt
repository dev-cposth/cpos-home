/*
 * Copyright 2026, CPOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The palette, corners and sizes of the CPOS apps, copied from cpos-tools'
 * `android/design/src/main/res/values/colors.xml` and `dimens.xml`. A different repository, so it
 * cannot be depended on: a change there has to be repeated here.
 */
object CposTokens {
    /** zinc-50, the page behind everything. */
    val PageBg = Color(0xFFFAFAFA)
    val Surface = Color(0xFFFFFFFF)

    /** zinc-200, hairline borders: card edges, inputs. */
    val Outline = Color(0xFFE4E4E7)

    /** zinc-300, a border that has to carry on its own. */
    val OutlineStrong = Color(0xFFD4D4D8)

    /** zinc-950 */
    val TextPrimary = Color(0xFF09090B)

    /** zinc-500 */
    val TextSecondary = Color(0xFF71717A)

    /** CPOS indigo, the single accent. */
    val Primary = Color(0xFF4763B4)
    val OnPrimary = Color(0xFFFFFFFF)

    /** red-500 */
    val Danger = Color(0xFFEF4444)

    /** zinc-100, the fill behind a tonal control or an inactive track. */
    val NeutralContainer = Color(0xFFF4F4F5)

    /** Buttons and inputs. */
    val RadiusControl = 8.dp

    /** Cards and dialogs, one step up so a panel reads as containing its controls. */
    val RadiusContainer = 12.dp

    /** A text field's box, the height of a button's visible face so the two line up. */
    val HeightField = 40.dp
}

/**
 * Light only, as in cpos-tools: every CPOS app runs on a counter under shop lighting. Material's
 * tinted surface containers are pinned to the flat surface, so nothing turns lavender.
 */
private val CposColorScheme = lightColorScheme(
    primary = CposTokens.Primary,
    onPrimary = CposTokens.OnPrimary,
    secondaryContainer = CposTokens.NeutralContainer,
    onSecondaryContainer = CposTokens.TextPrimary,
    background = CposTokens.PageBg,
    onBackground = CposTokens.TextPrimary,
    surface = CposTokens.Surface,
    onSurface = CposTokens.TextPrimary,
    surfaceVariant = CposTokens.NeutralContainer,
    onSurfaceVariant = CposTokens.TextSecondary,
    surfaceTint = CposTokens.Surface,
    surfaceContainerLowest = CposTokens.Surface,
    surfaceContainerLow = CposTokens.Surface,
    surfaceContainer = CposTokens.Surface,
    surfaceContainerHigh = CposTokens.Surface,
    surfaceContainerHighest = CposTokens.Surface,
    outline = CposTokens.OutlineStrong,
    outlineVariant = CposTokens.Outline,
    error = CposTokens.Danger,
)

/**
 * The type scale of cpos-tools' `dimens.xml` on the launcher's own Google Sans: a dialog title
 * one step above the body rather than Material's headline, bold row titles, and grey captions.
 */
private val CposTypography = Typography.copy(
    titleLarge = Typography.titleLarge.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold),
    titleSmall = Typography.titleSmall.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp),
    bodyMedium = Typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = Typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp),
    labelMedium = Typography.labelMedium.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp),
    labelSmall = Typography.labelSmall.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp),
)

private val CposShapes = Shapes(
    extraSmall = RoundedCornerShape(CposTokens.RadiusControl),
    small = RoundedCornerShape(CposTokens.RadiusControl),
    medium = RoundedCornerShape(CposTokens.RadiusContainer),
    large = RoundedCornerShape(CposTokens.RadiusContainer),
    extraLarge = RoundedCornerShape(CposTokens.RadiusContainer),
)

/**
 * For the screens of CPOS Home that belong to CPOS rather than to the launcher it is built on, so
 * they look like the rest of the CPOS apps instead of following the launcher's Material theme.
 */
@Composable
fun CposTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CposColorScheme,
        typography = CposTypography,
        shapes = CposShapes,
        content = content,
    )
}

private val ControlShape = RoundedCornerShape(CposTokens.RadiusControl)

/** The filled primary button, on the control radius rather than Material's pill. */
@Composable
fun CposButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    Button(onClick = onClick, modifier = modifier, enabled = enabled, shape = ControlShape, content = content)
}

/** The "outline" button: foreground text on a hairline border, for Cancel beside the action. */
@Composable
fun CposOutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = ControlShape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        content = content,
    )
}

/**
 * The text field after cpos-tools' `Widget.App.TextField`: a 40dp box with a hairline border that
 * turns primary while typing. Its name goes above it as a label, not floating in the border,
 * which a box this short has no room for.
 */
@Composable
fun CposTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    leadingIcon: ImageVector? = null,
) {
    val colors = MaterialTheme.colorScheme
    val textStyle = MaterialTheme.typography.bodyMedium
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = textStyle.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        interactionSource = interactionSource,
        modifier = modifier.height(CposTokens.HeightField),
    ) { innerTextField ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxSize()
                .background(colors.surface, ControlShape)
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) colors.primary else colors.outlineVariant,
                    shape = ControlShape,
                )
                .padding(horizontal = 12.dp),
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty() && placeholder != null) {
                    Text(
                        text = placeholder,
                        style = textStyle,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
        }
    }
}
