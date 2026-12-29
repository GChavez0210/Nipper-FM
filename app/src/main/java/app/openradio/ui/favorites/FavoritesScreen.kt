package app.openradio.ui.favorites

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.HeartBroken
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.openradio.R
import app.openradio.domain.FavoriteSort
import app.openradio.domain.FavoritesLayout
import app.openradio.domain.FavoritesQuery
import app.openradio.domain.PresetOrdering
import app.openradio.domain.SavedStation
import app.openradio.domain.Station
import app.openradio.ui.AppViewModel
import app.openradio.ui.labelRes
import app.openradio.ui.components.CompactNeuSearchField
import app.openradio.ui.components.CustomStreamDialog
import app.openradio.ui.components.GroupAssignDialog
import app.openradio.ui.components.LastStationShortcutCard
import app.openradio.ui.components.MessagePanel
import app.openradio.ui.components.NeuDropdownSelector
import app.openradio.ui.components.NeuMenuOption
import app.openradio.ui.components.NipperTopBar
import app.openradio.ui.components.PinButton
import app.openradio.ui.components.SectionHeader
import app.openradio.ui.components.StationArt
import app.openradio.ui.components.StationCover
import app.openradio.ui.components.StationLogoDialog
import app.openradio.ui.components.StationRow
import app.openradio.ui.stationDisplayName
import app.openradio.ui.theme.LocalNeumorphicStyle
import app.openradio.ui.theme.neuRaised

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoritesScreen(
    vm: AppViewModel,
    currentStationId: String?,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = true,
    onOpenSettings: () -> Unit = {},
    onOpenNowPlaying: () -> Unit = {},
) {
    val favorites by vm.favorites.collectAsState()
    val recents by vm.recents.collectAsState()
    val failedIds by vm.failedIds.collectAsState()
    val groups by vm.favoriteGroups.collectAsState()
    val selectedGroup by vm.selectedGroup.collectAsState()
    val lastStation by vm.lastStation.collectAsState()

    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var editingStationGroup by remember { mutableStateOf<SavedStation?>(null) }
    var editingStationLogo by remember { mutableStateOf<Station?>(null) }
    var actionSheetStation by remember { mutableStateOf<SavedStation?>(null) }
    var confirmingDeleteGroup by remember { mutableStateOf<String?>(null) }
    var showCarPresetsSheet by remember { mutableStateOf(false) }
    var showNewGroupDialog by remember { mutableStateOf(false) }
    var showCustomStreamDialog by remember { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showReorderSheet by rememberSaveable { mutableStateOf(false) }
    val favoritesPrefs by vm.favoritesPrefs.collectAsState()
    // Saved, so the chosen order survives restarts and also orders the favorites in Android Auto.
    val sort = favoritesPrefs.sort
    val gridLayout = favoritesPrefs.layout == FavoritesLayout.Grid
    val visibleRecents = if (favoritesPrefs.showRecents) recents else emptyList()

    val pinned = remember(favorites) {
        favorites.filter { it.pinnedOrder != null }.sortedBy { it.pinnedOrder }
    }
    val scopedFavorites = remember(favorites, selectedGroup) {
        favorites.filter { saved ->
            selectedGroup == null || saved.inCollection(selectedGroup!!)
        }
    }
    val filteredFavorites = remember(scopedFavorites, searchQuery, sort) {
        FavoritesQuery.apply(scopedFavorites, searchQuery, sort)
    }

    val quickAccess = remember(pinned, visibleRecents, favorites) {
        (pinned + visibleRecents + favorites)
            .distinctBy { it.station.id }
            .take(4)
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val gridColumns = ((maxWidth.value.toInt() - 32) / GRID_TILE_MIN_DP).coerceIn(3, 8)
        Column(Modifier.fillMaxSize()) {
        NipperTopBar(
            title = stringResource(R.string.nav_favorites),
            actions = {
                if (favorites.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            vm.setFavoritesLayout(if (gridLayout) FavoritesLayout.List else FavoritesLayout.Grid)
                        },
                    ) {
                        Icon(
                            if (gridLayout) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView,
                            contentDescription = stringResource(
                                if (gridLayout) R.string.favorites_show_list else R.string.favorites_show_grid,
                            ),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { showCarPresetsSheet = true }) {
                        Icon(
                            Icons.Filled.DirectionsCar,
                            contentDescription = stringResource(R.string.favorites_manage_car_presets),
                            tint = if (pinned.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = { showCustomStreamDialog = true }) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = stringResource(R.string.explore_add_custom_stream),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = stringResource(R.string.action_settings),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )

        if (favorites.isEmpty() && visibleRecents.isEmpty()) {
            Column(Modifier.weight(1f).fillMaxWidth()) {
                if (currentStationId == null && lastStation != null) {
                    val last = lastStation!!
                    LastStationShortcutCard(
                        station = last,
                        onOpenReady = { vm.openLastStationReady(last, onOpened = onOpenNowPlaying) },
                        onPlayNow = { vm.play(last) },
                    )
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    MessagePanel(
                        stringResource(R.string.favorites_empty_title),
                        stringResource(R.string.favorites_empty_body),
                        actionLabel = stringResource(R.string.explore_add_custom_stream),
                        onAction = { showCustomStreamDialog = true },
                    )
                }
            }
        } else {
            if (favorites.isNotEmpty()) {
                // Unified recessed search bar + sort pill
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CompactNeuSearchField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = stringResource(R.string.favorites_filter_placeholder),
                        onSearch = { focusManager.clearFocus() },
                        modifier = Modifier.weight(1f),
                    )
                    NeuDropdownSelector(
                        label = stringResource(sort.labelRes()),
                        active = sort != FavoriteSort.RecentlyAdded,
                        leadingIcon = Icons.AutoMirrored.Filled.Sort,
                        options = FavoriteSort.entries.map { NeuMenuOption(stringResource(it.labelRes()), it) },
                        onSelect = vm::setFavoriteSort,
                    )
                    if (scopedFavorites.size >= 2) {
                        IconButton(onClick = { showReorderSheet = true }) {
                            Icon(
                                Icons.Filled.SwapVert,
                                contentDescription = stringResource(R.string.favorites_reorder),
                                tint = if (sort == FavoriteSort.Custom) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }

                // One-tap horizontal Collections pill strip
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    item(key = "col-all") {
                        CollectionChip(
                            label = stringResource(R.string.favorites_collection_all, favorites.size),
                            selected = selectedGroup == null,
                            onClick = { vm.selectGroup(null) },
                        )
                    }
                    items(groups, key = { "col-$it" }) { group ->
                        val count = favorites.count { it.inCollection(group) }
                        CollectionChip(
                            label = if (count > 0) "$group ($count)" else group,
                            selected = selectedGroup == group,
                            onClick = { vm.selectGroup(if (selectedGroup == group) null else group) },
                        )
                    }
                    item(key = "col-new") {
                        CollectionChip(
                            label = stringResource(R.string.favorites_collection_new_chip),
                            selected = false,
                            onClick = { showNewGroupDialog = true },
                        )
                    }
                    if (selectedGroup != null) {
                        item(key = "col-delete") {
                            CollectionChip(
                                label = stringResource(R.string.favorites_collection_delete_chip, selectedGroup!!),
                                selected = false,
                                isDestructive = true,
                                onClick = { confirmingDeleteGroup = selectedGroup },
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                if (currentStationId == null && lastStation != null && searchQuery.isBlank() && selectedGroup == null) {
                    item(key = "fav-last-station") {
                        val last = lastStation!!
                        LastStationShortcutCard(
                            station = last,
                            onOpenReady = { vm.openLastStationReady(last, onOpened = onOpenNowPlaying) },
                            onPlayNow = { vm.play(last) },
                        )
                    }
                }

                // Compact 2-column quick-play grid (like Spotify quick shortcuts)
                if (searchQuery.isBlank() && selectedGroup == null && quickAccess.size >= 2) {
                    item(key = "quick-grid-header") {
                        SectionHeader(stringResource(R.string.favorites_quick_play))
                    }
                    item(key = "quick-grid") {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            quickAccess.chunked(2).forEach { pair ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    pair.forEach { saved ->
                                        QuickPlayTile(
                                            station = saved.station,
                                            isCurrent = saved.station.id == currentStationId,
                                            onClick = { vm.play(saved.station) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                if (favorites.isNotEmpty()) {
                    item(key = "fav-list-header") {
                        SectionHeader(
                            text = selectedGroup ?: stringResource(R.string.favorites_saved_stations),
                            trailing = "${filteredFavorites.size}",
                        )
                    }

                    if (filteredFavorites.isEmpty() && searchQuery.isNotBlank()) {
                        item(key = "fav-no-match") {
                            MessagePanel(
                                stringResource(R.string.favorites_no_matches),
                                stringResource(R.string.favorites_no_matches_body, searchQuery.trim()),
                            )
                        }
                    } else if (filteredFavorites.isEmpty() && selectedGroup != null) {
                        item(key = "fav-empty-col") {
                            MessagePanel(
                                stringResource(R.string.favorites_empty_collection_title, selectedGroup!!),
                                stringResource(R.string.favorites_empty_collection_body),
                            )
                        }
                    } else if (gridLayout) {
                        val rows = filteredFavorites.chunked(gridColumns)
                        items(rows, key = { row -> "fav-row-" + row.first().station.id }) { row ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                row.forEach { saved ->
                                    FavoriteGridTile(
                                        saved = saved,
                                        isCurrent = saved.station.id == currentStationId,
                                        isPlaying = isPlaying,
                                        failed = saved.failedLastAttempt || saved.station.id in failedIds,
                                        onClick = { vm.play(saved.station) },
                                        onOptions = { actionSheetStation = saved },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(gridColumns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    } else {
                        itemsIndexed(filteredFavorites, key = { _, s -> "fav-" + s.station.id }) { _, saved ->
                            StationRow(
                                station = saved.station,
                                isFavorite = true,
                                isCurrent = saved.station.id == currentStationId,
                                isPlaying = isPlaying,
                                failedLastAttempt = saved.failedLastAttempt || saved.station.id in failedIds,
                                onClick = { vm.play(saved.station) },
                                onToggleFavorite = { vm.toggleFavorite(saved.station) },
                                trailing = {
                                    IconButton(
                                        onClick = { actionSheetStation = saved },
                                        modifier = Modifier.size(38.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.MoreVert,
                                            contentDescription = stringResource(
                                                R.string.favorites_options_for,
                                                stationDisplayName(saved.station),
                                            ),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }

                if (visibleRecents.isNotEmpty() && searchQuery.isBlank() && selectedGroup == null) {
                    item(key = "recents-header") { SectionHeader(stringResource(R.string.favorites_recently_played)) }
                    itemsIndexed(visibleRecents, key = { _, s -> "rec-" + s.station.id }) { _, saved ->
                        StationRow(
                            station = saved.station,
                            isFavorite = saved.isFavorite,
                            isCurrent = saved.station.id == currentStationId,
                            isPlaying = isPlaying,
                            failedLastAttempt = saved.failedLastAttempt || saved.station.id in failedIds,
                            onClick = { vm.play(saved.station) },
                            onToggleFavorite = { vm.toggleFavorite(saved.station) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        }
    }

    // Per-station clean bottom sheet (Collections, Car Preset, Custom Logo)
    actionSheetStation?.let { saved ->
        val isPinned = saved.pinnedOrder != null
        ModalBottomSheet(onDismissRequest = { actionSheetStation = null }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StationArt(saved.station, 48.dp, cornerRadius = 11.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            stationDisplayName(saved.station),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val collectionsLabel = if (saved.collections.isEmpty()) {
                            stringResource(R.string.favorites_not_in_collection)
                        } else {
                            saved.collections.joinToString(" · ")
                        }
                        Text(
                            collectionsLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                SheetActionRow(
                    icon = Icons.Outlined.Folder,
                    label = stringResource(R.string.favorites_manage_collections),
                    subtitle = if (saved.collections.isEmpty()) {
                        stringResource(R.string.favorites_manage_collections_hint)
                    } else {
                        saved.collections.joinToString(", ")
                    },
                    onClick = {
                        actionSheetStation = null
                        editingStationGroup = saved
                    },
                )
                SheetActionRow(
                    icon = Icons.Filled.DirectionsCar,
                    label = stringResource(
                        if (isPinned) R.string.favorites_remove_car_preset else R.string.favorites_pin_car_preset,
                    ),
                    subtitle = pluralStringResource(
                        R.plurals.favorites_car_preset_slots,
                        PresetOrdering.MAX_PINS,
                        pinned.size,
                        PresetOrdering.MAX_PINS,
                    ),
                    onClick = {
                        vm.togglePin(saved.station, isPinned)
                        actionSheetStation = null
                    },
                )
                SheetActionRow(
                    icon = Icons.Filled.Image,
                    label = stringResource(
                        if (saved.station.customLogoUrl != null) {
                            R.string.favorites_change_custom_logo
                        } else {
                            R.string.favorites_set_custom_logo
                        },
                    ),
                    subtitle = stringResource(R.string.favorites_custom_logo_subtitle),
                    onClick = {
                        actionSheetStation = null
                        editingStationLogo = saved.station
                    },
                )
                SheetActionRow(
                    icon = Icons.Filled.HeartBroken,
                    label = stringResource(R.string.favorites_remove_from_favorites),
                    subtitle = stringResource(R.string.favorites_remove_from_favorites_subtitle),
                    onClick = {
                        vm.toggleFavorite(saved.station)
                        actionSheetStation = null
                    },
                )
            }
        }
    }

    if (showReorderSheet && scopedFavorites.size >= 2) {
        val group = selectedGroup
        // Start from what is on screen; saving makes it the custom order.
        ReorderFavoritesSheet(
            title = if (group == null) {
                stringResource(R.string.favorites_reorder)
            } else {
                stringResource(R.string.favorites_reorder_group, group)
            },
            stations = FavoritesQuery.apply(scopedFavorites, "", sort),
            onSave = { ids ->
                vm.saveFavoriteOrder(ids)
                showReorderSheet = false
            },
            onDismiss = { showReorderSheet = false },
        )
    }

    // Dedicated Android Auto Car Presets sheet
    if (showCarPresetsSheet) {
        ModalBottomSheet(onDismissRequest = { showCarPresetsSheet = false }) {
            CarPresetsManagerSheet(
                pinned = pinned,
                unpinnedFavorites = favorites.filter { it.pinnedOrder == null },
                onMove = vm::movePin,
                onTogglePin = vm::togglePin,
            )
        }
    }

    editingStationGroup?.let { saved ->
        GroupAssignDialog(
            station = saved.station,
            groups = groups,
            currentGroups = saved.collections,
            onSaveGroups = { chosen -> vm.setStationGroups(saved.station, chosen) },
            onCreateGroup = vm::createGroup,
            onEditLogo = { editingStationLogo = saved.station },
            onDismiss = { editingStationGroup = null },
        )
    }

    editingStationLogo?.let { station ->
        StationLogoDialog(
            station = station,
            onSaveUrl = { url -> vm.setStationCustomLogoUrl(station, url) },
            onPickImageUri = { uri -> vm.setStationCustomLogoFromUri(context, station, uri) },
            onRemoveCustomLogo = { vm.clearStationCustomLogo(station) },
            onDismiss = { editingStationLogo = null },
        )
    }

    confirmingDeleteGroup?.let { groupName ->
        AlertDialog(
            onDismissRequest = { confirmingDeleteGroup = null },
            title = { Text(stringResource(R.string.favorites_delete_collection_title, groupName)) },
            text = {
                Text(
                    stringResource(R.string.favorites_delete_collection_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        vm.deleteGroup(groupName)
                        confirmingDeleteGroup = null
                    },
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDeleteGroup = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showNewGroupDialog) {
        NewGroupDialog(
            onCreate = {
                vm.createGroup(it)
                showNewGroupDialog = false
            },
            onDismiss = { showNewGroupDialog = false },
        )
    }

    if (showCustomStreamDialog) {
        CustomStreamDialog(
            vm = vm,
            initialGroup = selectedGroup,
            onDismiss = { showCustomStreamDialog = false },
        )
    }
}

private const val GRID_TILE_MIN_DP = 104

/** A favorite in the grid layout: tap plays, long-press (or the TalkBack action) opens its options. */
@Composable
private fun FavoriteGridTile(
    saved: SavedStation,
    isCurrent: Boolean,
    isPlaying: Boolean,
    failed: Boolean,
    onClick: () -> Unit,
    onOptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(16.dp)
    val playLabel = stringResource(R.string.action_play)
    val optionsLabel = stringResource(R.string.action_options)
    val failedLabel = stringResource(R.string.favorites_failed_last_attempt)
    Column(
        modifier
            .clip(shape)
            .combinedClickable(
                onClickLabel = playLabel,
                onLongClickLabel = optionsLabel,
                onLongClick = onOptions,
                onClick = onClick,
            )
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .then(if (isCurrent) Modifier.border(2.dp, accent, shape) else Modifier),
        ) {
            StationCover(saved.station, Modifier.fillMaxSize(), cornerRadius = 16.dp)
            if (isCurrent && isPlaying) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .size(10.dp)
                        .clip(RoundedCornerShape(50))
                        .background(accent),
                )
            }
            if (failed) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(10.dp)
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.error),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = stationDisplayName(saved.station),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
            color = if (isCurrent) accent else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { if (failed) stateDescription = failedLabel },
        )
    }
}

@Composable
private fun QuickPlayTile(
    station: Station,
    isCurrent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = modifier
            .height(58.dp)
            .neuRaised(
                shape = shape,
                elevation = 4.dp,
                accentGlow = if (isCurrent) accent else null,
            )
            .clickable(onClick = onClick)
            .padding(end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StationArt(station, 58.dp, cornerRadius = 14.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            text = stationDisplayName(station),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (isCurrent) accent else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun CollectionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    isDestructive: Boolean = false,
) {
    val accent = MaterialTheme.colorScheme.primary
    val err = MaterialTheme.colorScheme.error
    val isDark = LocalNeumorphicStyle.current.isDark
    val shape = RoundedCornerShape(50)
    val bg = when {
        isDestructive -> err.copy(alpha = 0.14f)
        selected -> accent
        isDark -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fg = when {
        isDestructive -> err
        selected -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = if (selected || isDestructive) Color.Transparent else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    Box(
        modifier = Modifier
            .height(34.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
        )
    }
}

@Composable
private fun SheetActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CarPresetsManagerSheet(
    pinned: List<SavedStation>,
    unpinnedFavorites: List<SavedStation>,
    onMove: (Int, Int) -> Unit,
    onTogglePin: (Station, Boolean) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.favorites_car_presets_title), style = MaterialTheme.typography.titleLarge)
            Text(
                "${pinned.size} / ${PresetOrdering.MAX_PINS}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.favorites_car_presets_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            if (pinned.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.favorites_car_presets_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            } else {
                itemsIndexed(pinned, key = { _, s -> "sheet-pin-${s.station.id}" }) { index, saved ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StationArt(saved.station, 42.dp, cornerRadius = 10.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            stationDisplayName(saved.station),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { onMove(index, index - 1) }, enabled = index > 0, modifier = Modifier.size(36.dp)) {
                            Icon(
                                Icons.Filled.ArrowUpward,
                                stringResource(R.string.favorites_move_station_up, stationDisplayName(saved.station)),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        IconButton(onClick = { onMove(index, index + 1) }, enabled = index < pinned.lastIndex, modifier = Modifier.size(36.dp)) {
                            Icon(
                                Icons.Filled.ArrowDownward,
                                stringResource(R.string.favorites_move_station_down, stationDisplayName(saved.station)),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        PinButton(pinned = true, name = stationDisplayName(saved.station), onToggle = { onTogglePin(saved.station, true) })
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                }
            }

            if (unpinnedFavorites.isNotEmpty() && pinned.size < PresetOrdering.MAX_PINS) {
                item {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        stringResource(R.string.favorites_car_presets_add),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                items(unpinnedFavorites, key = { "sheet-add-${it.station.id}" }) { saved ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onTogglePin(saved.station, false) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StationArt(saved.station, 38.dp, cornerRadius = 9.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            stationDisplayName(saved.station),
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        PinButton(pinned = false, name = stationDisplayName(saved.station), onToggle = { onTogglePin(saved.station, false) })
                    }
                }
            }
        }
    }
}

@Composable
private fun NewGroupDialog(onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.favorites_new_collection)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.favorites_collection_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = { onCreate(name) },
                enabled = name.isNotBlank(),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
