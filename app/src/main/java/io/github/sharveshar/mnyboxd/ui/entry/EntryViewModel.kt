// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.entry

import io.github.sharveshar.mnyboxd.data.repo.BalanceFixer
import io.github.sharveshar.mnyboxd.domain.insights.NoteSuggestions
import io.github.sharveshar.mnyboxd.domain.insights.KnownNote
import io.github.sharveshar.mnyboxd.domain.insights.CategoryGuess
import io.github.sharveshar.mnyboxd.data.repo.FavouriteRepository
import io.github.sharveshar.mnyboxd.data.repo.FavouriteInput
import io.github.sharveshar.mnyboxd.data.db.NotedCategory
import io.github.sharveshar.mnyboxd.data.db.FavouriteEntity
import io.github.sharveshar.mnyboxd.ui.bill.BillPace
import androidx.compose.runtime.Immutable
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.AmountInput
import io.github.sharveshar.mnyboxd.data.prefs.Feature
import io.github.sharveshar.mnyboxd.data.repo.SplitMath
import io.github.sharveshar.mnyboxd.data.repo.SplitShare
import io.github.sharveshar.mnyboxd.data.repo.TripSummary
import io.github.sharveshar.mnyboxd.domain.currency.Currencies
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.CategoryEntity
import io.github.sharveshar.mnyboxd.data.prefs.PreferencesRepository
import io.github.sharveshar.mnyboxd.data.prefs.UserPreferences
import io.github.sharveshar.mnyboxd.data.repo.BudgetAlert
import io.github.sharveshar.mnyboxd.data.repo.SaveResult
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionDraft
import io.github.sharveshar.mnyboxd.domain.ledger.TransactionRules
import io.github.sharveshar.mnyboxd.domain.ledger.ValidationError
import io.github.sharveshar.mnyboxd.domain.message.AccountDigits
import io.github.sharveshar.mnyboxd.domain.message.BankMessage
import io.github.sharveshar.mnyboxd.domain.message.BankMessages
import io.github.sharveshar.mnyboxd.domain.message.MessageAccount
import io.github.sharveshar.mnyboxd.domain.message.MessageKind
import io.github.sharveshar.mnyboxd.domain.model.AccountType
import io.github.sharveshar.mnyboxd.domain.model.CategoryKind
import io.github.sharveshar.mnyboxd.domain.model.PaymentChannel
import io.github.sharveshar.mnyboxd.domain.model.PaymentProvider
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.domain.voice.VoiceAccount
import io.github.sharveshar.mnyboxd.domain.voice.VoiceCategory
import io.github.sharveshar.mnyboxd.domain.voice.VoiceIssue
import io.github.sharveshar.mnyboxd.domain.voice.VoiceParser
import io.github.sharveshar.mnyboxd.ui.bill.Bill
import io.github.sharveshar.mnyboxd.ui.common.AccountUi
import io.github.sharveshar.mnyboxd.ui.common.CategoryUi
import io.github.sharveshar.mnyboxd.ui.navigation.EntryRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/** Everything the user has entered. Serialised into SavedStateHandle to survive process death. */
@Serializable
data class EntryForm(
    val type: TransactionType = TransactionType.EXPENSE,
    val amountText: String = "",
    val categoryId: Long? = null,
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val channel: PaymentChannel? = null,
    val provider: PaymentProvider? = null,
    val note: String = "",
    val occurredAt: Long = 0L,
    val clientRef: String = "",
    val refundOf: Long? = null,
    val editId: Long? = null,
    val voiceTranscript: String? = null,
    val voiceIssues: List<VoiceIssue> = emptyList(),
    val initialized: Boolean = false,
    /** The trip it's part of (Trips and other currencies). */
    val tripId: Long? = null,
    /** Paid in another currency: the code, and the amount typed in it (the keypad then types that). */
    val foreignCurrency: String? = null,
    val foreignText: String = "",
    /** Rupees per one unit of [foreignCurrency], as typed ("83.25"). */
    val rateText: String = "",
    /** Repeat it from the next date on (new transactions only). */
    val repeat: RepeatEvery? = null,
    /** Split with these friends (new expenses only). */
    val split: List<SplitFriend> = emptyList(),
    val splitEqual: Boolean = true,
    /** The friend who paid the whole bill; null when the user did. */
    val splitPaidBy: String? = null,
    /** Receipt photos picked (content URIs), stored when it's saved. */
    val receipts: List<String> = emptyList(),
    /** The category was picked from the note (Smart category); a choice by the user clears it. */
    val categoryGuessed: Boolean = false,
    /** Save this as a favourite too, under this name (new expenses and income only). */
    val favouriteName: String? = null,
    /** The bank's message this was filled in from, shown above the details until it's closed. Never stored. */
    val message: String? = null,
    val messageKind: MessageKind? = null,
    /** What to look at before saving. */
    val messageNotes: List<String> = emptyList(),
    /** The last digits the message gives for the user's own account; saving ties them to the account chosen. */
    val messageDigits: String? = null,
    /** The account the message was read as being about, and whether the money came into it. */
    val messageAccount: Long? = null,
    val messageIncoming: Boolean = false,
) {
    val amount: AmountInput get() = AmountInput(amountText)
    val splitting: Boolean get() = split.isNotEmpty() && type == TransactionType.EXPENSE && editId == null
    val inCurrency: Boolean get() = foreignCurrency != null && type != TransactionType.TRANSFER
    /** What the keypad is typing: the foreign amount while paying in another currency. */
    val keypad: AmountInput get() = if (inCurrency) AmountInput(foreignText) else AmountInput(amountText)

    /** Friends' parts: equal, or as typed. */
    fun shares(): List<SplitShare> {
        val total = amount.paise ?: return emptyList()
        return if (splitEqual) SplitMath.equal(total, split.map { it.name }).second
        else split.map { SplitShare(it.name, AmountInput(it.amountText.replace(",", "")).paise ?: 0) }
    }

    /** The user's own part of a split bill, or null when it doesn't work out. */
    fun myShare(): Long? {
        val total = amount.paise ?: return null
        return if (splitEqual) SplitMath.equal(total, split.map { it.name }).first else SplitMath.mine(total, shares())
    }
}

/** A friend in a split, and their part as typed (used when not splitting equally). */
@Serializable
data class SplitFriend(val name: String, val amountText: String = "")

@Immutable
data class EntryUiState(
    val form: EntryForm = EntryForm(),
    val accounts: List<AccountUi> = emptyList(),
    val categories: List<CategoryUi> = emptyList(),
    val channels: List<PaymentChannel> = emptyList(),
    val showProviders: Boolean = false,
    val errors: List<ValidationError> = emptyList(),
    val saving: Boolean = false,
    val refundLimitPaise: Long? = null,
    val refundOfLabel: String? = null,
    val loadFailed: Boolean = false,
    /** Optional features that are switched on (Settings → Features). */
    val features: Set<Feature> = Feature.entries.filter { it.default }.toSet(),
    /** Trips that aren't archived, for the Trip choice. */
    val trips: List<TripSummary> = emptyList(),
    /** Names from Lent & borrowed, offered when splitting. */
    val people: List<String> = emptyList(),
    /** Favourites of the kind being added, ready to add with one tap. */
    val favourites: List<FavouriteEntity> = emptyList(),
    /** Notes typed before that fit what's being typed now. */
    val noteSuggestions: List<String> = emptyList(),
    /** There are notes to suggest, so their row keeps its place while typing. */
    val hasNotes: Boolean = false,
) {
    val isEdit get() = form.editId != null
    val isRefund get() = form.type == TransactionType.REFUND && form.refundOf != null
    val selectedAccount get() = accounts.firstOrNull { it.id == form.accountId }
}

sealed interface EntryEvent {
    /** Sent only after the database transaction committed. Carries what was saved, for the confirmation. */
    data class Saved(
        val alert: BudgetAlert?,
        val wasEdit: Boolean,
        val type: TransactionType,
        val amountPaise: Long,
        val accountId: Long?,
        val toAccountId: Long?,
        /** The bill to print; null for edits and transfers, or when bills are switched off. */
        val bill: Bill? = null,
        val pace: BillPace = BillPace(),
    ) : EntryEvent
}

class EntryViewModel(
    private val repos: Repositories,
    private val prefs: PreferencesRepository,
    private val handle: SavedStateHandle,
    private val clock: () -> Long = System::currentTimeMillis,
    /** MNYBOXD itself, for storing receipt photos; null leaves photos out (tests). */
    private val files: android.app.Application? = null,
) : ViewModel() {
    private val route = handle.toRoute<EntryRoute>()
    private val json = Json { ignoreUnknownKeys = true }

    private val form = MutableStateFlow(
        handle.get<String>(KEY_FORM)?.let { runCatching { json.decodeFromString(EntryForm.serializer(), it) }.getOrNull() }
            ?: EntryForm(occurredAt = clock(), clientRef = UUID.randomUUID().toString()),
    )
    private val errors = MutableStateFlow<List<ValidationError>>(emptyList())
    private val saving = MutableStateFlow(false)
    private val refundInfo = MutableStateFlow<Pair<Long?, String?>>(null to null)
    private val loadFailed = MutableStateFlow(false)
    val voiceDisclosureAccepted: StateFlow<Boolean> = prefs.preferences.map { it.voiceDisclosureAccepted }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun acceptVoiceDisclosure() {
        viewModelScope.launch { prefs.setVoiceDisclosureAccepted() }
    }

    private val _events = Channel<EntryEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val accountsFlow = repos.accounts.observeWithBalances()
    private val tripsFlow = repos.trips.observeAll().map { all -> all.filter { !it.trip.archived } }
    private val people = MutableStateFlow<List<String>>(emptyList())
    private val favouritesFlow = repos.favourites.observeUsable()
    /** Past notes and their categories, for Smart category. Read once per Quick Add. */
    private var noted: List<NotedCategory> = emptyList()
    private val knownNotes = MutableStateFlow<List<KnownNote>>(emptyList())
    private var smartCategory = true
    /** A favourite is being added: it mustn't change which account the next entry starts on. */
    private var addingFavourite = false
    private val categoriesFlow = repos.categories.observeAll()

    val state: StateFlow<EntryUiState> = combine(
        form,
        accountsFlow,
        // Recently used order is read once per Quick Add: saving must not reshuffle the chips
        // behind the confirmation. The next Quick Add picks up the new order.
        combine(categoriesFlow, repos.categories.observeRecentlyUsed(TransactionType.EXPENSE).take(1), repos.categories.observeRecentlyUsed(TransactionType.INCOME).take(1)) { c, re, ri -> Triple(c, re, ri) },
        combine(errors, saving, refundInfo, loadFailed, combine(prefs.preferences, tripsFlow, people, favouritesFlow, knownNotes) { p, t, pe, fa, kn -> listOf(Feature.entries.filter(p::has).toSet(), t, pe, fa, kn) }) { e, s, r, l, more -> listOf(e, s, r, l) + more },
    ) { f, accountRows, (cats, recentExpense, recentIncome), misc ->
        @Suppress("UNCHECKED_CAST") val errs = misc[0] as List<ValidationError>
        @Suppress("UNCHECKED_CAST") val refund = misc[2] as Pair<Long?, String?>
        @Suppress("UNCHECKED_CAST") val features = misc[4] as Set<Feature>
        @Suppress("UNCHECKED_CAST") val tripList = misc[5] as List<TripSummary>
        @Suppress("UNCHECKED_CAST") val peopleList = misc[6] as List<String>
        @Suppress("UNCHECKED_CAST") val favourites = misc[7] as List<FavouriteEntity>
        @Suppress("UNCHECKED_CAST") val known = (misc[8] as List<KnownNote>).takeIf { Feature.NOTE_SUGGESTIONS in features }.orEmpty()
        val allAccounts = AccountUi.from(accountRows)
        val visibleAccounts = allAccounts.filter { !it.archived || it.id == f.accountId || it.id == f.toAccountId }
        val kind = if (f.type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        val recent = if (kind == CategoryKind.INCOME) recentIncome else recentExpense
        val selected = visibleAccounts.firstOrNull { it.id == f.accountId }
        val channels = if (selected == null || f.type == TransactionType.TRANSFER) emptyList() else TransactionRules.channelsFor(selected.type)
        EntryUiState(
            form = f,
            accounts = visibleAccounts,
            categories = orderCategories(cats, kind, recent, f.categoryId),
            channels = channels,
            showProviders = f.type != TransactionType.TRANSFER && (f.channel == PaymentChannel.UPI || f.channel == PaymentChannel.WALLET),
            errors = errs,
            saving = misc[1] as Boolean,
            refundLimitPaise = refund.first,
            refundOfLabel = refund.second,
            loadFailed = misc[3] as Boolean,
            features = features,
            trips = tripList,
            people = peopleList,
            favourites = if (Feature.FAVOURITES in features && f.editId == null && f.refundOf == null) favourites.filter { it.type == f.type } else emptyList(),
            noteSuggestions = NoteSuggestions.suggest(f.note, f.type, f.categoryId, known),
            hasNotes = known.any { it.type == f.type },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EntryUiState(form = form.value))

    init {
        if (!form.value.initialized) viewModelScope.launch { initialise() } else if (form.value.refundOf != null) viewModelScope.launch { loadRefundInfo(form.value.refundOf!!) }
        viewModelScope.launch { runCatching { people.value = repos.loans.people() } }
        viewModelScope.launch {
            runCatching {
                noted = repos.transactions.notedCategories().filter { it.note != BalanceFixer.NOTE }
                knownNotes.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { NoteSuggestions.known(noted) }
            }
        }
    }

    private suspend fun initialise() {
        val accounts = AccountUi.from(accountsFlow.first())
        val p: UserPreferences = prefs.preferences.first()
        var f = form.value
        when {
            route.editId > 0 -> {
                val t = repos.transactions.getById(route.editId)
                if (t == null) { loadFailed.value = true; return }
                f = f.copy(
                    type = t.type,
                    amountText = AmountInput.fromPaise(t.amountPaise).text,
                    categoryId = t.categoryId,
                    accountId = t.instrumentAccountId ?: t.accountId,
                    toAccountId = t.toAccountId,
                    channel = t.channel,
                    provider = t.provider,
                    note = t.description,
                    occurredAt = t.occurredAt,
                    clientRef = t.clientRef,
                    refundOf = t.refundOfId,
                    editId = t.id,
                    tripId = t.tripId,
                    foreignCurrency = t.foreignCurrency,
                    foreignText = t.foreignAmount?.let { AmountInput.fromPaise(it).text }.orEmpty(),
                )
                t.refundOfId?.let { loadRefundInfo(it) }
            }
            route.refundOf > 0 -> {
                val original = repos.transactions.getById(route.refundOf)
                val remaining = repos.transactions.refundableAmount(route.refundOf)
                if (original == null || remaining == null || remaining <= 0) { loadFailed.value = true; return }
                f = f.copy(
                    type = TransactionType.REFUND,
                    amountText = AmountInput.fromPaise(remaining).text,
                    categoryId = original.categoryId,
                    accountId = original.instrumentAccountId ?: original.accountId,
                    channel = original.channel,
                    provider = original.provider,
                    note = if (original.description.isNotBlank()) "Refund: ${original.description}".take(TransactionRules.MAX_DESCRIPTION) else "",
                    refundOf = original.id,
                )
                loadRefundInfo(original.id)
            }
            // Add again: the same thing, dated now. What's archived since is left to choose.
            route.copyOf > 0 -> {
                val t = repos.transactions.getById(route.copyOf)
                if (t == null || t.type == TransactionType.REFUND) { loadFailed.value = true; return }
                val active = accounts.filter { !it.archived }.map { it.id }.toSet()
                val account = (t.instrumentAccountId ?: t.accountId).takeIf { it in active }
                f = f.copy(
                    type = t.type,
                    amountText = AmountInput.fromPaise(t.amountPaise).text,
                    categoryId = t.categoryId?.takeIf { id -> categoriesFlow.first().any { it.id == id && !it.archived } },
                    accountId = account,
                    toAccountId = t.toAccountId?.takeIf { it in active },
                    channel = t.channel.takeIf { account != null },
                    provider = t.provider.takeIf { account != null },
                    note = t.description,
                )
            }
            // A subscription payment the user marked as paid: their expense, filled in from it. The
            // payment's own key as client_ref means it can only ever be saved once.
            route.subscriptionPayment > 0 -> {
                val e = repos.subscriptions.expenseFor(route.subscriptionPayment)
                if (e == null) { loadFailed.value = true; return }
                val active = accounts.filter { !it.archived }
                val account = active.firstOrNull { it.id == e.accountId }
                    ?: active.firstOrNull { it.id == p.lastAccountId }
                    ?: active.firstOrNull { it.type.isBank }
                    ?: active.firstOrNull()
                val category = categoriesFlow.first().firstOrNull { it.id == e.categoryId && it.kind == CategoryKind.EXPENSE && !it.archived }
                val zone = java.time.ZoneId.systemDefault()
                val today = java.time.LocalDate.now(zone)
                f = f.copy(
                    type = TransactionType.EXPENSE,
                    amountText = AmountInput.fromPaise(e.amountPaise).text,
                    categoryId = category?.id,
                    accountId = account?.id,
                    note = e.name.take(TransactionRules.MAX_DESCRIPTION),
                    // Paid today keeps the time; another day is booked at noon.
                    occurredAt = if (e.paidOn == today) clock() else e.paidOn.atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
                    clientRef = e.clientRef,
                )
                f = withChannelFor(f, account?.type, p.lastChannel, p.lastProvider)
            }
            // Paying a credit card bill: a transfer from a bank (or the last account used) to the card.
            route.payCard > 0 -> {
                val active = accounts.filter { !it.archived }
                val card = active.firstOrNull { it.id == route.payCard && it.type == AccountType.CREDIT_CARD }
                if (card == null) { loadFailed.value = true; return }
                val from = active.firstOrNull { it.id == route.accountId && it.type.holdsBalance && it.id != card.id }
                    ?: active.firstOrNull { it.id == p.lastAccountId && it.type.holdsBalance && it.type != AccountType.CREDIT_CARD }
                    ?: active.firstOrNull { it.type.isBank }
                    ?: active.firstOrNull { it.type.holdsBalance && it.type != AccountType.CREDIT_CARD }
                f = f.copy(
                    type = TransactionType.TRANSFER,
                    amountText = if (Money.isValidAmount(route.amountPaise)) AmountInput.fromPaise(route.amountPaise).text else "",
                    accountId = from?.id,
                    toAccountId = card.id,
                    note = "${card.name} bill".take(TransactionRules.MAX_DESCRIPTION),
                )
            }
            route.message.isNotEmpty() && p.has(Feature.BANK_MESSAGES) -> f = fromMessage(f, p)
            else -> {
                val type = runCatching { TransactionType.valueOf(route.type) }.getOrDefault(TransactionType.EXPENSE)
                    .takeIf { it != TransactionType.REFUND } ?: TransactionType.EXPENSE
                val active = accounts.filter { !it.archived }
                val account = active.firstOrNull { it.id == route.accountId }
                    ?: active.firstOrNull { it.id == p.lastAccountId }
                    ?: active.firstOrNull { it.type.isBank }
                    ?: active.firstOrNull()
                f = f.copy(type = type, accountId = account?.id)
                // From "Can I afford this?": the price and category are already known.
                if (Money.isValidAmount(route.amountPaise)) f = f.copy(amountText = AmountInput.fromPaise(route.amountPaise).text)
                if (route.categoryId > 0 && type == TransactionType.EXPENSE) f = f.copy(categoryId = route.categoryId)
                f = withChannelFor(f, account?.type, p.lastChannel, p.lastProvider)
                // A trip that's on: what's added now is part of it, in its currency.
                if (p.has(Feature.CURRENCY) && type != TransactionType.TRANSFER) {
                    val today = java.time.LocalDate.now()
                    tripsFlow.first().firstOrNull { it.isOn(today) }?.let { t ->
                        f = f.copy(tripId = t.trip.id, foreignCurrency = t.trip.currency, rateText = t.trip.currency?.let { p.currencyRates[it] }.orEmpty())
                    }
                }
            }
        }
        update(f.copy(initialized = true))
    }

    /**
     * A bank's message the user shared: what it says, filled in to be checked. An account that
     * can't be told for sure is left empty; it never falls back to the one used last.
     */
    private suspend fun fromMessage(f: EntryForm, p: UserPreferences): EntryForm {
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()
        val active = accountsFlow.first().map { it.account }.filter { !it.archived }
        val m = withContext(Dispatchers.Default) { BankMessages.read(route.message, today) }
        val r = BankMessages.route(m, active.map { MessageAccount(it.id, it.name, it.institution, it.type, AccountDigits.parse(it.lastDigits)) })
        val transfer = r.type == TransactionType.TRANSFER
        val income = r.type == TransactionType.INCOME
        val note = when {
            m.cashOut -> "Cash withdrawal"
            m.cashIn -> "Cash deposit"
            m.cardPaid -> active.firstOrNull { it.id == r.to }?.let { "${it.name} bill" } ?: "Card bill"
            else -> m.place
        }.take(TransactionRules.MAX_DESCRIPTION)
        var next = f.copy(
            type = r.type,
            amountText = m.amountPaise?.let { AmountInput.fromPaise(it).text }.orEmpty(),
            accountId = if (income) r.to else r.from,
            toAccountId = r.to.takeIf { transfer },
            channel = m.channel.takeIf { !transfer },
            note = note,
            occurredAt = timeOf(m, today, zone),
            message = route.message,
            messageKind = m.kind,
            messageDigits = m.digits.firstOrNull(),
            messageAccount = if (income || m.cashIn || m.cardPaid) r.to else r.from,
            messageIncoming = m.type == TransactionType.INCOME || m.cashIn || m.cardPaid,
        )
        active.firstOrNull { it.id == next.accountId }?.let { next = withChannelFor(next, it.type, null, null) }
        if (!transfer) {
            // Everything else loads on its own time; the guess needs these now.
            categoriesSnapshot = categoriesFlow.first()
            noted = repos.transactions.notedCategories().filter { it.note != BalanceFixer.NOTE }
            val guess = if (p.has(Feature.SMART_CATEGORY)) guessCategory(note, r.type) ?: m.about.takeIf { it.isNotEmpty() }?.let { guessCategory(it, r.type) } else null
            next = next.copy(categoryId = guess, categoryGuessed = guess != null)
            if (p.has(Feature.CURRENCY)) {
                val day = Instant.ofEpochMilli(next.occurredAt).atZone(zone).toLocalDate()
                next = next.copy(tripId = tripsFlow.first().firstOrNull { it.isOn(day) }?.trip?.id)
            }
        }
        val same = m.amountPaise?.let { repos.transactions.sameThatDay(next.type, it, next.occurredAt) }
        return next.copy(
            messageNotes = listOfNotNull(
                same?.let { "${Money.format(it.amountPaise)} is already recorded that day: ${it.description.ifBlank { it.categoryName ?: "Transfer" }}, ${it.instrumentName ?: it.accountName}." },
                "It's in another currency. Type the amount in rupees.".takeIf { m.foreign },
                "Both accounts are yours, so it's a transfer and not spending.".takeIf { transfer && !m.cashOut && !m.cashIn && !m.cardPaid },
                "If you recorded what you bought, open that and tap Refund instead. Then this doesn't count as income.".takeIf { m.refund && income },
            ),
        )
    }

    /** The message's date and time, never later than now. Another day without a time is noon. */
    private fun timeOf(m: BankMessage, today: LocalDate, zone: ZoneId): Long {
        val date = m.date ?: return clock()
        val time = m.time ?: if (date == today) return clock() else LocalTime.NOON
        return minOf(date.atTime(time).atZone(zone).toInstant().toEpochMilli(), clock())
    }

    private suspend fun loadRefundInfo(originalId: Long) {
        val original = repos.transactions.getById(originalId) ?: return
        val editingAmount = form.value.editId?.let { form.value.amount.paise } ?: 0L
        val remaining = (repos.transactions.refundableAmount(originalId) ?: 0L) + editingAmount
        val label = original.description.ifBlank { "expense" } + " · " + Money.format(original.amountPaise)
        refundInfo.value = remaining to label
    }

    private fun withChannelFor(f: EntryForm, type: AccountType?, preferred: PaymentChannel?, preferredProvider: PaymentProvider?): EntryForm {
        if (type == null || f.type == TransactionType.TRANSFER) return f.copy(channel = null, provider = null)
        val options = TransactionRules.channelsFor(type)
        val channel = when {
            f.channel in options -> f.channel
            preferred in options -> preferred
            else -> TransactionRules.defaultChannelFor(type)
        }
        val provider = if (channel == PaymentChannel.UPI || channel == PaymentChannel.WALLET) f.provider ?: preferredProvider.takeIf { preferred == channel } else null
        return f.copy(channel = channel, provider = provider)
    }

    private fun update(f: EntryForm) {
        form.value = f
        handle[KEY_FORM] = json.encodeToString(EntryForm.serializer(), f)
        if (errors.value.isNotEmpty()) errors.value = emptyList()
    }

    // --- Intents from the UI -------------------------------------------------------------------

    /** The keypad types rupees, or the other currency (and the rupees follow at the typed rate). */
    private fun key(change: (AmountInput) -> AmountInput) {
        val f = form.value
        update(if (f.inCurrency) converted(f.copy(foreignText = change(AmountInput(f.foreignText)).text)) else f.copy(amountText = change(f.amount).text))
    }

    /** Rupees for the foreign amount at the rate typed; empty until both make sense. */
    private fun converted(f: EntryForm): EntryForm {
        val foreign = AmountInput(f.foreignText).paise
        val paise = foreign?.let { io.github.sharveshar.mnyboxd.domain.currency.Currencies.toPaise(it, f.rateText) }
        return f.copy(amountText = paise?.let { AmountInput.fromPaise(it).text }.orEmpty())
    }

    fun digit(d: Char) = key { it.appendDigit(d) }
    fun decimal() = key { it.appendDecimal() }
    fun backspace() = key { it.backspace() }
    fun clearAmount() = key { AmountInput() }
    /** Calculator keys: '+', '-', '*' or '/'. */
    fun operator(op: Char) = key { it.appendOperator(op) }
    /** "=": the sum becomes its result. */
    fun equalsKey() = key { it.equals() }

    // --- Repeat, split, trip, currency, receipts ------------------------------------------------

    fun setRepeat(e: RepeatEvery?) = update(form.value.copy(repeat = e, split = if (e != null) emptyList() else form.value.split))

    fun addFriend(name: String) {
        val n = io.github.sharveshar.mnyboxd.domain.loans.LoanRules.clean(name).trim().take(40)
        val f = form.value
        if (n.isEmpty() || f.split.any { it.name.equals(n, ignoreCase = true) } || f.split.size >= 20) return
        update(f.copy(split = f.split + SplitFriend(n), repeat = null))
    }

    fun removeFriend(name: String) {
        val f = form.value
        update(f.copy(split = f.split.filterNot { it.name == name }, splitPaidBy = f.splitPaidBy.takeIf { it != name }))
    }

    fun setSplitEqual(on: Boolean) {
        val f = form.value
        // Switching to amounts starts from the equal parts.
        val split = if (!on && f.splitEqual) f.shares().map { SplitFriend(it.person, AmountInput.fromPaise(it.amountPaise).text) } else f.split
        update(f.copy(splitEqual = on, split = split))
    }

    fun setShare(name: String, text: String) = update(form.value.copy(split = form.value.split.map { if (it.name == name) it.copy(amountText = text.take(14)) else it }))
    fun setPaidBy(name: String?) = update(form.value.copy(splitPaidBy = name))
    fun clearSplit() = update(form.value.copy(split = emptyList(), splitPaidBy = null, splitEqual = true))

    fun setTrip(id: Long?) {
        val f = form.value
        val trip = state.value.trips.firstOrNull { it.trip.id == id }?.trip
        var next = f.copy(tripId = id)
        // Choosing a trip abroad switches to its currency (if no other one is chosen).
        if (trip?.currency != null && f.foreignCurrency == null) next = withCurrency(next, trip.currency)
        update(next)
    }

    fun setCurrency(code: String?) = update(if (code == null) form.value.copy(foreignCurrency = null, foreignText = "") else withCurrency(form.value, code))

    private fun withCurrency(f: EntryForm, code: String): EntryForm {
        val rate = f.rateText.takeIf { f.foreignCurrency == code && it.isNotEmpty() } ?: rates[code].orEmpty()
        // What was typed becomes the amount in that currency.
        val foreign = if (f.foreignCurrency == null) f.amountText.takeIf { !AmountInput(it).isSum }.orEmpty() else f.foreignText
        return converted(f.copy(foreignCurrency = code, rateText = rate, foreignText = foreign))
    }

    fun setRate(text: String) {
        val t = text.filter { it.isDigit() || it == '.' }.take(13)
        update(converted(form.value.copy(rateText = t)))
    }

    fun addReceipts(uris: List<String>) {
        val f = form.value
        update(f.copy(receipts = (f.receipts + uris).distinct().take(MAX_RECEIPTS)))
    }

    fun removeReceipt(uri: String) = update(form.value.copy(receipts = form.value.receipts - uri))

    private var rates: Map<String, String> = emptyMap()
    init {
        viewModelScope.launch { prefs.preferences.collect { rates = it.currencyRates; smartCategory = it.has(Feature.SMART_CATEGORY) } }
    }

    fun setType(type: TransactionType) {
        if (type == TransactionType.REFUND || form.value.refundOf != null) return
        val f = form.value
        if (f.type == type) return
        addingFavourite = false
        val keepCategory = (f.type == TransactionType.INCOME) == (type == TransactionType.INCOME)
        var next = f.copy(type = type, categoryId = if (keepCategory && type != TransactionType.TRANSFER) f.categoryId else null, toAccountId = null)
        if (next.categoryId == null) next = next.copy(categoryGuessed = false)
        val acc = state.value.accounts.firstOrNull { it.id == next.accountId }
        next = withChannelFor(next, acc?.type, null, null)
        update(next)
    }

    fun setCategory(id: Long) = update(form.value.copy(categoryId = id, categoryGuessed = false))

    // --- Favourites ----------------------------------------------------------------------------

    /** Fills the form in from a favourite, to change something before adding it. */
    fun fillFrom(id: Long) {
        val fav = state.value.favourites.firstOrNull { it.id == id } ?: return
        val f = form.value
        update(
            f.copy(
                type = fav.type, amountText = AmountInput.fromPaise(fav.amountPaise).text, categoryId = fav.categoryId, categoryGuessed = false,
                accountId = fav.accountId, toAccountId = null, channel = fav.channel, provider = fav.provider, note = fav.name,
                foreignCurrency = null, foreignText = "", repeat = null, split = emptyList(), splitPaidBy = null, favouriteName = null,
                voiceTranscript = null, voiceIssues = emptyList(),
                message = null, messageKind = null, messageNotes = emptyList(), messageDigits = null, messageAccount = null,
            ),
        )
    }

    /** One tap: adds the favourite as it is, on the date showing. */
    fun addFavourite(id: Long) {
        if (saving.value || state.value.favourites.none { it.id == id }) return
        fillFrom(id)
        addingFavourite = true
        save()
    }

    /** Also keep this entry as a favourite; null = no. */
    fun setFavourite(name: String?) = update(form.value.copy(favouriteName = name?.take(FavouriteRepository.MAX_NAME)))

    fun setAccount(id: Long) {
        val acc = state.value.accounts.firstOrNull { it.id == id } ?: return
        var f = form.value.copy(accountId = id)
        if (f.toAccountId == id) f = f.copy(toAccountId = null)
        update(withChannelFor(f.copy(channel = f.channel), acc.type, null, null))
    }

    fun setToAccount(id: Long) = update(form.value.copy(toAccountId = id))

    fun setChannel(c: PaymentChannel) {
        val f = form.value
        update(f.copy(channel = c, provider = if (c == PaymentChannel.UPI || c == PaymentChannel.WALLET) f.provider else null))
    }

    fun setProvider(p: PaymentProvider?) = update(form.value.copy(provider = if (form.value.provider == p) null else p))

    fun setNote(text: String) {
        var f = form.value.copy(note = text.take(TransactionRules.MAX_DESCRIPTION))
        // Smart category: only while the user hasn't chosen one, and never when editing.
        val open = f.categoryId == null || f.categoryGuessed
        if (smartCategory && open && f.editId == null && f.refundOf == null && f.type != TransactionType.TRANSFER) {
            val guess = guessCategory(f.note, f.type)
            f = f.copy(categoryId = guess, categoryGuessed = guess != null)
        }
        update(f)
    }

    /** Where notes like this went before; failing that, what its words usually mean. */
    private fun guessCategory(note: String, type: TransactionType): Long? {
        val kind = if (type == TransactionType.INCOME) CategoryKind.INCOME else CategoryKind.EXPENSE
        val usable = categoriesSnapshot.filter { it.kind == kind && !it.archived }
        return CategoryGuess.guess(note, type, noted.filter { n -> usable.any { it.id == n.categoryId } })
            ?: VoiceParser.categoryFor(note, usable.map { VoiceCategory(it.id, it.key, it.name, it.kind) })
    }

    fun setOccurredAt(millis: Long) = update(form.value.copy(occurredAt = millis))

    fun dismissVoiceBanner() = update(form.value.copy(voiceTranscript = null, voiceIssues = emptyList()))

    /** Closes the strip. What it filled in stays, and saving still remembers the account. */
    fun dismissMessage() = update(form.value.copy(message = null, messageNotes = emptyList()))

    /** Pre-fills the form from a spoken phrase. Nothing is saved until the user taps Save. */
    fun applyVoice(transcript: String) {
        val s = state.value
        val accounts = s.accounts.filter { !it.archived }
        val categories = categoriesSnapshot
        val r = VoiceParser.parse(
            transcript,
            accounts.map { VoiceAccount(it.id, it.name, it.institution, it.type) },
            categories.filter { !it.archived }.map { VoiceCategory(it.id, it.key, it.name, it.kind) },
        )
        var f = form.value
        val type = if (f.refundOf != null) f.type else when (r.type) {
            TransactionType.INCOME -> TransactionType.INCOME
            else -> TransactionType.EXPENSE
        }
        f = f.copy(
            type = type,
            amountText = r.amountPaise?.let { AmountInput.fromPaise(it).text } ?: f.amountText,
            categoryId = (if (smartCategory) CategoryGuess.guess(r.description, type, noted.filter { n -> categories.any { it.id == n.categoryId && !it.archived } }) else null)
                ?: r.categoryId ?: f.categoryId.takeIf { type == f.type },
            categoryGuessed = false,
            accountId = r.accountId ?: f.accountId,
            toAccountId = null,
            note = r.description.ifBlank { f.note },
            voiceTranscript = r.transcript,
            voiceIssues = r.issues,
        )
        if (r.dayOffset != 0) f = f.copy(occurredAt = clock() + r.dayOffset * 86_400_000L)
        val acc = accounts.firstOrNull { it.id == f.accountId }
        f = if (acc != null && r.channel != null && r.channel in TransactionRules.channelsFor(acc.type)) {
            f.copy(channel = r.channel, provider = r.provider.takeIf { r.channel == PaymentChannel.UPI || r.channel == PaymentChannel.WALLET })
        } else {
            withChannelFor(f.copy(channel = null, provider = null), acc?.type, r.channel, r.provider)
        }
        update(f)
    }

    private var categoriesSnapshot: List<CategoryEntity> = emptyList()

    init {
        viewModelScope.launch { categoriesFlow.collect { categoriesSnapshot = it } }
    }

    fun save() {
        if (saving.value) return
        val f = form.value
        saving.value = true
        viewModelScope.launch {
            try {
                val draft = TransactionDraft(
                    type = f.type,
                    amountPaise = f.amount.paise,
                    accountId = f.accountId,
                    toAccountId = f.toAccountId.takeIf { f.type == TransactionType.TRANSFER },
                    categoryId = f.categoryId.takeIf { f.type != TransactionType.TRANSFER },
                    channel = f.channel.takeIf { f.type != TransactionType.TRANSFER },
                    provider = f.provider.takeIf { f.type != TransactionType.TRANSFER },
                    refundOfId = f.refundOf,
                    description = f.note,
                    occurredAt = f.occurredAt,
                    tripId = f.tripId.takeIf { f.type != TransactionType.TRANSFER },
                    foreignCurrency = f.foreignCurrency.takeIf { f.type != TransactionType.TRANSFER && AmountInput(f.foreignText).isValid },
                    foreignAmount = AmountInput(f.foreignText).paise.takeIf { f.foreignCurrency != null && f.type != TransactionType.TRANSFER },
                )
                val result = if (f.splitting) {
                    repos.splits.save(draft, f.clientRef, f.shares(), f.splitPaidBy, f.note)
                } else {
                    repos.transactions.save(draft, f.clientRef, f.editId)
                }
                if (result is SaveResult.Saved) afterSave(result.id, f)
                when (val r = result) {
                    is SaveResult.Saved -> {
                        if (f.type == TransactionType.EXPENSE && f.accountId != null && !addingFavourite) {
                            runCatching { prefs.rememberPaymentChoice(f.accountId, f.channel, f.provider) }
                        }
                        _events.send(EntryEvent.Saved(r.alert, f.editId != null, f.type, f.amount.paise ?: 0L, f.accountId, f.toAccountId, billFor(r.id, f), pace()))
                    }
                    is SaveResult.Duplicate -> _events.send(EntryEvent.Saved(null, f.editId != null, f.type, f.amount.paise ?: 0L, f.accountId, f.toAccountId, billFor(r.existingId, f), pace()))
                    is SaveResult.Invalid -> errors.value = r.errors
                }
            } finally {
                saving.value = false
                addingFavourite = false
            }
        }
    }

    /** Repeat, receipts and the rate: after the transaction itself is safely saved; none of them can undo it. */
    private suspend fun afterSave(id: Long, f: EntryForm) {
        // The account a message's digits belong to: the one the money came into, or left.
        val named = if (f.type == TransactionType.TRANSFER && f.messageIncoming) f.toAccountId else f.accountId
        if (f.messageDigits != null && named != null) runCatching { repos.accounts.learnDigits(named, f.messageDigits, insteadOf = f.messageAccount) }
        if (f.inCurrency && Currencies.parseRate(f.rateText) != null) runCatching { prefs.rememberRate(f.foreignCurrency!!, f.rateText) }
        val ctx = files
        if (ctx != null && f.receipts.isNotEmpty()) {
            f.receipts.forEach { uri -> runCatching { repos.attachments.add(ctx, id, uri.toUri()) } }
            // Photos the camera took for this went into MNYBOXD's cache; they're copied now.
            runCatching { java.io.File(ctx.cacheDir, "camera").listFiles()?.forEach { it.delete() } }
        }
        if (f.favouriteName != null && f.editId == null && !f.splitting && f.type != TransactionType.TRANSFER && f.refundOf == null) {
            runCatching {
                repos.favourites.create(
                    FavouriteInput(
                        name = f.favouriteName.ifBlank { f.note }.ifBlank { categoriesSnapshot.firstOrNull { it.id == f.categoryId }?.name.orEmpty() },
                        type = f.type, amountPaise = f.amount.paise!!, accountId = f.accountId!!, categoryId = f.categoryId!!, channel = f.channel, provider = f.provider,
                    ),
                )
            }
        }
        val every = f.repeat
        if (every != null && f.editId == null && f.refundOf == null && !f.splitting) {
            runCatching {
                val zone = java.time.ZoneId.systemDefault()
                val date = java.time.Instant.ofEpochMilli(f.occurredAt).atZone(zone).toLocalDate()
                val start = io.github.sharveshar.mnyboxd.domain.recurring.RepeatMath.next(date, every, 1, date.dayOfMonth)
                repos.transactions.getById(id)?.let { t ->
                    repos.recurring.create(
                        io.github.sharveshar.mnyboxd.data.repo.RecurringInput(
                            type = t.type, amountPaise = t.amountPaise, accountId = t.accountId, toAccountId = t.toAccountId,
                            categoryId = t.categoryId, channel = t.channel, provider = t.provider, description = t.description,
                            every = every, start = start,
                        ),
                    )
                }
            }
        }
    }

    /** Read back from the database, so the bill says what was stored. Never gets in the way of a save. */
    private suspend fun billFor(id: Long, f: EntryForm): Bill? {
        if (f.editId != null || f.type == TransactionType.TRANSFER) return null
        return try {
            val p = prefs.preferences.first()
            if (!p.billsEnabled) return null
            val row = repos.transactions.observeRow(id).first() ?: return null
            val account = if (p.billBalance && !p.hideBalances) repos.accounts.observeWithBalances().first().firstOrNull { it.account.id == row.accountId } else null
            Bill.from(row).copy(balance = account?.let { Bill.balanceLine(it.account.type, it.balancePaise) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun pace(): BillPace = prefs.preferences.first().let { BillPace(it.billSpeed, it.billStay) }

    private fun orderCategories(all: List<CategoryEntity>, kind: CategoryKind, recent: List<Long>, selected: Long?): List<CategoryUi> {
        val ofKind = all.filter { it.kind == kind && (!it.archived || it.id == selected) }
        val rank = recent.withIndex().associate { (i, id) -> id to i }
        return ofKind.sortedWith(compareBy({ rank[it.id] ?: Int.MAX_VALUE }, { it.sortOrder })).map(CategoryUi::from)
    }

    private companion object {
        const val KEY_FORM = "entry_form"
        const val MAX_RECEIPTS = 6
    }
}
