// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.repo.CsvImportResult
import io.github.sharveshar.mnyboxd.domain.csv.CsvImport
import io.github.sharveshar.mnyboxd.domain.csv.CsvMapping
import io.github.sharveshar.mnyboxd.domain.csv.CsvPlan
import io.github.sharveshar.mnyboxd.domain.csv.CsvTable
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.ui.common.AccountUi
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import io.github.sharveshar.mnyboxd.ui.transactions.OptionPopup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter

@Immutable
data class CsvImportUi(
    val fileName: String? = null,
    val table: CsvTable? = null,
    val mapping: CsvMapping = CsvMapping(),
    val plan: CsvPlan? = null,
    val accountId: Long? = null,
    val alreadyHere: Int = 0,
    val working: Boolean = false,
    val error: String? = null,
    val result: CsvImportResult? = null,
    val accounts: List<AccountUi> = emptyList(),
) {
    val toAdd: Int get() = ((plan?.rows?.size ?: 0) - alreadyHere).coerceAtLeast(0)
}

class CsvImportViewModel(private val repos: Repositories) : ViewModel() {
    private val ui = MutableStateFlow(CsvImportUi())
    private val accounts = repos.accounts.observeWithBalances().map { AccountUi.from(it).filter { a -> !a.archived && a.type != AccountType.DEBIT_CARD } }

    val state: StateFlow<CsvImportUi> = combine(ui, accounts) { u, a -> u.copy(accounts = a, accountId = u.accountId ?: a.firstOrNull()?.id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CsvImportUi())

    fun open(context: Context, uri: Uri) {
        ui.value = CsvImportUi(working = true, accountId = ui.value.accountId)
        viewModelScope.launch {
            class Read(val name: String? = null, val text: String = "", val error: String? = null)
            val read = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = context.contentResolver
                    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                    val bytes = resolver.openInputStream(uri)?.use { it.readNBytesCompat(CsvImport.MAX_BYTES + 1) }
                    when {
                        bytes == null -> Read(error = "That file couldn't be opened.")
                        bytes.size > CsvImport.MAX_BYTES -> Read(error = "That file is larger than 5 MB. Export a shorter period and import it in parts.")
                        else -> Read(name, String(bytes, Charsets.UTF_8))
                    }
                }.getOrElse { Read(error = "That file couldn't be read.") }
            }
            if (read.error != null) {
                ui.value = ui.value.copy(working = false, error = read.error)
                return@launch
            }
            val name = read.name
            val text = read.text
            val table = withContext(Dispatchers.Default) { CsvImport.parse(text) }
            if (table.header.isEmpty() || table.rows.isEmpty()) {
                ui.value = ui.value.copy(working = false, error = "There are no rows in that file. Choose a CSV file with a header row, like a bank statement exported as CSV.")
                return@launch
            }
            ui.value = ui.value.copy(fileName = name, table = table)
            remap(CsvImport.guess(table.header))
        }
    }

    fun remap(m: CsvMapping) {
        val table = ui.value.table ?: return
        ui.value = ui.value.copy(mapping = m, working = true, error = null)
        viewModelScope.launch {
            val plan = withContext(Dispatchers.Default) { CsvImport.plan(table, m) }
            ui.value = ui.value.copy(plan = plan)
            recount()
        }
    }

    fun setAccount(id: Long) {
        ui.value = ui.value.copy(accountId = id)
        viewModelScope.launch { recount() }
    }

    private suspend fun recount() {
        val u = ui.value
        val account = u.accountId ?: state.value.accountId
        val here = if (account != null && u.plan != null) runCatching { repos.csvImport.alreadyHere(u.plan.rows, account) }.getOrDefault(0) else 0
        ui.value = ui.value.copy(alreadyHere = here, working = false)
    }

    fun import() {
        val u = state.value
        val plan = u.plan ?: return
        val account = u.accountId ?: return
        ui.value = ui.value.copy(working = true)
        viewModelScope.launch {
            val r = runCatching { repos.csvImport.import(plan.rows, account) }.getOrNull()
            ui.value = if (r == null) ui.value.copy(working = false, error = "The import didn't finish. Nothing was added.") else ui.value.copy(working = false, result = r)
        }
    }

    fun again() { ui.value = CsvImportUi(accountId = ui.value.accountId) }
}

private fun java.io.InputStream.readNBytesCompat(limit: Long): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val n = read(buf)
        if (n < 0) break
        out.write(buf, 0, n)
        total += n
        if (total >= limit) break
    }
    return out.toByteArray()
}

private enum class Column(val label: String) { DATE("Date"), AMOUNT("Amount"), DEBIT("Money out"), CREDIT("Money in"), DESCRIPTION("Description"), CATEGORY("Category") }

private fun CsvMapping.of(c: Column) = when (c) {
    Column.DATE -> date
    Column.AMOUNT -> amount
    Column.DEBIT -> debit
    Column.CREDIT -> credit
    Column.DESCRIPTION -> description
    Column.CATEGORY -> category
}

private fun CsvMapping.with(c: Column, i: Int) = when (c) {
    Column.DATE -> copy(date = i)
    // One amount column replaces the two, and the other way round.
    Column.AMOUNT -> copy(amount = i, debit = if (i >= 0) -1 else debit, credit = if (i >= 0) -1 else credit)
    Column.DEBIT -> copy(debit = i, amount = if (i >= 0) -1 else amount, type = if (i >= 0) -1 else type)
    Column.CREDIT -> copy(credit = i, amount = if (i >= 0) -1 else amount, type = if (i >= 0) -1 else type)
    Column.DESCRIPTION -> copy(description = i)
    Column.CATEGORY -> copy(category = i)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CsvImportScreen(viewModel: CsvImportViewModel, onBack: () -> Unit) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) viewModel.open(context, uri) }
    var column by rememberSaveable { mutableStateOf<Column?>(null) }
    var pickAccount by rememberSaveable { mutableStateOf(false) }
    val anchors = Column.entries.associateWith { rememberOriginAnchor() }
    val accountAnchor = rememberOriginAnchor()
    val day = DateTimeFormatter.ofPattern("d MMM yyyy")

    SubScreen("Import from CSV", onBack) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter)) {
            val result = s.result
            when {
                result != null -> {
                    SectionCard {
                        Text(if (result.added == 0) "Nothing was added" else "Imported", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(Space.sm))
                        Text(
                            listOfNotNull(
                                "${result.added} added",
                                if (result.alreadyHere > 0) "${result.alreadyHere} were already here" else null,
                                if (result.refused > 0) "${result.refused} left out (dated in the future, or the account is archived)" else null,
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    Spacer(Modifier.height(Space.md))
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        OutlinedButton(onClick = viewModel::again) { Text("Import another") }
                        Button(onClick = onBack) { Text("Done") }
                    }
                }
                s.table == null -> {
                    Text(
                        "Add transactions from a bank statement or another app. Most banks let you download a statement as CSV (or as Excel, which you can save as CSV).\n\n" +
                            "MNYBOXD reads the dates, amounts and descriptions, shows you what it found, and adds nothing until you tap Import. " +
                            "Importing the same file again won't add anything twice. Transfers and refunds are left out.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = Mnyboxd.colors.muted,
                    )
                    Spacer(Modifier.height(Space.xl))
                    Button(
                        onClick = { runCatching { pick.launch(arrayOf("text/csv", "text/comma-separated-values", "text/tab-separated-values", "text/plain", "application/csv", "application/vnd.ms-excel")) } },
                        enabled = !s.working,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    ) {
                        Icon(Icons.Rounded.FileOpen, contentDescription = null)
                        Spacer(Modifier.width(Space.sm))
                        Text("Choose a CSV file")
                    }
                    if (s.working) { Spacer(Modifier.height(Space.lg)); CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally)) }
                }
                else -> {
                    Text(s.fileName ?: "Your file", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${s.table!!.rows.size} rows", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                    Spacer(Modifier.height(Space.lg))
                    Text("Columns", style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
                    Spacer(Modifier.height(Space.xs))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        val m = s.mapping
                        val shown = buildList {
                            add(Column.DATE)
                            if (m.debit >= 0 || m.credit >= 0) { add(Column.DEBIT); add(Column.CREDIT) } else add(Column.AMOUNT)
                            add(Column.DESCRIPTION); add(Column.CATEGORY)
                        }
                        shown.forEach { c ->
                            val i = m.of(c)
                            SelectChip(i >= 0, c.label + ": " + (s.table!!.header.getOrNull(i) ?: "—"), { column = c }, Modifier.originAnchor(anchors.getValue(c)))
                        }
                    }
                    Spacer(Modifier.height(Space.lg))
                    Text("Add to", style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
                    Spacer(Modifier.height(Space.xs))
                    SelectChip(true, s.accounts.firstOrNull { it.id == s.accountId }?.name ?: "Choose an account", { pickAccount = true }, Modifier.originAnchor(accountAnchor))
                    Spacer(Modifier.height(Space.lg))
                    val plan = s.plan
                    if (!s.mapping.complete) {
                        Text("Choose the Date column, and the Amount (or Money out and Money in) columns.", color = Mnyboxd.colors.warning)
                    } else if (plan != null) {
                        SectionCard {
                            Text("${s.toAdd} to add", style = MaterialTheme.typography.titleLarge)
                            val notes = buildList {
                                if (s.alreadyHere > 0) add("${s.alreadyHere} already here")
                                if (plan.unreadable.isNotEmpty()) add("${plan.unreadable.size} couldn't be read")
                                if (plan.skipped > 0) add("${plan.skipped} transfers or refunds left out")
                            }
                            if (notes.isNotEmpty()) Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted)
                            if (plan.rows.isNotEmpty()) {
                                val out = plan.rows.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountPaise }
                                val inn = plan.rows.filter { it.type == TransactionType.INCOME }.sumOf { it.amountPaise }
                                Text("${Money.format(out)} out · ${Money.format(inn)} in · ${plan.rows.minOf { it.date }.format(day)} to ${plan.rows.maxOf { it.date }.format(day)}", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                            }
                        }
                        Spacer(Modifier.height(Space.md))
                        plan.rows.take(6).forEach { r ->
                            Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(r.description.ifBlank { "(no description)" }, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(r.date.format(day) + (r.category?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                                }
                                Text(
                                    (if (r.type == TransactionType.INCOME) "+" else "−") + Money.format(r.amountPaise),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (r.type == TransactionType.INCOME) Mnyboxd.colors.positive else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            HorizontalDivider(color = Mnyboxd.colors.hairline)
                        }
                        if (plan.rows.size > 6) Text("and ${plan.rows.size - 6} more", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, modifier = Modifier.padding(top = Space.sm))
                    }
                }
            }
            s.error?.let { Spacer(Modifier.height(Space.md)); Text(it, color = Mnyboxd.colors.negative) }
            Spacer(Modifier.height(Space.xl))
        }
        if (s.table != null && s.result == null) {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedButton(onClick = viewModel::again, modifier = Modifier.heightIn(min = 52.dp)) { Text("Other file") }
                Button(
                    onClick = viewModel::import,
                    enabled = !s.working && s.toAdd > 0 && s.accountId != null,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                ) {
                    if (s.working) CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp) else Text(if (s.toAdd > 0) "Import ${s.toAdd}" else "Nothing to import")
                }
            }
        }
    }

    Column.entries.forEach { c ->
        val header = s.table?.header.orEmpty()
        OptionPopup(column == c, anchors.getValue(c), c.label, { column = null },
            listOf("Not in this file" to (s.mapping.of(c) < 0)) + header.mapIndexed { i, h -> h.ifBlank { "Column ${i + 1}" } to (s.mapping.of(c) == i) },
        ) { i -> viewModel.remap(s.mapping.with(c, i - 1)); column = null }
    }
    OptionPopup(pickAccount, accountAnchor, "Add to", { pickAccount = false }, s.accounts.map { it.name to (it.id == s.accountId) }) { i ->
        viewModel.setAccount(s.accounts[i].id); pickAccount = false
    }
}
