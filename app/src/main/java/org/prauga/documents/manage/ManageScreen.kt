// SPDX-FileCopyrightText: 2026 Debayan G <debz.exe@gmail.com>
// SPDX-FileCopyrightText: 2026 Saalim Quadri <danascape@gmail.com>
// SPDX-License-Identifier: GPL-3.0-or-later

package org.prauga.documents.manage

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.prauga.pvot.coreui.PvotEmptyContent
import com.prauga.pvot.coreui.UiState
import com.prauga.pvot.designsystem.components.PvotScreen
import com.prauga.pvot.designsystem.components.PvotScreenDefaults
import com.prauga.pvot.designsystem.components.PvotSegmentedControl
import com.prauga.pvot.designsystem.components.button.PvotFab
import com.prauga.pvot.designsystem.components.button.PvotIconButton
import com.prauga.pvot.designsystem.components.button.PvotIconButtonDefaults
import com.prauga.pvot.designsystem.components.list.PvotListGroup
import com.prauga.pvot.designsystem.components.list.PvotListRow
import com.prauga.pvot.designsystem.components.textfield.PvotTextField
import com.prauga.pvot.designsystem.motion.pvotReveal
import com.prauga.pvot.designsystem.navigation.LocalPvotNavBarSizes
import com.prauga.pvot.designsystem.theme.PvotSpacing
import org.prauga.documents.R
import org.prauga.documents.common.DocumentEffects
import org.prauga.documents.common.DocumentSort
import org.prauga.documents.library.data.ManagedDocument

/** [onMessage] shows the outcome of an action, such as a failed rename. */
@Composable
fun ManageScreen(
    state: LazyListState,
    topPadding: Dp,
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ManageViewModel = hiltViewModel(),
) {
    DocumentEffects(viewModel.effects, onMessage)
    // Folders can change outside the app; re-list them each time the screen comes into view.
    LifecycleResumeEffect(viewModel) {
        viewModel.onEvent(ManageEvent.Refresh)
        onPauseOrDispose {}
    }
    val uiState by viewModel.state.collectAsStateWithLifecycle()
    val manage = (uiState as? UiState.Success)?.data ?: return
    ManageContent(manage, viewModel::onEvent, state, topPadding, modifier)
}

private const val FOLDERS_REVEAL_INDEX = 0
private const val SEARCH_REVEAL_INDEX = 1
private const val SORT_REVEAL_INDEX = 2
private const val DOCUMENTS_REVEAL_INDEX = 3

@Stable
private class ManageOverlays {
    var showTrash by mutableStateOf(false)
    var actionsFor by mutableStateOf<ManagedDocument?>(null)
    var renaming by mutableStateOf<ManagedDocument?>(null)
    var showNewSheet by mutableStateOf(false)
    var creatingType by mutableStateOf<NewFileType?>(null)
}

@Composable
private fun ManageContent(
    manage: ManageUiState,
    onEvent: (ManageEvent) -> Unit,
    state: LazyListState,
    topPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val overlays = remember { ManageOverlays() }
    var searchQuery by rememberSaveable { mutableStateOf(manage.searchQuery) }

    val pickFolder =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri != null) onEvent(ManageEvent.AddFolder(uri))
        }

    ManageOverlaySheets(overlays, manage, onEvent)

    if (manage.folders.isEmpty()) {
        ManageEmptyScreen(
            state = state,
            topPadding = topPadding,
            onAddFolder = { pickFolder.launch(null) },
            modifier = modifier,
        )
        return
    }

    Box(modifier = modifier) {
        ManageLibrary(
            manage = manage,
            onEvent = onEvent,
            overlays = overlays,
            searchQuery = searchQuery,
            onSearchQueryChange = {
                searchQuery = it
                onEvent(ManageEvent.Search(it))
            },
            onAddFolder = { pickFolder.launch(null) },
            state = state,
            topPadding = topPadding,
            modifier = Modifier.fillMaxSize(),
        )
        PvotFab(
            icon = painterResource(R.drawable.ic_plus),
            onClick = { overlays.showNewSheet = true },
            contentDescription = stringResource(R.string.manage_new_document),
            modifier =
                Modifier.align(Alignment.BottomEnd)
                    .padding(
                        end = PvotSpacing.L,
                        bottom = PvotSpacing.L + LocalPvotNavBarSizes.current.barHeight,
                    ),
        )
    }
}

@Composable
private fun ManageOverlaySheets(
    overlays: ManageOverlays,
    manage: ManageUiState,
    onEvent: (ManageEvent) -> Unit,
) {
    val untitledName = stringResource(R.string.manage_new_untitled)

    if (overlays.showTrash) {
        RecentlyDeletedSheet(
            documents = manage.trashedDocuments,
            onDismiss = { overlays.showTrash = false },
            onRestore = { onEvent(ManageEvent.Restore(it)) },
            onDeleteForever = { onEvent(ManageEvent.DeleteForever(it)) },
        )
    }

    overlays.actionsFor?.let { managed ->
        DocumentActionsSheet(
            document = managed.document,
            onDismiss = { overlays.actionsFor = null },
            onShare = { onEvent(ManageEvent.Share(managed)) },
            onRename = { overlays.renaming = managed },
            onSelect = { onEvent(ManageEvent.SelectOnly(managed.document.uri)) },
            onDelete = { onEvent(ManageEvent.Delete(managed)) },
        )
    }

    overlays.renaming?.let { managed ->
        RenameDialog(
            managed = managed,
            onDismiss = { overlays.renaming = null },
            onRename = { newName ->
                onEvent(ManageEvent.Rename(managed, newName))
                overlays.renaming = null
            },
        )
    }

    if (overlays.showNewSheet) {
        NewDocumentSheet(
            onDismiss = { overlays.showNewSheet = false },
            onPickType = { type -> overlays.creatingType = type },
        )
    }

    overlays.creatingType?.let { type ->
        NewFileNameDialog(
            type = type,
            onDismiss = { overlays.creatingType = null },
            onCreate = { name ->
                onEvent(ManageEvent.Create(type, name.ifBlank { untitledName }))
                overlays.creatingType = null
            },
        )
    }
}

@Composable
private fun ManageEmptyScreen(
    state: LazyListState,
    topPadding: Dp,
    onAddFolder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PvotScreen(
        modifier = modifier,
        state = state,
        contentPadding = PvotScreenDefaults.contentPadding(top = topPadding),
    ) {
        item {
            Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                PvotEmptyContent(
                    message = stringResource(R.string.manage_empty),
                    icon = {
                        Icon(painterResource(R.drawable.ic_folder), contentDescription = null)
                    },
                    actionLabel = stringResource(R.string.manage_add_folder),
                    onAction = onAddFolder,
                )
            }
        }
    }
}

@Composable
private fun ManageLibrary(
    manage: ManageUiState,
    onEvent: (ManageEvent) -> Unit,
    overlays: ManageOverlays,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onAddFolder: () -> Unit,
    state: LazyListState,
    topPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val selectedUris = manage.selectedUris
    PvotScreen(
        modifier = modifier,
        state = state,
        contentPadding = PvotScreenDefaults.contentPadding(top = topPadding),
    ) {
        if (selectedUris.isNotEmpty()) {
            item {
                SelectionToolbar(
                    count = selectedUris.size,
                    onSelectAll = { onEvent(ManageEvent.SelectAll) },
                    onShare = { onEvent(ManageEvent.ShareSelected) },
                    onDelete = { onEvent(ManageEvent.DeleteSelected) },
                    onCancel = { onEvent(ManageEvent.ClearSelection) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item {
            FoldersGroup(
                manage = manage,
                onEvent = onEvent,
                onAddFolder = onAddFolder,
                onShowTrash = { overlays.showTrash = true },
                modifier = Modifier.fillMaxWidth().pvotReveal(FOLDERS_REVEAL_INDEX),
            )
        }
        if (manage.documents.isNotEmpty()) {
            item {
                DocumentSearchField(
                    query = searchQuery,
                    onQueryChange = onSearchQueryChange,
                    modifier = Modifier.fillMaxWidth().pvotReveal(SEARCH_REVEAL_INDEX),
                )
            }
            item {
                DocumentSortControl(
                    sort = manage.sort,
                    onSort = { onEvent(ManageEvent.Sort(it)) },
                    modifier =
                        Modifier.fillMaxWidth()
                            .padding(top = PvotSpacing.S)
                            .pvotReveal(SORT_REVEAL_INDEX),
                )
            }
        }
        item {
            DocumentsSection(
                manage = manage,
                onEvent = onEvent,
                onMore = { overlays.actionsFor = it },
                modifier = Modifier.fillMaxWidth().pvotReveal(DOCUMENTS_REVEAL_INDEX),
            )
        }
    }
}

@Composable
private fun FoldersGroup(
    manage: ManageUiState,
    onEvent: (ManageEvent) -> Unit,
    onAddFolder: () -> Unit,
    onShowTrash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PvotListGroup(
        modifier = modifier,
        title = stringResource(R.string.manage_section_folders),
    ) {
        manage.folders.forEach { folder ->
            item {
                PvotListRow(
                    title = folder.displayName,
                    leading = {
                        Icon(painterResource(R.drawable.ic_folder), contentDescription = null)
                    },
                    trailing = {
                        PvotIconButton(
                            icon = painterResource(R.drawable.ic_x),
                            contentDescription =
                                stringResource(R.string.manage_remove_folder, folder.displayName),
                            onClick = { onEvent(ManageEvent.RemoveFolder(folder.treeUri)) },
                            size = PvotIconButtonDefaults.SmallSize,
                        )
                    },
                )
            }
        }
        item {
            PvotListRow(
                title = stringResource(R.string.manage_add_folder),
                leading = {
                    Icon(painterResource(R.drawable.ic_folder_plus), contentDescription = null)
                },
                onClick = onAddFolder,
            )
        }
        item {
            PvotListRow(
                title =
                    stringResource(
                        R.string.manage_recently_deleted,
                        manage.trashedDocuments.size,
                    ),
                leading = { Icon(painterResource(R.drawable.ic_trash), contentDescription = null) },
                onClick = onShowTrash,
            )
        }
    }
}

@Composable
private fun DocumentSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    PvotTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = stringResource(R.string.manage_search_placeholder),
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon =
            if (query.isNotEmpty()) {
                {
                    PvotIconButton(
                        icon = painterResource(R.drawable.ic_x),
                        contentDescription = stringResource(R.string.manage_search_clear),
                        onClick = { onQueryChange("") },
                        size = dimensionResource(R.dimen.icon_button_compact),
                    )
                }
            } else {
                null
            },
        singleLine = true,
        modifier = modifier,
    )
}

@Composable
private fun DocumentSortControl(
    sort: DocumentSort,
    onSort: (DocumentSort) -> Unit,
    modifier: Modifier = Modifier,
) {
    PvotSegmentedControl(
        options =
            listOf(
                stringResource(R.string.manage_sort_name),
                stringResource(R.string.manage_sort_date),
                stringResource(R.string.manage_sort_size),
            ),
        selectedIndex = sort.ordinal,
        onSelect = { onSort(DocumentSort.entries[it]) },
        modifier = modifier,
    )
}

@Composable
private fun DocumentsSection(
    manage: ManageUiState,
    onEvent: (ManageEvent) -> Unit,
    onMore: (ManagedDocument) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedUris = manage.selectedUris
    val onDocumentClick: (ManagedDocument) -> Unit = { managed ->
        if (selectedUris.isNotEmpty()) {
            onEvent(ManageEvent.ToggleSelection(managed.document.uri))
        } else {
            onEvent(ManageEvent.Open(managed))
        }
    }
    when {
        manage.visibleDocuments.isEmpty() ->
            NoDocumentsText(searching = manage.documents.isNotEmpty(), modifier = modifier)
        manage.gridView ->
            DocumentGrid(
                manage = manage,
                onDocumentClick = onDocumentClick,
                onMore = onMore,
                modifier = modifier,
            )
        else ->
            PvotListGroup(
                modifier = modifier,
                title = stringResource(R.string.manage_section_documents),
            ) {
                manage.visibleDocuments.forEach { managed ->
                    item {
                        DocumentListRow(
                            managed = managed,
                            selected = managed.document.uri in selectedUris,
                            inSelectionMode = selectedUris.isNotEmpty(),
                            onClick = { onDocumentClick(managed) },
                            onLongClick = {
                                onEvent(ManageEvent.ToggleSelection(managed.document.uri))
                            },
                            onMore = { onMore(managed) },
                        )
                    }
                }
            }
    }
}

/** As many columns as fit at the cards' least width, stretched so the rows fill the width. */
@Composable
private fun DocumentGrid(
    manage: ManageUiState,
    onDocumentClick: (ManagedDocument) -> Unit,
    onMore: (ManagedDocument) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedUris = manage.selectedUris
    val gap = PvotSpacing.M
    val minWidth = dimensionResource(R.dimen.manage_grid_card_min_width)
    BoxWithConstraints(modifier) {
        val columns = ((maxWidth + gap) / (minWidth + gap)).toInt().coerceAtLeast(1)
        // Whole pixels, rounded down: a fraction over the row width would push the last card down.
        val cardWidth =
            with(LocalDensity.current) {
                ((constraints.maxWidth - gap.roundToPx() * (columns - 1)) / columns).toDp()
            }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap),
            maxItemsInEachRow = columns,
        ) {
            manage.visibleDocuments.forEach { managed ->
                DocumentGridCard(
                    managed = managed,
                    selected = managed.document.uri in selectedUris,
                    inSelectionMode = selectedUris.isNotEmpty(),
                    onClick = { onDocumentClick(managed) },
                    onMore = { onMore(managed) },
                    modifier = Modifier.width(cardWidth),
                )
            }
        }
    }
}
