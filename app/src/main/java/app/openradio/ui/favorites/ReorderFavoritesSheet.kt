package app.openradio.ui.favorites

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.openradio.R
import app.openradio.domain.FavoriteReorder
import app.openradio.domain.SavedStation
import app.openradio.ui.components.StationArt
import app.openradio.ui.localizedStationCountry
import app.openradio.ui.stationDisplayName

/**
 * Drag-and-drop editor for the custom favorites order. Drag a row by its handle, or long-press
 * anywhere on it. TalkBack users get Move up / down / to top / to bottom actions instead.
 * [stations] arrive in their current custom order; [onSave] receives the new order of their ids.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReorderFavoritesSheet(
    title: String,
    stations: List<SavedStation>,
    onSave: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val byId = remember(stations) { stations.associateBy { it.station.id } }
    var orderedIds by rememberSaveable(
        stateSaver = listSaver(
            save = { it },
            restore = { it.toList() },
        ),
    ) {
        mutableStateOf(stations.map { it.station.id })
    }
    val order = remember(orderedIds, byId, stations) {
        val kept = orderedIds.mapNotNull { byId[it] }
        val seen = kept.mapTo(HashSet()) { it.station.id }
        kept + stations.filterNot { it.station.id in seen }
    }
    // pointerInput(id) keeps its initial lambda alive for the entire drag gesture, so closures
    // inside it must read currentOrder through State rather than capturing a stale local List.
    val currentOrder by rememberUpdatedState(order)
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val edgePx = with(LocalDensity.current) { 56.dp.toPx() }
    val stepPx = with(LocalDensity.current) { 10.dp.toPx() }

    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    fun clampDragOffset(id: String) {
        val info = listState.layoutInfo
        val dragged = info.visibleItemsInfo.firstOrNull { it.key == id } ?: return
        val minOffset = (info.viewportStartOffset - dragged.offset).toFloat()
        val maxOffset = (info.viewportEndOffset - dragged.size - dragged.offset).toFloat()
        if (minOffset <= maxOffset) {
            dragOffset = dragOffset.coerceIn(minOffset, maxOffset)
        }
    }

    fun moveTo(from: Int, to: Int) {
        val ids = currentOrder.map { it.station.id }
        if (from == to || from !in ids.indices) return
        // Keep the viewport still when the first visible row is involved; otherwise the list
        // would scroll to follow that row's key.
        val first = listState.firstVisibleItemIndex
        if (from == first || to == first) {
            listState.requestScrollToItem(first, listState.firstVisibleItemScrollOffset)
        }
        orderedIds = FavoriteReorder.move(ids, from, to)
    }

    fun swapUnderFinger() {
        val id = draggingId ?: return
        val liveOrder = currentOrder
        val visible = listState.layoutInfo.visibleItemsInfo
        val dragged = visible.firstOrNull { it.key == id } ?: return
        val from = liveOrder.indexOfFirst { it.station.id == id }
        // Wait for layout to catch up with the previous swap before swapping again.
        if (from < 0 || dragged.index != from) return
        val center = dragged.offset + dragOffset + dragged.size / 2f
        val target = visible.firstOrNull { it.key != id && center >= it.offset && center < it.offset + it.size }
            ?: return
        val to = liveOrder.indexOfFirst { it.station.id == target.key }
        if (to < 0 || to == from) return
        moveTo(from, to)
        // The row jumps to the target's slot; shift the drag offset so it stays under the finger
        // even when rows have different heights (e.g. with and without a subtitle line).
        dragOffset = adjustedDragOffsetAfterSwap(
            currentOffset = dragOffset,
            draggedOffset = dragged.offset,
            draggedSize = dragged.size,
            targetOffset = target.offset,
            targetSize = target.size,
            movingDown = from < to,
        )
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
    }

    fun startDrag(id: String) {
        if (draggingId != null) return
        draggingId = id
        dragOffset = 0f
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun endDrag(id: String) {
        if (draggingId != id) return
        draggingId = null
        dragOffset = 0f
    }

    fun onDragDelta(id: String, deltaY: Float) {
        if (draggingId != id) return
        dragOffset += deltaY
        clampDragOffset(id)
        swapUnderFinger()
    }

    // Scroll while a row is held near the top or bottom edge, so long lists can be reordered.
    LaunchedEffect(draggingId) {
        val id = draggingId ?: return@LaunchedEffect
        while (draggingId == id) {
            withFrameNanos { }
            swapUnderFinger()
            val delta = edgeScrollDelta(listState, id, dragOffset, edgePx, stepPx)
            if (delta != 0f) {
                val consumed = listState.scrollBy(delta)
                if (consumed != 0f) {
                    // Content moved by `consumed`; move the row with the finger, not with the content.
                    dragOffset += consumed
                    clampDragOffset(id)
                    swapUnderFinger()
                }
            }
        }
    }

    val moveUpLabel = stringResource(R.string.reorder_move_up)
    val moveToTopLabel = stringResource(R.string.reorder_move_to_top)
    val moveDownLabel = stringResource(R.string.reorder_move_down)
    val moveToBottomLabel = stringResource(R.string.reorder_move_to_bottom)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // Dragging rows must not drag the sheet; Cancel, Save, back and the scrim still close it.
        sheetGesturesEnabled = false,
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Text(
                        stringResource(R.string.reorder_instructions),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                Spacer(Modifier.width(8.dp))
                FilledTonalButton(onClick = { onSave(order.map { it.station.id }) }) {
                    Text(stringResource(R.string.reorder_save_order))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                itemsIndexed(order, key = { _, s -> s.station.id }) { index, saved ->
                    val id = saved.station.id
                    val isDragging = id == draggingId
                    ReorderRow(
                        saved = saved,
                        position = index + 1,
                        isDragging = isDragging,
                        modifier = Modifier
                            .then(
                                if (isDragging) {
                                    Modifier.zIndex(1f).graphicsLayer { translationY = dragOffset }
                                } else {
                                    Modifier.animateItem()
                                },
                            )
                            .semantics {
                                val i = order.indexOfFirst { it.station.id == id }
                                customActions = buildList {
                                    if (i > 0) {
                                        add(CustomAccessibilityAction(moveUpLabel) { moveTo(i, i - 1); true })
                                        add(CustomAccessibilityAction(moveToTopLabel) { moveTo(i, 0); true })
                                    }
                                    if (i in 0 until order.lastIndex) {
                                        add(CustomAccessibilityAction(moveDownLabel) { moveTo(i, i + 1); true })
                                        add(CustomAccessibilityAction(moveToBottomLabel) { moveTo(i, order.lastIndex); true })
                                    }
                                }
                            },
                        bodyModifier = Modifier.pointerInput(id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { startDrag(id) },
                                onDragEnd = { endDrag(id) },
                                onDragCancel = { endDrag(id) },
                                onDrag = { change, amount ->
                                    change.consume()
                                    onDragDelta(id, amount.y)
                                },
                            )
                        },
                        handleModifier = Modifier.pointerInput(id) {
                            detectDragGestures(
                                onDragStart = { startDrag(id) },
                                onDragEnd = { endDrag(id) },
                                onDragCancel = { endDrag(id) },
                                onDrag = { change, amount ->
                                    change.consume()
                                    onDragDelta(id, amount.y)
                                },
                            )
                        },
                    )
                }
            }
        }
    }
}

/**
 * Computes the updated visual `dragOffset` after swapping the dragged row with [targetOffset]/[targetSize]
 * so the dragged row remains directly under the finger even when rows have different heights.
 */
internal fun adjustedDragOffsetAfterSwap(
    currentOffset: Float,
    draggedOffset: Int,
    draggedSize: Int,
    targetOffset: Int,
    targetSize: Int,
    movingDown: Boolean,
): Float {
    val newLayoutOffset = if (movingDown) targetOffset + targetSize - draggedSize else targetOffset
    return currentOffset + (draggedOffset - newLayoutOffset)
}

/** Pixels to scroll this frame while the dragged row is held near a list edge, else 0. */
private fun edgeScrollDelta(state: LazyListState, id: String, dragOffset: Float, edgePx: Float, stepPx: Float): Float {
    val info = state.layoutInfo
    val dragged = info.visibleItemsInfo.firstOrNull { it.key == id } ?: return 0f
    val top = dragged.offset + dragOffset
    val bottom = top + dragged.size
    return when {
        top < info.viewportStartOffset + edgePx && state.canScrollBackward -> -stepPx
        bottom > info.viewportEndOffset - edgePx && state.canScrollForward -> stepPx
        else -> 0f
    }
}

@Composable
private fun ReorderRow(
    saved: SavedStation,
    position: Int,
    isDragging: Boolean,
    modifier: Modifier,
    bodyModifier: Modifier,
    handleModifier: Modifier,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 3.dp)
            .clip(shape)
            .background(
                if (isDragging) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerLow,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            bodyModifier
                .weight(1f)
                .padding(start = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                position.toString(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(28.dp),
            )
            StationArt(saved.station, 40.dp, cornerRadius = 10.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stationDisplayName(saved.station),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = listOfNotNull(
                    localizedStationCountry(LocalResources.current, saved.station.country),
                ).plus(saved.collections).joinToString(" · ")
                if (sub.isNotEmpty()) {
                    Text(
                        sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Box(
            handleModifier.size(48.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Filled.DragHandle,
                contentDescription = null,
                tint = if (isDragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
