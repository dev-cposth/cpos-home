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

package app.lawnchair.appgroup

import android.graphics.Rect
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import app.lawnchair.util.App
import com.android.launcher3.R

/*
 * The pictures an app group is put together with: the screens it opens on, drawn to the shape of
 * the real displays, with a card where each member's window will be. The cards look like the ones
 * that fill the tiles while a group is opening (see AppGroupPlaceholders), white with the app's
 * icon in the middle, so what the preview shows is what the user will see first.
 */

/** Gap between the cards of a preview, which keeps neighbouring tiles apart at a glance. */
private val TILE_GAP = 3.dp

/** Largest an icon is drawn on a card, and its share of the shorter side of the card. */
private val MAX_CARD_ICON = 56.dp
private const val CARD_ICON_SCALE = 1 / 3f

/** The card of a placeholder, plain white like an app window before its app has drawn. */
private val CARD_COLOR = Color.White
private val CARD_TEXT_COLOR = Color(0xFF1F1F1F)

/** How much of the screen a member with [weight] of [total] parts takes, reduced, such as `1/3`. */
internal fun fractionLabel(weight: Int, total: Int): String {
    val divisor = gcd(weight, total)
    return "${weight / divisor}/${total / divisor}"
}

/** The shares of a split one after the other, such as `1/4 · 3/4`. */
internal fun layoutLabel(weights: List<Int>): String {
    val total = weights.sum()
    return weights.joinToString(" · ") { fractionLabel(it, total) }
}

private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

/** Width over height of [area], with a fallback for a display that reported no size. */
internal fun aspectRatio(area: Rect): Float {
    if (area.width() <= 0 || area.height() <= 0) return 16 / 9f
    return area.width().toFloat() / area.height()
}

/**
 * A box of [ratio], as large as the space it is given allows on both sides. A plain aspect ratio
 * modifier only ever fits one of them.
 */
@Composable
internal fun AspectBox(
    ratio: Float,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    BoxWithConstraints(modifier, contentAlignment = alignment) {
        val width = if (constraints.hasBoundedHeight) min(maxWidth, maxHeight * ratio) else maxWidth
        Box(Modifier.size(width, width / ratio), content = content)
    }
}

/**
 * A display of [area] split into [weights] by [AppGroupLayout.tile], the same cut the windows are
 * made with, so the preview cannot disagree with the group it shows. [tile] draws the member at
 * each index. On a portrait screen the members overlap the way the windows will.
 */
@Composable
internal fun ScreenPreview(
    area: Rect,
    weights: List<Int>,
    modifier: Modifier = Modifier,
    locks: List<AppGroupLayout.Lock> = List(weights.size) { AppGroupLayout.Lock.NONE },
    alignment: Alignment = Alignment.Center,
    frame: Dp = 8.dp,
    gap: Dp = TILE_GAP,
    tile: @Composable (index: Int) -> Unit,
) {
    val tiles = remember(area, weights, locks) {
        AppGroupLayout.tile(Rect(0, 0, area.width(), area.height()), weights, locks)
    }
    AspectBox(aspectRatio(area), modifier, alignment) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(frame))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            val scaleX = maxWidth / area.width().coerceAtLeast(1)
            val scaleY = maxHeight / area.height().coerceAtLeast(1)
            tiles.forEachIndexed { index, rect ->
                Box(
                    Modifier
                        .offset(x = scaleX * rect.left, y = scaleY * rect.top)
                        .size(width = scaleX * rect.width(), height = scaleY * rect.height())
                        .padding(gap),
                ) {
                    tile(index)
                }
            }
        }
    }
}

/** A display with one card filling it, for the rear screen, where a group has a single member. */
@Composable
internal fun SingleScreenPreview(
    area: Rect,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    content: @Composable () -> Unit,
) {
    AspectBox(aspectRatio(area), modifier, alignment) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(TILE_GAP),
        ) {
            content()
        }
    }
}

/**
 * Where one member will open: the placeholder card with [app]'s icon and name once it is picked,
 * or an empty slot asking for one. [label] names the slot, such as `1 · 1/3`; [active] marks the
 * slot the next app picked from the list goes into. [emptyText] is what an empty slot says.
 */
@Composable
internal fun MemberCard(
    app: App?,
    label: String?,
    active: Boolean,
    emptyText: String,
    onClick: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    Surface(
        onClick = onClick,
        shape = shape,
        color = if (app != null) CARD_COLOR else colors.surface,
        border = if (active) {
            BorderStroke(2.dp, colors.primary)
        } else {
            BorderStroke(1.dp, colors.outlineVariant)
        },
        modifier = modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val iconSize = min(min(maxWidth, maxHeight) * CARD_ICON_SCALE, MAX_CARD_ICON)
            val contentColor = if (app != null) CARD_TEXT_COLOR else colors.onSurfaceVariant
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 6.dp),
            ) {
                if (app != null) {
                    val bitmap = remember(app.icon) { app.icon.asImageBitmap() }
                    Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.size(iconSize))
                    Text(
                        text = app.label,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = if (active) colors.primary else contentColor,
                    )
                    Text(
                        text = emptyText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (active) colors.primary else contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (label != null) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                )
            }
            if (app != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(2.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClear),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.app_group_clear),
                        tint = contentColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

/** One split to pick from: a small picture of it and its shares, or "Full screen" for one member. */
@Composable
internal fun LayoutThumbnail(
    area: Rect,
    weights: List<Int>,
    locks: List<AppGroupLayout.Lock>,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .clip(shape)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colors.primary else colors.outlineVariant,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(6.dp),
    ) {
        ScreenPreview(
            area = area,
            weights = weights,
            locks = locks,
            frame = 3.dp,
            gap = 1.5.dp,
            modifier = Modifier.height(36.dp),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (selected) colors.primary else colors.outline),
            )
        }
        Text(
            text = if (weights.size == 1) {
                stringResource(R.string.app_group_layout_full)
            } else {
                layoutLabel(weights)
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) colors.primary else colors.onSurfaceVariant,
        )
    }
}
