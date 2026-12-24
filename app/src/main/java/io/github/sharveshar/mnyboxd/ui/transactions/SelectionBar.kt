// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.transactions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Luggage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.TripEntity
import io.github.sharveshar.mnyboxd.data.repo.BulkResult
import io.github.sharveshar.mnyboxd.ui.common.AccountUi
import io.github.sharveshar.mnyboxd.ui.components.LocalAppMessages
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The transactions chosen in Activity, all of them on the list as it is now, and what can be done with them. */
data class Selection(
    val ids: Set<Long> = emptySet(),
    /** Money in less money out; transfers count as nothing. */
    val netPaise: Long = 0,
    /** Everything on the list is chosen. */
    val all: Boolean = false,
    /** Categories at least one of them can have, named for the list. */
    val categories: List<Pair<Long, String>> = emptyList(),
    val trips: List<TripEntity> = emptyList(),
    val accounts: List<AccountUi> = emptyList(),
) {
    val active get() = ids.isNotEmpty()
}

/** What's said about a change to many transactions. */
internal object BulkWords {
    fun transactions(n: Int) = if (n == 1) "1 transaction" else "%,d transactions".format(java.util.Locale.ENGLISH, n)
    private fun count(n: Int) = "%,d".format(java.util.Locale.ENGLISH, n)

    /** "12 changed", or "12 changed, 2 left as they were". */
    fun changed(r: BulkResult) = when {
        r.changed == 0 -> "Nothing to change there"
        r.left == 0 -> "${count(r.changed)} changed"
        else -> "${count(r.changed)} changed, ${count(r.left)} left as ${if (r.left == 1) "it was" else "they were"}"
    }

    /** "12 deleted", or "12 deleted, 1 kept because it has a refund". */
    fun deleted(r: BulkResult): String {
        val why = if (r.left == 1) "it has a refund" else "they have refunds"
        return when {
            r.changed == 0 -> "Nothing deleted, as $why. Select the refund too"
            r.left == 0 -> "${count(r.changed)} deleted"
            else -> "${count(r.changed)} deleted, ${count(r.left)} kept because $why"
        }
    }
}

private enum class BulkPopup { NONE, CATEGORY, TRIP, ACCOUNT, DELETE }

/** How many are chosen, what they come to, and what to do with them. */
@Composable
internal fun SelectionBar(
    selection: Selection,
    viewModel: TransactionsViewModel,
    /** Outlives the bar: a change that has begun is finished, and can be undone, whatever happens to the bar. */
    scope: CoroutineScope,
    topInset: Dp,
) {
    val messages = LocalAppMessages.current
    var popup by remember { mutableStateOf(BulkPopup.NONE) }
    val categoryAnchor = rememberOriginAnchor()
    val tripAnchor = rememberOriginAnchor()
    val accountAnchor = rememberOriginAnchor()
    val deleteAnchor = rememberOriginAnchor()

    fun run(words: (BulkResult) -> String, change: suspend () -> BulkResult) {
        scope.launch {
            val r = change()
            val undo = r.undo
            if (undo == null) messages?.show(words(r))
            else messages?.showUndo(words(r)) {
                val back = viewModel.undo(undo)
                if (back < r.changed) messages.show("$back of ${r.changed} put back. The rest have changed since.")
            }
        }
    }

    Column(Modifier.background(MaterialTheme.colorScheme.background).padding(top = topInset)) {
        Row(Modifier.fillMaxWidth().padding(start = Space.xs, end = Space.sm), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = viewModel::clearSelection) { Icon(Icons.Rounded.Close, contentDescription = "Stop selecting") }
            Column(Modifier.weight(1f).padding(horizontal = Space.xs)) {
                Text(
                    "%,d selected".format(java.util.Locale.ENGLISH, selection.ids.size), style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
                )
                if (selection.netPaise != 0L) Text(Money.format(selection.netPaise, signed = true), style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
            }
            IconButton(onClick = { popup = BulkPopup.DELETE }, modifier = Modifier.originAnchor(deleteAnchor)) {
                Icon(Icons.Rounded.Delete, contentDescription = "Delete selected", tint = Mnyboxd.colors.negative)
            }
        }
        LazyRow(contentPadding = PaddingValues(horizontal = Space.gutter, vertical = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (!selection.all) item { SelectChip(false, "Select all", viewModel::selectAll, icon = Icons.Rounded.DoneAll) }
            if (selection.categories.isNotEmpty()) {
                item { SelectChip(false, "Change category", { popup = BulkPopup.CATEGORY }, Modifier.originAnchor(categoryAnchor), icon = Icons.Rounded.Category) }
                if (selection.trips.isNotEmpty()) item { SelectChip(false, "Set trip", { popup = BulkPopup.TRIP }, Modifier.originAnchor(tripAnchor), icon = Icons.Rounded.Luggage) }
                if (selection.accounts.isNotEmpty()) item { SelectChip(false, "Move to account", { popup = BulkPopup.ACCOUNT }, Modifier.originAnchor(accountAnchor), icon = Icons.Rounded.AccountBalanceWallet) }
            }
        }
        HorizontalDivider(color = Mnyboxd.colors.hairline)
    }

    val close = { popup = BulkPopup.NONE }
    OptionPopup(popup == BulkPopup.CATEGORY, categoryAnchor, "Change category to", close, selection.categories.map { it.second to false }) { i ->
        val id = selection.categories[i].first
        run(BulkWords::changed) { viewModel.changeCategory(id) }
    }
    OptionPopup(popup == BulkPopup.TRIP, tripAnchor, "Put on a trip", close, listOf("No trip" to false) + selection.trips.map { it.name to false }) { i ->
        val id = if (i == 0) null else selection.trips[i - 1].id
        run(BulkWords::changed) { viewModel.changeTrip(id) }
    }
    OptionPopup(popup == BulkPopup.ACCOUNT, accountAnchor, "Move to account", close, selection.accounts.map { it.name to false }) { i ->
        val id = selection.accounts[i].id
        run(BulkWords::changed) { viewModel.changeAccount(id) }
    }
    OriginPopup(visible = popup == BulkPopup.DELETE, anchor = deleteAnchor, onDismissRequest = close) {
        // What was asked stays drawn while the pop-up closes.
        val count = remember { selection.ids.size }
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text("Delete ${BulkWords.transactions(count)}?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text("Balances and budgets will be as if ${if (count == 1) "it" else "they"} never happened. You can undo it straight afterwards.", style = MaterialTheme.typography.bodyLarge)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = close) { Text("Cancel") }
                Spacer(Modifier.width(Space.sm))
                Button(
                    onClick = { close(); run(BulkWords::deleted) { viewModel.deleteSelected() } },
                    colors = ButtonDefaults.buttonColors(containerColor = Mnyboxd.colors.negative, contentColor = MaterialTheme.colorScheme.background),
                ) { Text("Delete") }
            }
        }
    }
}

/**
 * A [list] with a [bar] that can appear above it without the rows moving: the row being held when
 * it appears stays under the finger. [content] gets the space to leave above the first row.
 */
@Composable
internal fun ListUnderBar(list: LazyListState, topInset: Dp, bar: (@Composable () -> Unit)?, content: @Composable (top: Dp) -> Unit) {
    val shown = remember { IntArray(1) { UNKNOWN } }
    Layout(contents = listOf({ bar?.invoke() }, { content(if (bar == null) topInset else 0.dp) })) { (bars, lists), constraints ->
        val above = bars.map { it.measure(constraints.copy(minHeight = 0)) }
        val barHeight = above.sumOf { it.height }
        // Where the first row starts, from the top of the screen.
        val start = maxOf(barHeight, topInset.roundToPx())
        val by = if (shown[0] == UNKNOWN) 0 else start - shown[0]
        if (by != 0) Snapshot.withoutReadObservation { list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset + by) }
        shown[0] = start
        val below = lists.map { it.measure(constraints.copy(minHeight = 0, maxHeight = (constraints.maxHeight - barHeight).coerceAtLeast(0))) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            below.forEach { it.place(0, barHeight) }
            above.forEach { it.place(0, 0) }
        }
    }
}

private const val UNKNOWN = -1
