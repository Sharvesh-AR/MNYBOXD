// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.CallMerge
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.data.db.CategoryEntity
import io.github.sharveshar.mnyboxd.data.repo.MergePreview
import io.github.sharveshar.mnyboxd.data.repo.MergeResult
import io.github.sharveshar.mnyboxd.data.repo.MergeUndo
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.ui.components.CategoryIcons
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.OriginAnchor
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.components.SegmentedSelector
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberReorderState
import io.github.sharveshar.mnyboxd.ui.components.reorderHandle
import io.github.sharveshar.mnyboxd.ui.components.reorderRow
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class CategoriesViewModel(private val repos: Repositories) : ViewModel() {
    val categories: StateFlow<List<CategoryEntity>> = repos.categories.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    suspend fun save(existing: CategoryEntity?, kind: CategoryKind, name: String, icon: String, color: Int): String? {
        val r = if (existing == null) repos.categories.create(name, kind, icon, color) else repos.categories.update(existing.id, name, icon, color)
        return (r as? WriteResult.Rejected)?.reason
    }

    suspend fun setArchived(id: Long, archived: Boolean) = repos.categories.setArchived(id, archived)

    suspend fun delete(id: Long): String? = (repos.categories.deleteIfUnused(id) as? WriteResult.Rejected)?.reason

    fun reorder(kind: CategoryKind, ids: List<Long>) { viewModelScope.launch { repos.categories.reorder(kind, ids) } }

    suspend fun previewMerge(from: Long, into: Long): MergePreview? = repos.categories.previewMerge(from, into)
    suspend fun merge(from: Long, into: Long): MergeResult = repos.categories.merge(from, into)
    suspend fun undoMerge(undo: MergeUndo): Boolean = repos.categories.undoMerge(undo)
}

private data class CategoryEdit(val existing: CategoryEntity?, val kind: CategoryKind, val anchor: OriginAnchor)

@Composable
fun CategoriesScreen(viewModel: CategoriesViewModel, onBack: () -> Unit) {
    val categories by viewModel.categories.collectAsStateWithLifecycle()
    var kind by remember { mutableStateOf(CategoryKind.EXPENSE) }
    var edit by remember { mutableStateOf<CategoryEdit?>(null) }
    var shown by remember { mutableStateOf(false) }
    val addAnchor = rememberOriginAnchor()
    var merging by remember { mutableStateOf<CategoryEdit?>(null) }
    var mergeShown by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
            Text("Categories", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
            IconButton(onClick = { edit = CategoryEdit(null, kind, addAnchor); shown = true }, modifier = Modifier.originAnchor(addAnchor)) {
                Icon(Icons.Rounded.Add, contentDescription = "Add category")
            }
        }
        SegmentedSelector(
            listOf(CategoryKind.EXPENSE, CategoryKind.INCOME), kind,
            { if (it == CategoryKind.EXPENSE) "Expense" else "Income" }, { kind = it },
            Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.sm),
        )
        key(kind) {
            CategoryList(categories.filter { it.kind == kind }, { viewModel.reorder(kind, it) }) { c, anchor -> edit = CategoryEdit(c, kind, anchor); shown = true }
        }
    }
    val inUse = categories.filter { it.kind == edit?.kind && !it.archived && it.id != edit?.existing?.id }
    edit?.let { e ->
        CategoryEditor(viewModel, e, shown, onMerge = if (e.existing != null && inUse.isNotEmpty()) ({ shown = false; merging = e; mergeShown = true }) else null) { shown = false }
    }
    merging?.let { m -> MergePopup(viewModel, m.existing!!, inUse, m.anchor, mergeShown) { mergeShown = false } }
}

/**
 * The categories in use, each with a handle to drag it by, then the archived ones. The new order
 * shows while dragging and is saved when the row is let go.
 */
@Composable
private fun CategoryList(categories: List<CategoryEntity>, onReorder: (List<Long>) -> Unit, onOpen: (CategoryEntity, OriginAnchor) -> Unit) {
    val active = categories.filter { !it.archived }
    val archived = categories.filter { it.archived }
    // The order while dragging, and until what was saved comes back.
    var moved by remember { mutableStateOf<List<Long>?>(null) }
    LaunchedEffect(active) { moved = null }
    val byId = active.associateBy { it.id }
    val rows = moved?.mapNotNull { byId[it] }?.takeIf { it.size == active.size } ?: active
    val current by rememberUpdatedState(rows.map { it.id })
    val haptics = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    fun put(id: Long, at: Int): Boolean {
        val now = moved?.takeIf { it.size == current.size } ?: current
        if (now.getOrNull(at) == id) return false
        moved = now.toMutableList().apply { remove(id); add(at, id) }
        return true
    }
    fun step(id: Long, at: Int): Boolean {
        // The list keeps its first row in place when rows change, which would hide one moved above it.
        listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        put(id, at)
        moved?.let(onReorder)
        return true
    }
    val reorder = rememberReorderState(
        listState,
        canMove = { it is Long && it in current },
        onMove = { id, to ->
            if (put(id as Long, to)) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        },
        onDrop = { moved?.let(onReorder) },
    )
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = Space.xxxl)) {
        itemsIndexed(rows, key = { _, c -> c.id }) { i, c ->
            CategoryRow(
                c,
                if (reorder.dragged == c.id) Modifier.reorderRow(reorder, c.id).background(Mnyboxd.colors.cardElevated) else Modifier.animateItem(),
                handle = if (rows.size < 2) null else Modifier.reorderHandle(reorder, c.id),
                actions = listOfNotNull(
                    if (i > 0) CustomAccessibilityAction("Move up") { step(c.id, i - 1) } else null,
                    if (i < rows.lastIndex) CustomAccessibilityAction("Move down") { step(c.id, i + 1) } else null,
                ),
            ) { a -> onOpen(c, a) }
        }
        if (archived.isNotEmpty()) {
            item(key = "arch") { SectionHeader("Archived", Modifier.padding(horizontal = Space.gutter)) }
            items(archived, key = { it.id }) { c -> CategoryRow(c, Modifier.animateItem()) { a -> onOpen(c, a) } }
        }
    }
}

@Composable
private fun CategoryRow(
    c: CategoryEntity,
    modifier: Modifier,
    /** What makes the handle drag; null shows none. */
    handle: Modifier? = null,
    actions: List<CustomAccessibilityAction> = emptyList(),
    onClick: (OriginAnchor) -> Unit,
) {
    val anchor = rememberOriginAnchor()
    val color = Mnyboxd.colors.categoryPalette[c.colorIndex.coerceIn(0, 9)]
    Row(
        modifier.originAnchor(anchor).fillMaxWidth().clickable { onClick(anchor) }.semantics { if (actions.isNotEmpty()) customActions = actions }
            .heightIn(min = 56.dp).padding(start = Space.gutter, end = if (handle == null) Space.gutter else Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(CategoryIcons.forKey(c.iconKey), if (c.archived) Mnyboxd.colors.muted else color, size = 36.dp)
        Spacer(Modifier.width(Space.md))
        Text(
            c.name, style = MaterialTheme.typography.bodyLarge, color = if (c.archived) Mnyboxd.colors.muted else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).padding(vertical = Space.sm),
        )
        if (handle != null) {
            // TalkBack moves a row with its "Move up" and "Move down" actions instead.
            Box(handle.size(48.dp).testTag("move-${c.id}"), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.DragHandle, contentDescription = null, tint = Mnyboxd.colors.muted)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryEditor(viewModel: CategoriesViewModel, e: CategoryEdit, visible: Boolean, onMerge: (() -> Unit)?, onDismiss: () -> Unit) {
    var name by remember(e) { mutableStateOf(e.existing?.name.orEmpty()) }
    var icon by remember(e) { mutableStateOf(e.existing?.iconKey ?: "other") }
    var color by remember(e) { mutableIntStateOf(e.existing?.colorIndex ?: 0) }
    var error by remember(e) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    OriginPopup(visible = visible, anchor = e.anchor, onDismissRequest = onDismiss) {
        Column(Modifier.padding(Space.xxl).verticalScroll(rememberScrollState())) {
            Text(if (e.existing == null) "New category" else "Edit category", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(Space.lg))
            OutlinedTextField(
                name, { name = it.take(30); error = null }, label = { Text("Name") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words), modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Space.lg))
            Text("Colour", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
            Spacer(Modifier.height(Space.sm))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Mnyboxd.colors.categoryPalette.forEachIndexed { i, c ->
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).border(2.dp, if (i == color) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                            .selectable(i == color, role = Role.RadioButton) { color = i }.semantics { contentDescription = "Colour ${i + 1}" },
                        contentAlignment = Alignment.Center,
                    ) { Box(Modifier.size(26.dp).clip(CircleShape).background(c)) }
                }
            }
            Spacer(Modifier.height(Space.lg))
            val tint = Mnyboxd.colors.categoryPalette[color]
            // Every icon, grouped the way people think about spending (habits included).
            CategoryIcons.groups.forEach { group ->
                Text(group.title, style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
                Spacer(Modifier.height(Space.xs))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    group.icons.forEach { item ->
                        val picked = item.key == icon
                        val ring by animateColorAsState(if (picked) MaterialTheme.colorScheme.onSurface else Color.Transparent, label = "iconRing")
                        val scale by animateFloatAsState(if (picked) 1.08f else 1f, spring(dampingRatio = 0.5f, stiffness = 600f), label = "iconPick")
                        Box(
                            Modifier
                                .size(48.dp)
                                .graphicsLayer { scaleX = scale; scaleY = scale }
                                .clip(CircleShape)
                                .border(2.dp, ring, CircleShape)
                                .selectable(picked, role = Role.RadioButton) {
                                    if (!picked) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    icon = item.key
                                    if (name.isBlank()) name = item.label
                                }
                                .semantics { contentDescription = item.label },
                            contentAlignment = Alignment.Center,
                        ) { IconBadge(item.vector, tint, size = 38.dp) }
                    }
                }
                Spacer(Modifier.height(Space.md))
            }
            Spacer(Modifier.height(Space.lg))
            error?.let {
                Spacer(Modifier.height(Space.sm))
                Text(it, color = Mnyboxd.colors.negative, style = MaterialTheme.typography.bodySmall)
            }
            if (onMerge != null) {
                TextButton(onClick = onMerge) {
                    Icon(Icons.AutoMirrored.Rounded.CallMerge, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(Space.sm))
                    Text("Merge into another category")
                }
            }
            Spacer(Modifier.height(Space.md))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                e.existing?.let { existing ->
                    TextButton(onClick = { scope.launch { viewModel.setArchived(existing.id, !existing.archived); onDismiss() } }) {
                        Text(if (existing.archived) "Restore" else "Archive")
                    }
                    TextButton(onClick = { scope.launch { val err = viewModel.delete(existing.id); if (err == null) onDismiss() else error = err } }) {
                        Text("Delete", color = Mnyboxd.colors.negative)
                    }
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = { scope.launch { val err = viewModel.save(e.existing, e.kind, name, icon, color); if (err == null) onDismiss() else error = err } }) { Text("Save") }
            }
        }
    }
}
