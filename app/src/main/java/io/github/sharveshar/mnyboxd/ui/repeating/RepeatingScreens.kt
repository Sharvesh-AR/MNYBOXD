// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.repeating

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.core.money.AmountInput
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.core.time.SelectableRange
import io.github.sharveshar.mnyboxd.data.db.RecurringEntity
import io.github.sharveshar.mnyboxd.data.repo.RecurringInput
import io.github.sharveshar.mnyboxd.data.repo.RecurringRepository
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.data.repo.WriteResult
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.RecurringStatus
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.domain.recurring.RepeatMath
import io.github.sharveshar.mnyboxd.ui.common.AccountUi
import io.github.sharveshar.mnyboxd.ui.common.CategoryUi
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.components.AmountField
import io.github.sharveshar.mnyboxd.ui.components.CalendarPicker
import io.github.sharveshar.mnyboxd.ui.components.CategoryIcons
import io.github.sharveshar.mnyboxd.ui.components.EmptyState
import io.github.sharveshar.mnyboxd.ui.components.IconBadge
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SegmentedSelector
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.components.TransactionListItem
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.components.rememberOriginAnchor
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate

// --- What the list shows ---------------------------------------------------------------------

@Immutable
data class RepeatingRow(val rule: RecurringEntity, val name: String, val schedule: String, val account: String?, val category: CategoryUi?) {
    val paused get() = rule.status == RecurringStatus.PAUSED
    val next: LocalDate get() = LocalDate.parse(rule.nextDate)
}

/** Repeating transactions, for the list, Home and the Budgets row. */
class RepeatingViewModel(private val repos: Repositories) : ViewModel() {
    val rows: StateFlow<List<RepeatingRow>?> = combine(repos.recurring.observeAll(), repos.accounts.observeWithBalances(), repos.categories.observeAll()) { rules, accounts, cats ->
        val acc = AccountUi.from(accounts).associateBy { it.id }
        val byId = cats.associateBy { it.id }
        rules.map { r ->
            RepeatingRow(
                r,
                RecurringRepository.name(r),
                RepeatMath.describe(r.every, r.interval, LocalDate.parse(r.nextDate).withDayOfMonth(minOf(r.anchorDay, LocalDate.parse(r.nextDate).lengthOfMonth()))),
                acc[r.accountId]?.name,
                r.categoryId?.let(byId::get)?.let(CategoryUi::from),
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val waiting: StateFlow<List<RecurringEntity>> = Today.date.flatMapLatest { repos.recurring.observeWaiting(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    fun consumeMessage() { _message.value = null }

    fun add(id: Long) = viewModelScope.launch { (repos.recurring.addNext(id) as? WriteResult.Rejected)?.let { _message.value = it.reason } }
    fun skip(id: Long) = viewModelScope.launch { repos.recurring.skip(id) }
}

/** "Next: today", "Next: Mon, 5 Jan". */
fun nextText(next: LocalDate, today: LocalDate): String = "Next: " + Formats.relativeDay(next, today)

@Composable
fun RepeatingScreen(viewModel: RepeatingViewModel, onBack: () -> Unit, onOpen: (Long) -> Unit, onAdd: () -> Unit) {
    val rows by viewModel.rows.collectAsStateWithLifecycle()
    val today by Today.date.collectAsStateWithLifecycle()
    SubScreen("Repeating", onBack, actions = {
        IconButton(onClick = onAdd) { Icon(Icons.Rounded.Add, contentDescription = "Add a repeating transaction") }
    }) {
        val list = rows ?: return@SubScreen
        LazyColumn(Modifier.weight(1f)) {
            if (list.isEmpty()) {
                item {
                    EmptyState(
                        Icons.Rounded.Repeat,
                        "Nothing repeats yet",
                        "Add your salary, rent, SIPs or EMIs once, and MNYBOXD adds them on the day, every time. Or choose Repeat when you add a transaction.",
                        action = { Button(onClick = onAdd) { Text("Add one") } },
                    )
                }
            } else {
                val active = list.filter { !it.paused }
                val monthlyOut = active.filter { it.rule.type == TransactionType.EXPENSE }.sumOf { perMonth(it.rule) }
                val monthlyIn = active.filter { it.rule.type == TransactionType.INCOME }.sumOf { perMonth(it.rule) }
                item {
                    SectionCard(Modifier.padding(horizontal = Space.gutter, vertical = Space.md)) {
                        Text("About a month", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
                        Spacer(Modifier.height(Space.xs))
                        Row {
                            Column(Modifier.weight(1f)) {
                                Text(Money.format(monthlyIn), style = MaterialTheme.typography.titleLarge, color = Mnyboxd.colors.positive)
                                Text("comes in", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(Money.format(monthlyOut), style = MaterialTheme.typography.titleLarge)
                                Text("goes out", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                            }
                        }
                    }
                }
                items(list, key = { it.rule.id }) { r -> RepeatingListRow(r, today, Modifier.animateItem()) { onOpen(r.rule.id) } }
            }
            item { Spacer(Modifier.height(Space.xxxl)) }
        }
    }
}

/** Roughly what a rule comes to in a month, for the totals card. */
internal fun perMonth(r: RecurringEntity): Long = when (r.every) {
    RepeatEvery.DAILY -> r.amountPaise * 30 / r.interval
    RepeatEvery.WEEKLY -> r.amountPaise * 52 / 12 / r.interval
    RepeatEvery.MONTHLY -> r.amountPaise / r.interval
    RepeatEvery.YEARLY -> r.amountPaise / 12 / r.interval
}

@Composable
private fun RepeatingListRow(r: RepeatingRow, today: LocalDate, modifier: Modifier, onClick: () -> Unit) {
    SectionCard(modifier.padding(horizontal = Space.gutter, vertical = Space.xs), padding = Space.lg, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                r.category?.let { CategoryIcons.forKey(it.iconKey) } ?: Icons.Rounded.Repeat,
                r.category?.let { Mnyboxd.colors.categoryPalette[it.colorIndex.coerceIn(0, 9)] } ?: MaterialTheme.colorScheme.secondary,
                size = 36.dp,
            )
            Spacer(Modifier.width(Space.md))
            Column(Modifier.weight(1f)) {
                Text(r.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (r.paused) "Paused · ${r.schedule}" else "${r.schedule} · ${nextText(r.next, today)}" + if (!r.rule.autoAdd) " · asks first" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = Mnyboxd.colors.muted,
                    maxLines = 2,
                )
            }
            Spacer(Modifier.width(Space.sm))
            Text(
                (if (r.rule.type == TransactionType.INCOME) "+" else "") + Money.format(r.rule.amountPaise),
                style = MaterialTheme.typography.bodyLarge,
                color = if (r.paused) Mnyboxd.colors.muted else if (r.rule.type == TransactionType.INCOME) Mnyboxd.colors.positive else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** Budgets tab row. */
@Composable
fun RepeatingEntryRow(rows: List<RepeatingRow>?, today: LocalDate, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val active = rows.orEmpty().filter { !it.paused }
    val next = active.minByOrNull { it.next }
    val subtitle = when {
        next != null -> "${active.size} active · ${next.name} ${Formats.relativeDay(next.next, today).replaceFirstChar(Char::lowercase)}"
        rows.orEmpty().isNotEmpty() -> "All paused"
        else -> "Salary, rent or SIPs, added for you on the day"
    }
    SectionCard(modifier.semantics(mergeDescendants = true) { contentDescription = "Repeating transactions, $subtitle" }, padding = Space.lg, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Rounded.Repeat, MaterialTheme.colorScheme.tertiary, size = 36.dp)
            Spacer(Modifier.width(Space.md))
            Column(Modifier.weight(1f)) {
                Text("Repeating", style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = Mnyboxd.colors.muted)
        }
    }
}

/** Home: repeating transactions that ask first and are due. */
@Composable
fun RepeatingDueCard(waiting: List<RecurringEntity>, onAdd: (Long) -> Unit, onSkip: (Long) -> Unit, modifier: Modifier = Modifier) {
    if (waiting.isEmpty()) return
    SectionCard(modifier) {
        Text(if (waiting.size == 1) "Due today" else "${waiting.size} due", style = MaterialTheme.typography.titleMedium)
        waiting.take(3).forEach { r ->
            Row(Modifier.fillMaxWidth().padding(top = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(RecurringRepository.name(r), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(Money.format(r.amountPaise), style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                }
                TextButton(onClick = { onSkip(r.id) }) { Text("Skip") }
                Button(onClick = { onAdd(r.id) }) { Text("Add") }
            }
        }
    }
}

// --- Editing ---------------------------------------------------------------------------------

@Serializable
data class RepeatingForm(
    val type: TransactionType = TransactionType.EXPENSE,
    val amountText: String = "",
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val description: String = "",
    val every: RepeatEvery = RepeatEvery.MONTHLY,
    val interval: Int = 1,
    val start: String = "",
    val end: String? = null,
    val autoAdd: Boolean = true,
    val loaded: Boolean = false,
)

@Immutable
data class RepeatingEditState(
    val form: RepeatingForm = RepeatingForm(),
    val editing: Boolean = false,
    val paused: Boolean = false,
    val accounts: List<AccountUi> = emptyList(),
    val categories: List<CategoryUi> = emptyList(),
    val error: String? = null,
    val busy: Boolean = false,
)

class RepeatingEditViewModel(private val repos: Repositories, private val handle: SavedStateHandle) : ViewModel() {
    private val id = handle.get<Long>("id")?.takeIf { it > 0 }
    private val json = Json { ignoreUnknownKeys = true }
    private val form = MutableStateFlow(handle.get<String>(K_FORM)?.let { runCatching { json.decodeFromString(RepeatingForm.serializer(), it) }.getOrNull() } ?: RepeatingForm())
    private val error = MutableStateFlow<String?>(null)
    private val busy = MutableStateFlow(false)
    private val paused = MutableStateFlow(false)
    private val _done = Channel<Unit>(Channel.BUFFERED)
    val done = _done.receiveAsFlow()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val added = (id?.let { repos.recurring.observeAdded(it) } ?: emptyFlow())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val state: StateFlow<RepeatingEditState> = combine(
        form, repos.accounts.observeWithBalances(), repos.categories.observeAll(), combine(error, busy, paused) { e, b, p -> Triple(e, b, p) },
    ) { f, rows, cats, (e, b, p) ->
        val kind = if (f.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        RepeatingEditState(
            form = f,
            editing = id != null,
            paused = p,
            accounts = AccountUi.from(rows).filter { (!it.archived || it.id == f.accountId || it.id == f.toAccountId) && it.type.holdsBalance },
            categories = cats.filter { it.kind == kind && (!it.archived || it.id == f.categoryId) }.sortedBy { it.sortOrder }.map(CategoryUi::from),
            error = e,
            busy = b,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RepeatingEditState(form = form.value, editing = id != null))

    init {
        viewModelScope.launch {
            val r = id?.let { repos.recurring.get(it) }
            paused.value = r?.status == RecurringStatus.PAUSED
            if (form.value.loaded) return@launch
            if (r != null) {
                set(
                    RepeatingForm(
                        type = r.type, amountText = AmountInput.fromPaise(r.amountPaise).text, accountId = r.accountId, toAccountId = r.toAccountId,
                        categoryId = r.categoryId, description = r.description, every = r.every, interval = r.interval, start = r.nextDate,
                        end = r.endDate, autoAdd = r.autoAdd, loaded = true,
                    ),
                )
            } else {
                val accounts = AccountUi.from(repos.accounts.observeWithBalances().first()).filter { !it.archived && it.type.holdsBalance }
                set(form.value.copy(accountId = accounts.firstOrNull { it.type.isBank }?.id ?: accounts.firstOrNull()?.id, start = repos.recurring.today().toString(), loaded = true))
            }
        }
    }

    private fun set(f: RepeatingForm) {
        form.value = f
        handle[K_FORM] = json.encodeToString(RepeatingForm.serializer(), f)
        error.value = null
    }

    fun setType(t: TransactionType) = set(form.value.copy(type = t, categoryId = if ((t == TransactionType.INCOME) == (form.value.type == TransactionType.INCOME)) form.value.categoryId else null))
    fun setAmount(t: String) = set(form.value.copy(amountText = t))
    fun setAccount(id: Long) = set(form.value.copy(accountId = id, toAccountId = form.value.toAccountId.takeIf { it != id }))
    fun setToAccount(id: Long) = set(form.value.copy(toAccountId = id))
    fun setCategory(id: Long) = set(form.value.copy(categoryId = id))
    fun setDescription(t: String) = set(form.value.copy(description = t.take(120)))
    fun setEvery(e: RepeatEvery) = set(form.value.copy(every = e))
    fun setInterval(n: Int) = set(form.value.copy(interval = n.coerceIn(RepeatMath.INTERVALS)))
    fun setStart(d: LocalDate) = set(form.value.copy(start = d.toString()))
    fun setEnd(d: LocalDate?) = set(form.value.copy(end = d?.toString()))
    fun setAutoAdd(on: Boolean) = set(form.value.copy(autoAdd = on))

    fun save() {
        val f = form.value
        val amount = AmountInput(f.amountText.replace(",", "")).paise
        if (amount == null || !Money.isValidAmount(amount)) { error.value = "Enter an amount"; return }
        val account = f.accountId ?: run { error.value = "Choose an account"; return }
        val input = RecurringInput(
            type = f.type, amountPaise = amount, accountId = account, toAccountId = f.toAccountId, categoryId = f.categoryId,
            description = f.description, every = f.every, interval = f.interval, start = LocalDate.parse(f.start),
            end = f.end?.let(LocalDate::parse), autoAdd = f.autoAdd,
        )
        busy.value = true
        viewModelScope.launch {
            when (val r = if (id == null) repos.recurring.create(input) else repos.recurring.update(id, input)) {
                is WriteResult.Ok -> { _done.send(Unit); if (id == null) repos.recurring.addDue() }
                is WriteResult.Rejected -> error.value = r.reason
            }
            busy.value = false
        }
    }

    fun setPaused(on: Boolean) = viewModelScope.launch { id?.let { repos.recurring.setPaused(it, on); paused.value = on } }
    fun skip() = viewModelScope.launch { id?.let { repos.recurring.skip(it); repos.recurring.get(it)?.let { r -> set(form.value.copy(start = r.nextDate)) } } }
    fun delete() = viewModelScope.launch { id?.let { repos.recurring.delete(it); _done.send(Unit) } }

    private companion object { const val K_FORM = "repeating_form" }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RepeatingEditScreen(viewModel: RepeatingEditViewModel, onClose: () -> Unit) {
    val s by viewModel.state.collectAsStateWithLifecycle()
    val added by viewModel.added.collectAsStateWithLifecycle()
    val today by Today.date.collectAsStateWithLifecycle()
    val f = s.form
    var picking by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val startAnchor = rememberOriginAnchor()
    val endAnchor = rememberOriginAnchor()
    LaunchedEffect(Unit) { viewModel.done.collect { onClose() } }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Close without saving") }
            Text(if (s.editing) "Edit repeating" else "New repeating", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (s.editing) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Rounded.Delete, contentDescription = "Delete") }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
            SegmentedSelector(
                options = listOf(TransactionType.EXPENSE, TransactionType.INCOME, TransactionType.TRANSFER),
                selected = f.type,
                label = { it.label },
                onSelect = viewModel::setType,
                modifier = Modifier.fillMaxWidth(),
            )
            AmountField(f.amountText, viewModel::setAmount, "Amount")
            OutlinedTextField(
                value = f.description, onValueChange = viewModel::setDescription,
                label = { Text("Name") }, placeholder = { Text(if (f.type == TransactionType.INCOME) "e.g. Salary" else "e.g. Rent, SIP, EMI") },
                singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), modifier = Modifier.fillMaxWidth(),
            )
            Field("Repeats") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    RepeatEvery.entries.forEach { e -> SelectChip(f.every == e, e.label, { viewModel.setEvery(e) }) }
                }
                Spacer(Modifier.height(Space.sm))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Every", style = MaterialTheme.typography.bodyMedium)
                    IconButton(onClick = { viewModel.setInterval(f.interval - 1) }, enabled = f.interval > 1) { Text("−", style = MaterialTheme.typography.titleLarge) }
                    Text(
                        if (f.interval == 1) f.every.unit else "${f.interval} ${f.every.unit}s",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { contentDescription = "Every ${f.interval} ${f.every.unit}s" },
                    )
                    IconButton(onClick = { viewModel.setInterval(f.interval + 1) }, enabled = f.interval < 99) { Text("+", style = MaterialTheme.typography.titleLarge) }
                }
            }
            val start = f.start.takeIf { it.isNotEmpty() }?.let(LocalDate::parse) ?: today
            Field(if (s.editing) "Next date" else "First date") {
                OutlinedButton(onClick = { picking = "start" }, modifier = Modifier.originAnchor(startAnchor)) { Text(Formats.relativeDay(start, today) + " · " + RepeatMath.describe(f.every, f.interval, start)) }
            }
            Field("Ends") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    SelectChip(f.end == null, "Never", { viewModel.setEnd(null) })
                    SelectChip(f.end != null, f.end?.let { "On " + Formats.relativeDay(LocalDate.parse(it), today) } ?: "On a date…", { picking = "end" }, modifier = Modifier.originAnchor(endAnchor))
                }
            }
            Field(if (f.type == TransactionType.TRANSFER) "From" else if (f.type == TransactionType.INCOME) "Into" else "Paid from") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    s.accounts.forEach { a -> SelectChip(f.accountId == a.id, a.name, { viewModel.setAccount(a.id) }) }
                }
            }
            if (f.type == TransactionType.TRANSFER) {
                Field("To") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        s.accounts.filter { it.id != f.accountId }.forEach { a -> SelectChip(f.toAccountId == a.id, a.name, { viewModel.setToAccount(a.id) }) }
                    }
                }
            } else {
                Field("Category") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        s.categories.forEach { c ->
                            SelectChip(f.categoryId == c.id, c.name, { viewModel.setCategory(c.id) }, icon = CategoryIcons.forKey(c.iconKey), accent = Mnyboxd.colors.categoryPalette[c.colorIndex.coerceIn(0, 9)])
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Add it by itself", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (f.autoAdd) "Added on the day, with a notification to say so" else "MNYBOXD asks on the day, on Home and with a notification",
                        style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted,
                    )
                }
                Switch(checked = f.autoAdd, onCheckedChange = viewModel::setAutoAdd)
            }
            if (s.editing) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    OutlinedButton(onClick = { viewModel.setPaused(!s.paused) }) {
                        Icon(if (s.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, contentDescription = null)
                        Spacer(Modifier.width(Space.xs))
                        Text(if (s.paused) "Resume" else "Pause")
                    }
                    if (!s.paused) OutlinedButton(onClick = viewModel::skip) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = null)
                        Spacer(Modifier.width(Space.xs))
                        Text("Skip next")
                    }
                }
            }
            s.error?.let { Text(it, color = Mnyboxd.colors.negative, style = MaterialTheme.typography.bodyMedium) }
            if (added.isNotEmpty()) {
                Text("Added so far", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
                Column { added.take(6).forEach { row -> TransactionListItem(row, onClick = {}) } }
            }
            Spacer(Modifier.height(Space.lg))
        }
        Button(
            onClick = viewModel::save, enabled = !s.busy,
            modifier = Modifier.fillMaxWidth().padding(Space.gutter).height(56.dp), shape = RoundedCornerShape(18.dp),
        ) { Text(if (s.editing) "Save changes" else "Start repeating", style = MaterialTheme.typography.titleMedium) }
    }

    OriginPopup(visible = picking != null, anchor = if (picking == "end") endAnchor else startAnchor, onDismissRequest = { picking = null }) {
        val forEnd = picking == "end"
        val start = f.start.takeIf { it.isNotEmpty() }?.let(LocalDate::parse) ?: today
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = Space.lg)) {
            Text(if (forEnd) "Last date" else if (s.editing) "Next date" else "First date", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.xl))
            Spacer(Modifier.height(Space.sm))
            CalendarPicker(
                selected = if (forEnd) f.end?.let(LocalDate::parse) ?: start else start,
                today = today,
                range = if (forEnd) SelectableRange(start, today.plusYears(30)) else SelectableRange(today.minusYears(1), today.plusYears(5)),
                onSelect = { if (forEnd) viewModel.setEnd(it) else viewModel.setStart(it); picking = null },
            )
            if (!forEnd) {
                Text(
                    "A date in the past adds what's been missed since, straight away.",
                    style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted, modifier = Modifier.padding(horizontal = Space.xl),
                )
            }
            TextButton(onClick = { picking = null }, modifier = Modifier.align(Alignment.End).padding(end = Space.lg)) { Text("Cancel") }
        }
    }
    OriginPopup(visible = confirmDelete, anchor = startAnchor, onDismissRequest = { confirmDelete = false }) {
        Column(Modifier.padding(Space.xl)) {
            Text("Stop repeating?", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(Space.sm))
            Text("Nothing more will be added. What's already been added stays.", style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.align(Alignment.End).padding(top = Space.lg)) {
                TextButton(onClick = { confirmDelete = false }) { Text("Keep it") }
                TextButton(onClick = { confirmDelete = false; viewModel.delete() }) { Text("Delete", color = Mnyboxd.colors.negative) }
            }
        }
    }
}

@Composable
private fun Field(label: String, content: @Composable () -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
        Spacer(Modifier.height(Space.sm))
        content()
    }
}
