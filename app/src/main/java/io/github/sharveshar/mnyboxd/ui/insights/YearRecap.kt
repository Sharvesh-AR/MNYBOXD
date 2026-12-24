// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.insights

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import io.github.sharveshar.mnyboxd.Repositories
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.domain.insights.TimeRange
import io.github.sharveshar.mnyboxd.domain.insights.YearMath
import io.github.sharveshar.mnyboxd.domain.insights.YearStory
import io.github.sharveshar.mnyboxd.ui.common.Formats
import io.github.sharveshar.mnyboxd.ui.common.Today
import io.github.sharveshar.mnyboxd.ui.components.EmptyState
import io.github.sharveshar.mnyboxd.ui.components.LocalReducedMotion
import io.github.sharveshar.mnyboxd.ui.components.MoneyText
import io.github.sharveshar.mnyboxd.ui.components.ProportionRow
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SubScreen
import io.github.sharveshar.mnyboxd.ui.plan.PlanRow
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.coroutines.ExperimentalCoroutinesApi

@Immutable
data class YearUiState(val loading: Boolean = true, val story: YearStory? = null, val names: Map<Long, String> = emptyMap(), val dates: String? = null)

class YearViewModel(repos: Repositories, year: Int) : ViewModel() {
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<YearUiState> = repos.monthStart.flatMapLatest { start ->
        val zone = ZoneId.systemDefault()
        combine(
            repos.transactions.observeSpendRecords(TimeRange(YearMath.range(year - 1, zone, start).startMillis, YearMath.range(year, zone, start).endMillis)),
            repos.categories.observeAll(),
            Today.date,
        ) { records, categories, today -> YearUiState(false, YearMath.story(records, year, today, zone, start), categories.associate { it.id to it.name }, start.year(year).takeUnless { start.isCalendar }?.let { Formats.span(it, today, start) }) }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), YearUiState())
}

/** Insights' way in. */
@Composable
fun YearEntryRow(year: Int, running: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) =
    PlanRow(Icons.Rounded.AutoAwesome, "Your $year", if (running) "The year so far, as a story" else "The whole year, as a story", onClick, modifier)

private fun name(id: Long?, names: Map<Long, String>) = id?.let(names::get) ?: "Uncategorised"
private fun days(n: Int) = if (n == 1) "1 day" else "$n days"

@Composable
fun YearRecapScreen(year: Int, viewModel: YearViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SubScreen("Your $year", onBack) {
        val s = state.story
        if (s == null) {
            if (!state.loading) EmptyState(Icons.Rounded.AutoAwesome, "Nothing recorded in $year", "Your year is built from the expenses you add.")
            return@SubScreen
        }
        val pages: List<@Composable ColumnScope.() -> Unit> = listOf(
            { TotalPage(s, state.dates) }, { MonthsPage(s) }, { CategoriesPage(s, state.names) }, { MomentsPage(s, state.names) }, { SharePage(s, state.names) },
        )
        val pager = rememberPagerState { pages.size }
        val scope = rememberCoroutineScope()
        val reduced = LocalReducedMotion.current
        fun go(page: Int) = scope.launch { if (reduced) pager.scrollToPage(page) else pager.animateScrollToPage(page) }
        // Where you are in the story.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.sm).clearAndSetSemantics { contentDescription = "Page ${pager.currentPage + 1} of ${pages.size}" },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            repeat(pages.size) { i ->
                Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(if (i <= pager.currentPage) Mnyboxd.colors.accent else Mnyboxd.colors.chartMuted))
            }
        }
        HorizontalPager(pager, Modifier.weight(1f), pageSpacing = Space.md) { p ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter, vertical = Space.lg),
                verticalArrangement = Arrangement.Center,
            ) { SectionCard(padding = Space.xxl) { pages[p]() } }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.md)) {
            if (pager.currentPage > 0) TextButton(onClick = { go(pager.currentPage - 1) }) { Text("Previous") }
            Spacer(Modifier.weight(1f))
            if (pager.currentPage < pages.lastIndex) Button(onClick = { go(pager.currentPage + 1) }) { Text("Next") }
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(Space.lg))
}

@Composable
private fun Muted(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted)

@Composable
private fun TotalPage(s: YearStory, dates: String?) {
    val c = Mnyboxd.colors
    Title(if (s.finished) "That was ${s.year}" else "${s.year} so far")
    MoneyText(s.spentPaise, MaterialTheme.typography.displayMedium, countUpOnFirstShow = true)
    Muted("spent across ${s.expenseCount} ${if (s.expenseCount == 1) "expense" else "expenses"} in ${days(s.days)}")
    // Its twelve months, when they don't start on the 1st.
    if (dates != null) Muted(dates)
    s.change?.let { ch ->
        Spacer(Modifier.height(Space.md))
        Text(
            when { ch > 0 -> "↑ $ch% more than the same days of ${s.year - 1}"; ch < 0 -> "↓ ${-ch}% less than the same days of ${s.year - 1}"; else -> "The same as ${s.year - 1}" },
            style = MaterialTheme.typography.titleSmall, color = if (ch > 0) c.warning else c.positive,
        )
    }
    if (s.incomePaise > 0) {
        Spacer(Modifier.height(Space.xl))
        Fact("Came in", Money.format(s.incomePaise))
        Fact(if (s.savedPaise >= 0) "You kept" else "Spent beyond what came in", Money.format(abs(s.savedPaise)))
    }
}

@Composable
private fun Fact(label: String, value: String, detail: String? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = Space.sm).semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted)
        Text(value, style = MaterialTheme.typography.titleLarge)
        if (detail != null) Muted(detail)
    }
}

@Composable
private fun MonthsPage(s: YearStory) {
    val c = Mnyboxd.colors
    Title("Month by month")
    val max = s.months.max().coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(160.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
        s.months.forEachIndexed { i, v ->
            val m = YearMonth.of(s.year, i + 1)
            Column(
                Modifier.weight(1f).fillMaxHeight().clearAndSetSemantics { contentDescription = "${m.format(Formats.month)}: ${Money.format(v)}" },
                verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth().fillMaxHeight((v.toFloat() / max).coerceIn(0.02f, 1f)).clip(RoundedCornerShape(4.dp))
                            .background(if (m == s.busiestMonth) c.accent else if (v > 0) c.accent.copy(alpha = 0.4f) else c.chartMuted),
                    )
                }
                Text(m.format(Formats.shortMonth).take(1), style = MaterialTheme.typography.labelSmall, color = c.muted)
            }
        }
    }
    Spacer(Modifier.height(Space.lg))
    s.busiestMonth?.let { Fact("Biggest month", it.format(Formats.month), Money.format(s.spentIn(it))) }
    s.quietestMonth?.takeIf { it != s.busiestMonth }?.let { Fact("Quietest month", it.format(Formats.month), Money.format(s.spentIn(it).coerceAtLeast(0))) }
}

@Composable
private fun CategoriesPage(s: YearStory, names: Map<Long, String>) {
    Title("Where it went")
    val total = s.categories.sumOf { it.second }
    if (total <= 0) Muted("Refunds cancelled out what you spent.")
    s.categories.take(5).forEachIndexed { i, (id, v) -> ProportionRow(name(id, names), v, total, Mnyboxd.colors.chartPalette.let { it[i % it.size] }) }
}

@Composable
private fun MomentsPage(s: YearStory, names: Map<Long, String>) {
    Title("Moments")
    Fact("Biggest expense", Money.format(s.biggestPaise), listOfNotNull(name(s.biggestCategoryId, names), s.biggestDay?.format(Formats.dayHeader)).joinToString(" · "))
    Fact("No-spend days", days(s.noSpendDays), "out of ${days(s.days)}")
    if (s.longestStreak > 1) Fact("Longest run without spending", days(s.longestStreak))
}

@Composable
private fun SharePage(s: YearStory, names: Map<Long, String>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val top = s.categories.firstOrNull()?.let { name(it.first, names) }
    fun share(amounts: Boolean) = scope.launch {
        runCatching { RecapShare.share(context, YearShare.render(s, top, amounts), s.year.toString(), "Share your year") }
    }
    Title("Share your ${s.year}")
    Muted("A picture of your year. Without amounts, it shows only its shape: your months, top category and no-spend days.")
    Spacer(Modifier.height(Space.xl))
    Button(onClick = { share(false) }, modifier = Modifier.fillMaxWidth()) { Text("Share without amounts") }
    OutlinedButton(onClick = { share(true) }, modifier = Modifier.fillMaxWidth()) { Text("Share with amounts") }
}

/** The year as a picture, in the same style as [RecapShare]. */
object YearShare {
    private const val W = 1080
    private const val H = 1350

    fun render(s: YearStory, topCategory: String?, amounts: Boolean): Bitmap {
        val bmp = createBitmap(W, H)
        val c = Canvas(bmp)
        val fg = 0xFFF2F4F5.toInt()
        val muted = 0xFF8C969E.toInt()
        val accent = 0xFF7FD1AE.toInt()
        c.drawColor(0xFF101418.toInt())
        fun paint(color: Int, size: Float, bold: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; textSize = size; typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        val left = 96f
        /** Shrinks a long line (a category's name) to fit. */
        fun text(t: String, y: Float, p: Paint) {
            val room = W - 2 * left
            val w = p.measureText(t)
            if (w > room) p.textSize *= room / w
            c.drawText(t, left, y, p)
        }
        text(if (s.finished) "MY YEAR" else "MY YEAR SO FAR", 170f, paint(accent, 40f, true).apply { letterSpacing = 0.12f })
        text(s.year.toString(), 310f, paint(fg, 130f, true))
        if (amounts) {
            text(Money.format(s.spentPaise.coerceAtLeast(0)), 460f, paint(fg, 96f, true))
            text("spent", 520f, paint(muted, 44f))
        } else {
            text(days(s.noSpendDays) + " with nothing spent", 460f, paint(fg, 64f, true))
        }
        s.change?.let { ch ->
            text(when { ch > 0 -> "↑ $ch% on ${s.year - 1}"; ch < 0 -> "↓ ${-ch}% on ${s.year - 1}"; else -> "Same as ${s.year - 1}" }, 600f, paint(if (ch > 0) 0xFFF2A65A.toInt() else accent, 46f, true))
        }
        val top = 680f
        val bottom = 960f
        val max = s.months.max().coerceAtLeast(1)
        val gap = 18f
        val bw = (W - 2 * left - gap * 11) / 12
        s.months.forEachIndexed { i, v ->
            val h = if (v > 0) ((bottom - top) * v / max).coerceAtLeast(10f) else 5f
            val x = left + i * (bw + gap)
            c.drawRoundRect(RectF(x, bottom - h, x + bw, bottom), 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (v > 0) accent else 0xFF2A3036.toInt() })
            c.drawText(YearMonth.of(s.year, i + 1).format(Formats.shortMonth).take(1), x + bw / 2 - 10f, bottom + 48f, paint(muted, 32f))
        }
        val facts = buildList {
            if (topCategory != null) add("Most on $topCategory" + if (amounts) " · ${Money.format(s.categories.first().second)}" else "")
            s.quietestMonth?.let { add("Quietest month: ${it.format(Formats.month)}") }
            if (amounts) add("${days(s.noSpendDays)} with nothing spent") else if (s.longestStreak > 1) add("${days(s.longestStreak)} in a row without spending")
        }
        facts.forEachIndexed { i, f -> text(f, 1100f + i * 60f, paint(fg, 40f)) }
        val brand = paint(muted, 34f, true).apply { letterSpacing = 0.1f }
        c.drawText("MNYBOXD", W - left - brand.measureText("MNYBOXD"), H - 50f, brand)
        return bmp
    }
}
