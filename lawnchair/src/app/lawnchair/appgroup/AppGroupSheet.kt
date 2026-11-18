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

import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.view.Display
import android.view.WindowInsets as PlatformWindowInsets
import android.view.WindowManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ScreenLockRotation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lawnchair.reardisplay.RearDisplay
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.components.AppItem
import app.lawnchair.ui.preferences.components.AppItemPlaceholder
import app.lawnchair.ui.theme.CposButton
import app.lawnchair.ui.theme.CposOutlinedButton
import app.lawnchair.ui.theme.CposTextField
import app.lawnchair.ui.theme.CposTheme
import app.lawnchair.ui.util.keepScrollGesture
import app.lawnchair.util.App
import app.lawnchair.util.appsState
import app.lawnchair.util.requireSystemService
import app.lawnchair.views.ComposeBottomSheet
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.util.ComponentKey
import kotlin.math.roundToInt

/**
 * Sheet that puts an app group together, opened from the home screen long press menu to make a new
 * one and from a group's own long press menu to change it.
 *
 * The group is laid out on a preview of the screens it will open on, cut the same way the windows
 * will be: the split is picked first, then each part of the screen is tapped and given an app from
 * the list next to it.
 */
object AppGroupSheet {

    /** Wide enough for the preview and the app list side by side on a landscape POS screen. */
    private val SHEET_MAX_WIDTH = 1040.dp

    /** Narrower than this, the preview goes above the app list instead of beside it. */
    private val TWO_PANE_MIN_WIDTH = 720.dp

    /**
     * What the sheet needs above and below the panes: the title, description and buttons, and a
     * little room under the status bar. The panes take the rest of the window between its system
     * bars, within the bounds below, and the preview shrinks to fit in them. Measured from the
     * window rather than the configuration's screen height, which leaves the status bar in on some
     * devices and not on others: on a Telpo M10 the sheet sized from it ran up under the status
     * bar with the bottom of the preview scrolled out of sight.
     */
    private val PANE_RESERVED_HEIGHT = 200.dp
    private val PANE_MIN_HEIGHT = 240.dp
    private val PANE_MAX_HEIGHT = 560.dp

    /** Room kept between the field being typed in and the top of the keyboard. */
    private val KEYBOARD_MARGIN = 16.dp

    private val SINGLE_PANE_PREVIEW_MAX_HEIGHT = 180.dp
    private val SINGLE_PANE_LIST_MAX_HEIGHT = 260.dp

    private const val PLACEHOLDER_COUNT = 8

    /** Opens the sheet to make a new group. */
    fun show(launcher: Launcher) = show(launcher, null)

    /** Opens the sheet on the group behind [group], its icon, or to make a new one without it. */
    fun show(launcher: Launcher, group: WorkspaceItemInfo?) {
        val initial = group?.intent?.let { AppGroup.getSpec(launcher, it) }
        ComposeBottomSheet.show(launcher, maxWidth = SHEET_MAX_WIDTH, followIme = false) {
            val sheet = this
            // A CPOS screen rather than a launcher one, so it looks like the CPOS apps. The sheet
            // behind it follows the launcher's theme, so it is painted over in the CPOS surface.
            CposTheme {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    AppGroupEditor(
                        initial = initial,
                        initialName = group?.title?.toString().orEmpty(),
                        onSave = { members, name ->
                            if (group == null) {
                                AppGroupCreator.create(launcher, members, name)
                            } else {
                                AppGroupCreator.update(launcher, group, members, name)
                            }
                            close(true)
                        },
                        onDismiss = { close(true) },
                        onLift = sheet::liftAboveIme,
                        windowHeight = windowHeightBetweenBars(launcher).dp,
                        modifier = Modifier.padding(bottom = navigationBarHeight(launcher).dp),
                    )
                }
            }
        }
    }

    /**
     * The launcher window neither dispatches insets into the sheet nor carries a bottom inset in
     * its device profile, so the navigation bar has to be measured directly. Without this the
     * buttons end up underneath it, where taps go to the navigation bar instead.
     */
    private fun navigationBarHeight(launcher: Launcher): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0f
        val windowManager: WindowManager = launcher.requireSystemService()
        val inset = windowManager.currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(PlatformWindowInsets.Type.navigationBars())
        return inset.bottom / launcher.resources.displayMetrics.density
    }

    /** The height of [launcher]'s window less its status and navigation bars, in dp. */
    private fun windowHeightBetweenBars(launcher: Launcher): Float {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return launcher.resources.configuration.screenHeightDp.toFloat()
        }
        val metrics = launcher.requireSystemService<WindowManager>().currentWindowMetrics
        val bars = metrics.windowInsets.getInsetsIgnoringVisibility(
            PlatformWindowInsets.Type.statusBars() or PlatformWindowInsets.Type.navigationBars(),
        )
        val height = metrics.bounds.height() - bars.top - bars.bottom
        return height / launcher.resources.displayMetrics.density
    }

    /** The part of the main display the windows are tiled in, in pixels. */
    private fun frontArea(context: Context): Rect {
        if (Utilities.ATLEAST_R) return AppGroupLayout.usableArea(context)
        val configuration = context.resources.configuration
        return Rect(0, 0, configuration.screenWidthDp, configuration.screenHeightDp)
    }

    /** The whole of [display], which its one member fills. */
    @Suppress("DEPRECATION")
    private fun displayArea(display: Display): Rect {
        val size = Point().also { display.getRealSize(it) }
        return Rect(0, 0, size.x, size.y)
    }

    @Composable
    private fun AppGroupEditor(
        initial: AppGroupSpec?,
        initialName: String,
        onSave: (members: AppGroupCreator.Members, name: String) -> Unit,
        onDismiss: () -> Unit,
        onLift: (pixels: Float) -> Unit,
        windowHeight: Dp,
        modifier: Modifier = Modifier,
    ) {
        val context = LocalContext.current
        val apps by appsState()
        val appsByKey = remember(apps) { apps.associateBy { it.key } }
        val rearDisplay = remember { RearDisplay.find(context) }
        val frontArea = remember { frontArea(context) }
        val rearArea = remember { rearDisplay?.let(::displayArea) ?: Rect(0, 0, 16, 9) }
        val state = remember {
            // A group that already has a rear member keeps its slot to take it out again, even on a
            // device whose rear screen is gone.
            val hasRearSlot = rearDisplay != null || initial?.rear != null
            val offered = AppGroupLayout.presets(
                context,
                canTile = FreeformSupport.isSupportedOnDevice(context),
                hasRear = hasRearSlot,
            )
            // A group made where another split was offered, such as before a rotation, keeps its own.
            val own = initial?.weights
            val presets = if (own == null || own in offered) offered else (offered + listOf(own)).sortedBy { it.size }
            EditorState(initial, initialName, presets.ifEmpty { listOf(listOf(1, 1)) }, hasRearSlot)
        }
        val forceResizableEnabled = remember { FreeformSupport.isForceResizableEnabled(context) }

        // An app that has been uninstalled since the group was made leaves its slot empty.
        LaunchedEffect(appsByKey) {
            if (appsByKey.isNotEmpty()) state.dropMissing(appsByKey.keys)
        }

        val frontApps = state.front.map { it?.let(appsByKey::get) }
        val rearApp = state.rear?.let(appsByKey::get)
        val complete = frontApps.none { it == null }
        val rearMissing = state.count == 1 && rearApp == null
        val hint = when {
            apps.isEmpty() -> null
            !complete -> stringResource(R.string.app_group_incomplete)
            rearMissing -> stringResource(R.string.app_group_rear_required)
            else -> null
        }
        val needsForceResizable = state.count > 1 && !forceResizableEnabled &&
            frontApps.any { it?.isNonResizeable == true }

        // The keyboard covers the bottom of the sheet rather than pushing all of it up: the fields
        // are near its top, and a sheet slid up by the whole keyboard on a C9D left a strip with
        // barely a row of the list in it. It only lifts as far as the field being typed in needs.
        val density = LocalDensity.current
        val focusedField = remember { FocusedField() }
        val lift = focusedField.gap?.let { gap ->
            val needed = WindowInsets.ime.getBottom(density) + with(density) { KEYBOARD_MARGIN.roundToPx() }
            (needed - gap).coerceAtLeast(0)
        } ?: 0
        SideEffect { onLift(lift.toFloat()) }

        val paneHeight = (windowHeight - PANE_RESERVED_HEIGHT).coerceIn(PANE_MIN_HEIGHT, PANE_MAX_HEIGHT)
        val reshapedBy = remember(frontArea, state.weights, state.front, appsByKey) {
            reshapedMembers(frontArea, state.weights, locksOf(state.front, appsByKey))
        }

        val assign: (App) -> Unit = remember(state) { { app -> state.assign(app.key) } }

        ModalBottomSheetContent(
            // The keyboard is let to cover the sheet; without consuming the inset the safe drawing
            // padding inside would grow the sheet by its height instead.
            modifier = modifier.consumeWindowInsets(WindowInsets.ime),
            title = {
                Text(
                    stringResource(
                        if (initial == null) R.string.app_group else R.string.app_group_edit_title,
                    ),
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.app_group_description),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            buttons = {
                if (hint != null) {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 16.dp)
                            .align(Alignment.CenterVertically),
                    )
                }
                CposOutlinedButton(onClick = onDismiss) {
                    Text(stringResource(android.R.string.cancel))
                }
                Spacer(Modifier.width(8.dp))
                CposButton(
                    enabled = complete && !rearMissing && apps.isNotEmpty(),
                    onClick = {
                        val members = AppGroupCreator.Members(
                            front = frontApps.filterNotNull(),
                            weights = state.weights,
                            rear = rearApp,
                        )
                        onSave(members, state.name)
                    },
                ) {
                    Text(
                        stringResource(
                            if (initial == null) R.string.app_group_create else R.string.app_group_save,
                        ),
                    )
                }
            },
        ) {
            val configuration = LocalConfiguration.current
            val twoPane = configuration.screenWidthDp.dp.coerceAtMost(SHEET_MAX_WIDTH) >= TWO_PANE_MIN_WIDTH
            // [fill] has the previews take what is left of a pane of fixed height, without scrolling;
            // otherwise they are held to [SINGLE_PANE_PREVIEW_MAX_HEIGHT].
            val setup: @Composable ColumnScope.(fill: Boolean) -> Unit = { fill ->
                NameField(state, focusedField, Modifier.fillMaxWidth())
                LayoutPicker(state, frontArea, appsByKey)
                // Above the previews, where it is in sight on a short screen as well.
                if (reshapedBy.isNotEmpty()) {
                    OrientationNotice(
                        reshapedBy.mapNotNull { state.front[it]?.let(appsByKey::get)?.label }.joinToString(", "),
                    )
                }
                Screens(
                    state = state,
                    appsByKey = appsByKey,
                    frontArea = frontArea,
                    rearArea = rearArea,
                    reshaped = reshapedBy.isNotEmpty(),
                    fill = fill,
                    modifier = if (fill) Modifier.weight(1f) else Modifier,
                )
                if (needsForceResizable) {
                    Text(
                        text = stringResource(R.string.app_group_force_resizable_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }

            if (twoPane) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(paneHeight),
                ) {
                    Column(
                        Modifier
                            .weight(0.58f)
                            .fillMaxHeight()
                            .padding(start = 16.dp, end = 8.dp, bottom = 8.dp),
                    ) {
                        setup(true)
                    }
                    AppList(
                        state = state,
                        apps = apps,
                        onClick = assign,
                        focusedField = focusedField,
                        modifier = Modifier
                            .weight(0.42f)
                            .fillMaxHeight(),
                        listModifier = Modifier.weight(1f),
                    )
                }
            } else {
                Column {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        setup(false)
                    }
                    AppList(
                        state = state,
                        apps = apps,
                        onClick = assign,
                        focusedField = focusedField,
                        modifier = Modifier.padding(top = 8.dp),
                        listModifier = Modifier.heightIn(max = SINGLE_PANE_LIST_MAX_HEIGHT),
                    )
                }
            }
        }
    }

    @Composable
    private fun NameField(state: EditorState, focusedField: FocusedField, modifier: Modifier = Modifier) {
        Column(modifier) {
            SectionLabel(stringResource(R.string.app_group_name), topPadding = 0.dp)
            CposTextField(
                value = state.name,
                onValueChange = { state.name = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(focusedField.track("name")),
            )
        }
    }

    /**
     * The field being typed in, as [gap], the distance in pixels from its bottom edge down to the
     * bottom of the sheet, which is the bottom of the screen before the sheet is lifted. Measured
     * within the sheet, so lifting it does not feed back into the measure.
     */
    @Stable
    private class FocusedField {
        private var focused by mutableStateOf<String?>(null)
        private val gaps = mutableStateMapOf<String, Int>()

        val gap: Int? get() = focused?.let(gaps::get)

        /** Follows the field with [key], which goes on the field itself. */
        fun track(key: String): Modifier = Modifier
            .onFocusChanged {
                if (it.isFocused) {
                    focused = key
                } else if (focused == key) {
                    focused = null
                }
            }
            .onGloballyPositioned { coordinates ->
                val root = coordinates.findRootCoordinates()
                gaps[key] = (root.size.height - coordinates.boundsInRoot().bottom).roundToInt()
            }
    }

    @Composable
    private fun SectionLabel(text: String, modifier: Modifier = Modifier, topPadding: Dp = 16.dp) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = modifier.padding(top = topPadding, bottom = 8.dp),
        )
    }

    /** Every split on offer, grouped by how many apps share the main screen. */
    @Composable
    private fun LayoutPicker(state: EditorState, frontArea: Rect, appsByKey: Map<ComponentKey, App>) {
        SectionLabel(stringResource(R.string.app_group_layout))
        Row(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            state.presets.groupBy { it.size }.forEach { (count, presets) ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (count == 1) {
                            stringResource(R.string.app_group_layout_full)
                        } else {
                            stringResource(R.string.app_group_member_count, count)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        presets.forEach { weights ->
                            LayoutThumbnail(
                                area = frontArea,
                                weights = weights,
                                // Drawn with the apps already picked for those slots, so a split
                                // that one of them reshapes shows the shape it will really have.
                                locks = locksOf(state.keysFor(weights.size), appsByKey),
                                selected = weights == state.weights,
                                onClick = { state.selectLayout(weights) },
                            )
                        }
                    }
                }
            }
        }
    }

    /** The main screen as the group will open on it, and the rear screen beside it if there is one. */
    @Composable
    private fun Screens(
        state: EditorState,
        appsByKey: Map<ComponentKey, App>,
        frontArea: Rect,
        rearArea: Rect,
        reshaped: Boolean,
        fill: Boolean,
        modifier: Modifier = Modifier,
    ) {
        val chooseApp = stringResource(R.string.app_group_choose_app)
        val locks = locksOf(state.front, appsByKey)
        val portrait = stringResource(R.string.app_group_lock_portrait)
        val landscape = stringResource(R.string.app_group_lock_landscape)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier) {
            Column(Modifier.weight(3f)) {
                SectionLabel(stringResource(R.string.app_group_front_screen))
                ScreenPreview(
                    area = frontArea,
                    weights = state.weights,
                    locks = locks,
                    alignment = Alignment.TopStart,
                    modifier = if (fill) {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = SINGLE_PANE_PREVIEW_MAX_HEIGHT)
                    },
                ) { index ->
                    MemberCard(
                        app = state.front[index]?.let(appsByKey::get),
                        label = when {
                            state.count == 1 -> null
                            !reshaped -> "${index + 1} · ${state.shareLabel(frontArea, index)}"
                            locks[index] == AppGroupLayout.Lock.PORTRAIT -> "${index + 1} · $portrait"
                            locks[index] == AppGroupLayout.Lock.LANDSCAPE -> "${index + 1} · $landscape"
                            else -> "${index + 1}"
                        },
                        active = state.active == index,
                        emptyText = chooseApp,
                        onClick = { state.select(index) },
                        onClear = { state.clear(index) },
                    )
                }
            }
            if (state.hasRearSlot) {
                Column(Modifier.weight(1f)) {
                    SectionLabel(stringResource(R.string.app_group_rear_screen))
                    SingleScreenPreview(
                        area = rearArea,
                        alignment = Alignment.TopStart,
                        modifier = if (fill) {
                            Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = SINGLE_PANE_PREVIEW_MAX_HEIGHT)
                        },
                    ) {
                        MemberCard(
                            app = state.rear?.let(appsByKey::get),
                            label = null,
                            active = state.active == EditorState.REAR_SLOT,
                            // Only a full screen group must have one; the others may leave it out.
                            emptyText = if (state.count == 1) {
                                chooseApp
                            } else {
                                stringResource(R.string.app_group_rear_none)
                            },
                            onClick = { state.select(EditorState.REAR_SLOT) },
                            onClear = { state.clear(EditorState.REAR_SLOT) },
                        )
                    }
                }
            }
        }
    }

    /**
     * The members locked to an orientation whose windows are cut differently from the split that
     * was picked, which leaves the shares of the split wrong for their neighbours too.
     */
    private fun reshapedMembers(
        frontArea: Rect,
        weights: List<Int>,
        locks: List<AppGroupLayout.Lock>,
    ): List<Int> {
        val area = Rect(0, 0, frontArea.width(), frontArea.height())
        val picked = AppGroupLayout.tile(area, weights)
        val real = AppGroupLayout.tile(area, weights, locks)
        return real.indices.filter { real[it] != picked[it] && locks[it] != AppGroupLayout.Lock.NONE }
    }

    /** The orientation lock of the app in each of [keys], none for an empty slot. */
    private fun locksOf(
        keys: List<ComponentKey?>,
        appsByKey: Map<ComponentKey, App>,
    ): List<AppGroupLayout.Lock> = keys.map { key ->
        key?.let(appsByKey::get)?.let { AppGroupLayout.Lock.of(it.screenOrientation) }
            ?: AppGroupLayout.Lock.NONE
    }

    /**
     * Tells the user that [apps], locked to an orientation, open in a window of that shape rather
     * than at their share of the split, which the preview, the layouts and the icon all show.
     */
    @Composable
    private fun OrientationNotice(apps: String) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ScreenLockRotation,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.app_group_orientation_hint, apps),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    /** The apps to fill the slots with, each marked with the slot it is in, if any. */
    @Composable
    private fun AppList(
        state: EditorState,
        apps: List<App>,
        onClick: (App) -> Unit,
        focusedField: FocusedField,
        modifier: Modifier = Modifier,
        listModifier: Modifier = Modifier,
    ) {
        val query = state.query.trim()
        val filtered = remember(apps, query) {
            if (query.isEmpty()) apps else apps.filter { it.label.contains(query, ignoreCase = true) }
        }
        val listState = rememberLazyListState()
        Column(modifier) {
            CposTextField(
                value = state.query,
                onValueChange = { state.query = it },
                placeholder = stringResource(R.string.app_group_search),
                leadingIcon = Icons.Rounded.Search,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .then(focusedField.track("search")),
            )
            LazyColumn(
                state = listState,
                modifier = listModifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .keepScrollGesture(listState),
            ) {
                if (apps.isEmpty()) {
                    items(PLACEHOLDER_COUNT) { AppItemPlaceholder() }
                } else {
                    items(filtered, key = { it.key.toString() }) { app ->
                        val slot = state.slotOf(app.key)
                        AppItem(
                            app = app,
                            onClick = onClick,
                            endWidget = if (slot != null) {
                                @Composable { SlotBadge(slot) }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
    }

    /** Which slot an app in the list is in: its number on the main screen, or the rear screen. */
    @Composable
    private fun SlotBadge(slot: Int) {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ) {
            Text(
                text = if (slot == EditorState.REAR_SLOT) {
                    stringResource(R.string.app_group_rear_screen)
                } else {
                    "${slot + 1}"
                },
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
            )
        }
    }

    /**
     * The group being put together. The main screen's slots outlive a change of split: apps past
     * the end of a smaller one are kept, and come back if a larger one is picked again.
     */
    @Stable
    private class EditorState(
        initial: AppGroupSpec?,
        initialName: String,
        val presets: List<List<Int>>,
        val hasRearSlot: Boolean,
    ) {

        var weights by mutableStateOf(
            initial?.weights ?: presets.firstOrNull { it == listOf(1, 1) } ?: presets.first(),
        )
            private set

        private val slots = mutableStateListOf<ComponentKey?>().apply {
            addAll(initial?.front.orEmpty())
            while (size < MAX_SLOTS) add(null)
        }

        var rear by mutableStateOf(initial?.rear)
            private set

        /** The slot the next app picked goes into, an index on the main screen or [REAR_SLOT]. */
        var active by mutableIntStateOf(0)
            private set

        var name by mutableStateOf(initialName)
        var query by mutableStateOf("")

        val count: Int get() = weights.size

        /** The main screen's slots in the current split. */
        val front: List<ComponentKey?> get() = slots.take(count)

        /** The first [size] slots, the ones a split of [size] members would use. */
        fun keysFor(size: Int): List<ComponentKey?> = slots.take(size)

        init {
            active = nextEmpty() ?: 0
        }

        /**
         * The share of a display of [area] the member at [index] gets, such as `1/3`: its own
         * weight in a row, an even share where the members are stacked; see [AppGroupLayout.tile].
         */
        fun shareLabel(area: Rect, index: Int): String {
            return if (AppGroupLayout.isRow(area)) {
                fractionLabel(weights[index], weights.sum())
            } else {
                fractionLabel(1, count)
            }
        }

        fun selectLayout(preset: List<Int>) {
            weights = preset
            if (active != REAR_SLOT && active >= preset.size) active = nextEmpty() ?: 0
        }

        fun select(slot: Int) {
            active = slot
        }

        /**
         * Puts [key] in the active slot and moves on to the next empty one. An app is only ever in
         * one slot, so it leaves the one it was in, and picking the app already in the active slot
         * takes it out again.
         */
        fun assign(key: ComponentKey) {
            if (keyAt(active) == key) {
                clear(active)
                return
            }
            for (index in slots.indices) {
                if (slots[index] == key) slots[index] = null
            }
            if (rear == key) rear = null
            if (active == REAR_SLOT) rear = key else slots[active] = key
            nextEmpty()?.let { active = it }
        }

        fun clear(slot: Int) {
            if (slot == REAR_SLOT) rear = null else slots[slot] = null
            active = slot
        }

        /** The slot [key] is in within the current split, or null. */
        fun slotOf(key: ComponentKey): Int? {
            if (rear == key) return REAR_SLOT
            // Not indexOf, which hands the empty slots to ComponentKey.equals, and that does not
            // take a null.
            return front.indexOfFirst { it == key }.takeIf { it >= 0 }
        }

        /** Empties every slot whose app is not among [installed]. */
        fun dropMissing(installed: Set<ComponentKey>) {
            for (index in slots.indices) {
                if (slots[index]?.let { it !in installed } == true) slots[index] = null
            }
            if (rear?.let { it !in installed } == true) rear = null
            if (keyAt(active) != null) nextEmpty()?.let { active = it }
        }

        private fun keyAt(slot: Int): ComponentKey? = if (slot == REAR_SLOT) rear else slots[slot]

        /**
         * The first empty slot on the main screen, then the rear screen's if the group cannot do
         * without it. A group that tiles the main screen may leave the rear screen out, so filling
         * the last tile does not lead on to it.
         */
        private fun nextEmpty(): Int? {
            val front = (0 until count).firstOrNull { slots[it] == null }
            if (front != null) return front
            return REAR_SLOT.takeIf { hasRearSlot && count == 1 && rear == null }
        }

        companion object {
            const val REAR_SLOT = -1

            /** The most members any split puts on the main screen. */
            private const val MAX_SLOTS = 4
        }
    }
}
