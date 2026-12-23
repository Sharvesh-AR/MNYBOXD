// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.AmountInput
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.FavouriteEntity
import io.github.sharveshar.mnyboxd.data.repo.FavouriteRepository
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.ui.common.CategoryUi
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.CategoryIcons
import io.github.sharveshar.mnyboxd.ui.components.EmptyState
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.theme.AmountStyle
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class FavouriteRow(val favourite: FavouriteEntity, val category: CategoryUi?, val account: String?, val usable: Boolean)

class FavouritesViewModel(private val repos: Repositories) : ViewModel() {
    val rows: StateFlow<List<FavouriteRow>?> = combine(repos.favourites.observeAll(), repos.accounts.observeWithBalances(), repos.categories.observeAll()) { all, accounts, categories ->
        all.map { f ->
            val a = accounts.firstOrNull { it.account.id == f.accountId }?.account
            val c = categories.firstOrNull { it.id == f.categoryId }
            FavouriteRow(f, c?.let(CategoryUi::from), a?.name, usable = a?.archived == false && c?.archived == false)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun save(id: Long, name: String, amount: String): String? =
        (repos.favourites.update(id, name, Money.parseRupees(amount) ?: 0) as? WriteResult.Rejected)?.reason

    fun delete(id: Long) = viewModelScope.launch { repos.favourites.delete(id) }
    fun moveUp(id: Long) = viewModelScope.launch { repos.favourites.moveUp(id) }
}

/** Settings → Favourites: rename them, change their amounts, put them in order, or delete them. */
@Composable
fun FavouritesScreen(viewModel: FavouritesViewModel, onBack: () -> Unit) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<FavouriteEntity?>(null) }
    SubScreen("Favourites", onBack) {
        val list = rows ?: return@SubScreen
        if (list.isEmpty()) {
            EmptyState(Icons.Rounded.Star, "No favourites yet", "In Quick Add, fill in something you buy often and tap Favourite. Next time it's one tap.")
            return@SubScreen
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.xxxl)) {
            item(key = "note") {
                Text(
                    "Tap one in Quick Add, or on the Favourites widget, to add it straight away. In Quick Add, touch and hold to change it first. The first four fit on the widget.",
                    style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted,
                    modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.sm),
                )
            }
            itemsIndexed(list, key = { _, r -> r.favourite.id }) { i, r ->
                val f = r.favourite
                val anchor = rememberOriginAnchor()
                SectionCard(Modifier.padding(horizontal = Space.gutter, vertical = Space.xs).originAnchor(anchor), padding = Space.lg, onClick = { editing = f }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(r.category?.let { CategoryIcons.forKey(it.iconKey) } ?: Icons.Rounded.Star, MaterialTheme.colorScheme.secondary)
                        Spacer(Modifier.width(Space.md))
                        Column(Modifier.weight(1f)) {
                            Text(f.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (r.usable) listOfNotNull(r.category?.name, r.account).joinToString(" · ") else "Not offered: its account or category is archived",
                                style = MaterialTheme.typography.bodySmall, color = if (r.usable) Mnyboxd.colors.muted else Mnyboxd.colors.warning,
                            )
                        }
                        Text(Money.format(f.amountPaise), style = AmountStyle.compact)
                        if (i > 0) IconButton(onClick = { viewModel.moveUp(f.id) }) { Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move ${f.name} up", tint = Mnyboxd.colors.muted) }
                    }
                }
                EditFavourite(editing?.takeIf { it.id == f.id }, anchor, viewModel) { editing = null }
            }
        }
    }
}

@Composable
private fun EditFavourite(f: FavouriteEntity?, anchor: io.github.sharveshar.mnyboxd.ui.components.OriginAnchor, viewModel: FavouritesViewModel, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    OriginPopup(visible = f != null, anchor = anchor, onDismissRequest = onDone) {
        // What was open stays drawn while the pop-up closes.
        val shown = remember { f } ?: return@OriginPopup
        var name by remember { mutableStateOf(shown.name) }
        var amount by remember { mutableStateOf(AmountInput.fromPaise(shown.amountPaise).text) }
        var error by remember { mutableStateOf<String?>(null) }
        Column(Modifier.padding(Space.xl)) {
            Text("Change favourite", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(Space.lg))
            OutlinedTextField(name, { name = it.take(FavouriteRepository.MAX_NAME); error = null }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(Space.sm))
            AmountField(amount, { amount = it; error = null }, "Amount")
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.negative, modifier = Modifier.padding(top = Space.xs)) }
            Spacer(Modifier.height(Space.sm))
            Text("What it already added doesn't change.", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
            Row(Modifier.fillMaxWidth().padding(top = Space.md), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { viewModel.delete(shown.id); onDone() }) { Text("Delete", color = Mnyboxd.colors.negative) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDone) { Text("Cancel") }
                TextButton(onClick = { scope.launch { error = viewModel.save(shown.id, name, amount); if (error == null) onDone() } }) { Text("Save") }
            }
        }
    }
}
