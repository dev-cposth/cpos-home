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

import android.os.Build
import android.view.WindowInsets as PlatformWindowInsets
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.ui.ModalBottomSheetContent
import app.lawnchair.ui.preferences.components.AppItem
import app.lawnchair.ui.preferences.components.AppItemPlaceholder
import app.lawnchair.ui.util.keepScrollGesture
import app.lawnchair.util.App
import app.lawnchair.util.appsState
import app.lawnchair.util.requireSystemService
import app.lawnchair.views.ComposeBottomSheet
import com.android.launcher3.Launcher
import com.android.launcher3.R

/** Sheet that creates an app group, opened from the home screen long press menu. */
object AppGroupSheet {

    private const val APP_LIST_MAX_HEIGHT_DP = 260

    fun show(launcher: Launcher) {
        ComposeBottomSheet.show(launcher) {
            CreateAppGroupContent(
                onCreate = { members, name ->
                    AppGroupCreator.create(launcher, members, name)
                    close(true)
                },
                onDismiss = { close(true) },
                modifier = Modifier.padding(bottom = navigationBarHeight(launcher).dp),
            )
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

    @Composable
    private fun CreateAppGroupContent(
        onCreate: (members: List<App>, name: String) -> Unit,
        onDismiss: () -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val context = LocalContext.current
        val apps by appsState()
        val maxMembers = AppGroup.maxMembers(context)
        var memberCount by remember { mutableIntStateOf(AppGroup.MIN_MEMBERS) }
        var name by remember { mutableStateOf("") }
        val selection = remember { mutableStateListOf<App>() }
        val listState = rememberLazyListState()

        fun setMemberCount(count: Int) {
            memberCount = count
            while (selection.size > count) {
                selection.removeAt(selection.lastIndex)
            }
        }

        // Kept across recompositions so that toggling a selection does not have to recompose
        // every row of the list just to hand it a new click listener.
        val toggle: (App) -> Unit = remember {
            { app ->
                if (!selection.remove(app) && selection.size < memberCount) {
                    selection.add(app)
                }
            }
        }

        // The sheet slides up by the keyboard height while the group is being named, so
        // everything below the name field steps aside to keep the rest of it on screen.
        val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
        val forceResizableEnabled = remember { FreeformSupport.isForceResizableEnabled(context) }
        val selectionComplete = selection.size == memberCount
        val needsForceResizable = !forceResizableEnabled && selection.any { it.isNonResizeable }

        ModalBottomSheetContent(
            // The sheet already makes room for the keyboard; without consuming the inset the safe
            // drawing padding inside would add its height a second time.
            modifier = modifier.consumeWindowInsets(WindowInsets.ime),
            title = { Text(stringResource(R.string.app_group)) },
            text = { Text(stringResource(R.string.app_group_description)) },
            buttons = {
                OutlinedButton(onClick = onDismiss) {
                    Text(stringResource(android.R.string.cancel))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = selectionComplete,
                    onClick = { onCreate(selection.toList(), name) },
                ) {
                    Text(stringResource(R.string.app_group_create))
                }
            },
        ) {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.app_group_name)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                )
                if (!keyboardVisible) {
                    // A phone only has room for one size, which leaves nothing to pick between.
                    val hasSizeChoice = maxMembers > AppGroup.MIN_MEMBERS
                    if (hasSizeChoice) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp),
                        ) {
                            for (count in AppGroup.MIN_MEMBERS..maxMembers) {
                                FilterChip(
                                    selected = memberCount == count,
                                    onClick = { setMemberCount(count) },
                                    label = { Text(stringResource(R.string.app_group_member_count, count)) },
                                )
                            }
                        }
                    }
                    Text(
                        text = stringResource(
                            R.string.app_group_selected_count,
                            selection.size,
                            memberCount,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(
                            start = 16.dp,
                            top = if (hasSizeChoice) 8.dp else 16.dp,
                            end = 16.dp,
                            bottom = 8.dp,
                        ),
                    )
                    if (needsForceResizable) {
                        Text(
                            text = stringResource(R.string.app_group_force_resizable_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = APP_LIST_MAX_HEIGHT_DP.dp)
                            .keepScrollGesture(listState),
                    ) {
                        if (apps.isEmpty()) {
                            items(PLACEHOLDER_COUNT) { AppItemPlaceholder() }
                        } else {
                            items(apps, key = { it.key.toString() }) { app ->
                                val selected = app in selection
                                // Once the group is full the remaining apps cannot be added, so
                                // they are shown as unavailable rather than silently ignoring taps.
                                val selectable = selected || !selectionComplete
                                AppItem(
                                    app = app,
                                    onClick = toggle,
                                    enabled = selectable,
                                    endWidget = {
                                        Checkbox(
                                            checked = selected,
                                            onCheckedChange = null,
                                            enabled = selectable,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private const val PLACEHOLDER_COUNT = 8
}
