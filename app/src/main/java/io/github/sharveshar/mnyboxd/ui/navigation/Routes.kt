// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.appContainer
import kotlinx.serialization.Serializable

@Serializable object HomeRoute
@Serializable object TransactionsRoute
@Serializable object AccountsRoute
@Serializable object BudgetsRoute
@Serializable object InsightsRoute
@Serializable object SettingsRoute
@Serializable object CategoriesRoute
@Serializable object AboutRoute
@Serializable object ThemesRoute
@Serializable object ShortcutsRoute
@Serializable object ResetRoute
@Serializable object WidgetsRoute

/** Safe to spend: the daily figure and how it's worked out, from Home or Budgets. */
@Serializable object SafeToSpendRoute

/** "Can I afford this?" and the 30-day forecast, from the Budgets tab. */
@Serializable object AffordRoute
@Serializable object ForecastRoute

/** A year as a story, from Insights. */
@Serializable data class YearRoute(val year: Int)

/** Savings goals, reached from the Budgets tab. */
@Serializable object GoalsRoute
@Serializable data class GoalDetailRoute(val id: Long)

/** New goal (id 0) or edit one. */
@Serializable data class GoalEditRoute(val id: Long = 0L)

/** Subscriptions, reached from the Budgets tab. */
@Serializable object SubscriptionsRoute
@Serializable data class SubscriptionDetailRoute(val id: Long)

/** New subscription (id 0) or edit one. */
@Serializable data class SubscriptionEditRoute(val id: Long = 0L)

/** Credit cards: bills, limits and spending, when credit card tools are on. */
@Serializable object CardsRoute

/** Repeating transactions, from the Budgets tab. */
@Serializable object RepeatingRoute

/** New repeating transaction (id 0) or edit one. */
@Serializable data class RepeatingEditRoute(val id: Long = 0L)

/** Trips (Trips and other currencies). */
@Serializable object TripsRoute
@Serializable data class TripDetailRoute(val id: Long)
@Serializable data class TripEditRoute(val id: Long = 0L)

/** Settings → App lock. */
@Serializable object AppLockRoute

/** Settings → Features: the optional features' switches. */
@Serializable object FeaturesRoute

/** Insights → Top places, starting on [month] ("2026-12"), and one of them. */
@Serializable data class PlacesRoute(val month: String)
@Serializable data class PlaceRoute(val key: String, val month: String)

/** Settings → Automatic backup, and Favourites. */
@Serializable object AutoBackupRoute
@Serializable object FavouritesRoute

/** Settings → Import from CSV. */
@Serializable object CsvImportRoute

/** Settings → Credit cards: reminders, warnings and what shows where. */
@Serializable object CardSettingsRoute

/** Money lent and borrowed, reached from the Budgets tab. */
@Serializable object LoansRoute
@Serializable data class LoanDetailRoute(val id: Long)

/** New record (id 0, starting as [kind]) or edit one. */
@Serializable data class LoanEditRoute(val id: Long = 0L, val kind: String = "LENT")

/** Empty, transparent start screen of QuickAddActivity; Quick Add opens on top of it. */
@Serializable object PopupBaseRoute

/**
 * Quick Add / edit form.
 * @param editId transaction to edit (0 = new)
 * @param refundOf expense being refunded (0 = none)
 * @param startVoice open voice capture immediately
 * @param type initial transaction type name
 * @param accountId preselected account (0 = remembered/default)
 */
@Serializable
data class EntryRoute(
    val editId: Long = 0L,
    val refundOf: Long = 0L,
    val startVoice: Boolean = false,
    val type: String = "EXPENSE",
    val accountId: Long = 0L,
    /** Shared-element key of the control that opened the form; "" = no origin (tile, shortcut). */
    val origin: String = "",
    /** A paid subscription payment to record as an expense (0 = none): the form starts filled in. */
    val subscriptionPayment: Long = 0L,
    /** A credit card bill to pay (0 = none): a transfer to this card, for [amountPaise] if given. */
    val payCard: Long = 0L,
    /** The amount to start with (0 = empty). */
    val amountPaise: Long = 0L,
    /** The expense category to start with (0 = none). */
    val categoryId: Long = 0L,
    /** A transaction to add again, dated now (0 = none): the form starts filled in from it. */
    val copyOf: Long = 0L,
    /** A bank's message the user shared ("" = none): the form starts filled in from what it says. */
    val message: String = "",
)

@Serializable data class TransactionDetailRoute(val id: Long)
@Serializable data class AccountDetailRoute(val id: Long)
/** New account (id 0, starting as [type] if given, e.g. "CREDIT_CARD") or edit one. */
@Serializable data class AccountEditRoute(val id: Long = 0L, val type: String = "")

/** The account editor opened from inside Quick Add: a full-screen dialog stacked on the sheet. */
@Serializable data class AccountEditSheetRoute(val id: Long = 0L)

/** Lets tests supply a container backed by an in-memory database. Production uses the Application's. */
val LocalAppContainer = staticCompositionLocalOf<AppContainer?> { null }

/** Creates a ViewModel with access to the app container and its SavedStateHandle (nav args). */
@Composable
inline fun <reified VM : ViewModel> mnyboxdViewModel(crossinline create: (AppContainer, SavedStateHandle) -> VM): VM {
    val container = LocalAppContainer.current ?: LocalContext.current.appContainer
    return viewModel(factory = viewModelFactory { initializer { create(container, createSavedStateHandle()) } })
}
