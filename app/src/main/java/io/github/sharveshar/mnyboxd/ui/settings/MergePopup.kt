// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.sharveshar.mnyboxd.data.db.CategoryEntity
import io.github.sharveshar.mnyboxd.data.repo.BudgetMerge
import io.github.sharveshar.mnyboxd.data.repo.MergePreview
import io.github.sharveshar.mnyboxd.data.repo.MergeResult
import io.github.sharveshar.mnyboxd.ui.budgets.BudgetWords
import io.github.sharveshar.mnyboxd.ui.components.CategoryIcons
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.LocalAppMessages
import io.github.sharveshar.mnyboxd.ui.components.OriginAnchor
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.launch

/** What a merge will do, in words, before it's done. */
internal object MergeWords {
    private fun count(n: Int, one: String, many: String = one + "s") = if (n == 0) null else "$n ${if (n == 1) one else many}"

    /** "42 transactions, 1 subscription and 2 favourites move to Food." */
    fun moves(p: MergePreview): String {
        val parts = listOfNotNull(
            count(p.transactions, "transaction"), count(p.subscriptions, "subscription"),
            count(p.repeating, "repeating entry", "repeating entries"), count(p.favourites, "favourite"),
        )
        if (parts.isEmpty()) return "Nothing is filed under ${p.from.name}."
        val all = if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
        val one = p.transactions + p.subscriptions + p.repeating + p.favourites == 1
        return "$all ${if (one) "moves" else "move"} to ${p.into.name}."
    }

    /** What becomes of the limits; null when there's nothing to say. */
    fun budget(p: MergePreview): String? {
        val from = p.from.name
        val into = p.into.name
        val goes = p.usualBefore
        val stays = p.budget.usual
        val usual = when (p.budget.outcome) {
            BudgetMerge.Outcome.NONE -> null
            BudgetMerge.Outcome.ADDED_UP -> "The two budgets are added up: $into gets ${BudgetWords.perPeriod(stays!!.amountPaise, stays.period)}."
            BudgetMerge.Outcome.KEEPS_OWN -> "$into keeps its budget of ${BudgetWords.perPeriod(stays!!.amountPaise, stays.period)}. The one for $from, ${BudgetWords.perPeriod(goes!!.amountPaise, goes.period)}, is removed."
            BudgetMerge.Outcome.REMOVED -> "The budget for $from, ${BudgetWords.perPeriod(goes!!.amountPaise, goes.period)}, is removed. $into has none."
        }
        val months = if (p.monthLimits == 0) null else "Amounts set for $from for a single month are added to $into's where they can be, and removed where they can't."
        return listOfNotNull(usual, months).joinToString(" ").ifEmpty { null }
    }
}

/** Choosing the category [from] is merged into, then what that does, then doing it. */
@Composable
internal fun MergePopup(viewModel: CategoriesViewModel, from: CategoryEntity, choices: List<CategoryEntity>, anchor: OriginAnchor, visible: Boolean, onDismiss: () -> Unit) {
    val messages = LocalAppMessages.current
    val scope = rememberCoroutineScope()
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDismiss) {
        // What was open stays drawn while the pop-up closes, even once the category is gone.
        val category = remember { from }
        val list = remember { choices }
        var into by remember { mutableStateOf<CategoryEntity?>(null) }
        var preview by remember { mutableStateOf<MergePreview?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        LaunchedEffect(into) {
            error = null
            preview = null
            val target = into ?: return@LaunchedEffect
            preview = viewModel.previewMerge(category.id, target.id)
            if (preview == null) error = GONE
        }
        val target = into
        if (target == null) {
            Column(Modifier.padding(vertical = Space.lg)) {
                Text("Merge ${category.name} into…", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.xl, vertical = Space.sm).semantics { heading() })
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    list.forEach { c ->
                        Row(
                            Modifier.fillMaxWidth().clickable { into = c }.heightIn(min = 56.dp).padding(horizontal = Space.xl, vertical = Space.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconBadge(CategoryIcons.forKey(c.iconKey), Mnyboxd.colors.categoryPalette[c.colorIndex.coerceIn(0, 9)], size = 36.dp)
                            Spacer(Modifier.width(Space.md))
                            Text(c.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        } else {
            Column(Modifier.padding(Space.xl).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Text("Merge ${category.name} into ${target.name}?", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                preview?.let { p ->
                    Text(MergeWords.moves(p), style = MaterialTheme.typography.bodyLarge)
                    MergeWords.budget(p)?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                    Text(
                        "${category.name} is then removed, from past months too. No amounts change, and you can undo it straight afterwards.",
                        style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted,
                    )
                }
                error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.negative) }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { into = null }) { Text("Back") }
                    Spacer(Modifier.width(Space.sm))
                    Button(
                        enabled = preview != null && !busy,
                        onClick = {
                            busy = true
                            scope.launch {
                                when (val r = viewModel.merge(category.id, target.id)) {
                                    is MergeResult.Rejected -> { error = GONE; preview = null; busy = false }
                                    is MergeResult.Merged -> {
                                        onDismiss()
                                        messages?.showUndo("${category.name} merged into ${target.name}") {
                                            if (!viewModel.undoMerge(r.undo)) messages.show("Couldn't undo it. ${target.name} is gone, or the name ${category.name} is used again.")
                                        }
                                    }
                                }
                            }
                        },
                    ) { Text("Merge") }
                }
            }
        }
    }
}

private const val GONE = "These two can't be merged any more. One of them has changed."
