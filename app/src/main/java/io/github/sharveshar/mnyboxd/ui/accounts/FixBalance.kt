// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.ui.common.AccountUi
import io.github.sharveshar.mnyboxd.ui.components.LocalAppMessages
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.OriginAnchor
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.launch
import java.util.UUID

/** "My bank says something else": type the real balance and choose what happens to the difference. */
@Composable
internal fun FixBalancePopup(visible: Boolean, anchor: OriginAnchor, a: AccountUi, hidden: Boolean, viewModel: AccountsViewModel, onDone: () -> Unit) {
    val messages = LocalAppMessages.current
    val scope = rememberCoroutineScope()
    val card = a.type == AccountType.CREDIT_CARD
    var text by remember(visible) { mutableStateOf("") }
    var record by remember(visible) { mutableStateOf(true) }
    var error by remember(visible) { mutableStateOf<String?>(null) }
    var busy by remember(visible) { mutableStateOf(false) }
    val clientRef = remember(visible) { UUID.randomUUID().toString() }
    val typed = Money.parseRupees(text)
    val actual = typed?.let { if (card) -it else it }
    val difference = actual?.let { it - a.balancePaise }
    // Owing less on a card is usually a payment, which is a transfer and never income.
    val canRecord = !(card && difference != null && difference > 0)
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDone) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.xl)) {
            Text("Fix balance", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(Space.sm))
            Text(
                when {
                    hidden -> "Type what ${a.name} really has. MNYBOXD works out the difference."
                    card -> "MNYBOXD says you owe ${Money.format(a.outstandingPaise)}. What does your card's app say?"
                    else -> "MNYBOXD says ${Money.format(a.balancePaise)}. What does ${if (a.type.isBank) "your bank" else "${a.name}"} really have?"
                },
                style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted,
            )
            Spacer(Modifier.height(Space.lg))
            AmountField(text, { text = it; error = null }, if (card) "Amount you owe" else "Real balance")
            if (difference == 0L) {
                Text("That matches. Nothing to fix.", style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.positive, modifier = Modifier.padding(top = Space.sm))
            } else if (difference != null) {
                val amount = if (hidden) "The difference" else Money.format(kotlin.math.abs(difference))
                Spacer(Modifier.height(Space.md))
                if (canRecord) {
                    Choice(record, if (difference < 0) "Count it as spending" else "Count it as income", "$amount is added today as \"Balance correction\". Best if you forgot to add something.") { record = true }
                    Choice(!record, "Only fix the balance", "Spending and income stay as they are.") { record = false }
                } else {
                    Text(
                        "$amount less than MNYBOXD thought. If you paid the bill, add that as a transfer instead, so your bank balance goes down too. Fixing it here changes only this card.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.negative, modifier = Modifier.padding(top = Space.sm)) }
            Row(Modifier.fillMaxWidth().padding(top = Space.lg), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDone) { Text("Cancel") }
                Spacer(Modifier.width(Space.sm))
                Button(
                    enabled = !busy && difference != null && difference != 0L,
                    onClick = {
                        busy = true
                        scope.launch {
                            error = viewModel.fixBalance(a, actual!!, record && canRecord, clientRef)
                            busy = false
                            if (error == null) { onDone(); messages?.show("Balance fixed") }
                        }
                    },
                ) { Text("Fix balance") }
            }
        }
    }
}

@Composable
private fun Choice(selected: Boolean, title: String, body: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).heightIn(min = 56.dp).padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null)
        Spacer(Modifier.width(Space.md))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(body, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
        }
    }
}
