// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.entry

import io.github.sharveshar.mnyboxd.ui.components.spokenAmount
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.rounded.Star
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.prefs.Feature
import io.github.sharveshar.mnyboxd.domain.currency.Currencies
import io.github.sharveshar.mnyboxd.domain.model.RepeatEvery
import io.github.sharveshar.mnyboxd.domain.model.TransactionType
import io.github.sharveshar.mnyboxd.domain.recurring.RepeatMath
import io.github.sharveshar.mnyboxd.ui.components.OriginAnchor
import io.github.sharveshar.mnyboxd.ui.components.OriginPopup
import io.github.sharveshar.mnyboxd.ui.components.SelectChip
import io.github.sharveshar.mnyboxd.ui.components.originAnchor
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import io.github.sharveshar.mnyboxd.update.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

internal enum class Extra { REPEAT, SPLIT, TRIP, CURRENCY, RECEIPTS, FAVOURITE }

/** Which extras apply to this entry, given the features switched on. */
internal fun extrasFor(state: EntryUiState): List<Extra> {
    val f = state.form
    val new = f.editId == null && f.refundOf == null
    return buildList {
        if (Feature.SPLIT in state.features && new && f.type == TransactionType.EXPENSE) add(Extra.SPLIT)
        if (Feature.REPEATING in state.features && new) add(Extra.REPEAT)
        if (Feature.CURRENCY in state.features && f.type != TransactionType.TRANSFER) { add(Extra.CURRENCY); if (state.trips.isNotEmpty() || f.tripId != null) add(Extra.TRIP) }
        if (Feature.RECEIPTS in state.features && f.type != TransactionType.TRANSFER && f.editId == null) add(Extra.RECEIPTS)
        if (Feature.FAVOURITES in state.features && new && f.type != TransactionType.TRANSFER && !f.splitting) add(Extra.FAVOURITE)
    }
}

/** A row of small chips under the main fields: each shows what's chosen and opens its choice. */
@Composable
internal fun EntryExtrasRow(state: EntryUiState, anchors: Map<Extra, OriginAnchor>, onOpen: (Extra) -> Unit) {
    val extras = extrasFor(state)
    if (extras.isEmpty()) return
    val f = state.form
    LazyRow(contentPadding = PaddingValues(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        extras.forEach { e ->
            item(key = e.name) {
                val (label, on) = when (e) {
                    Extra.FAVOURITE -> (if (f.favouriteName == null) "Favourite" else "Saved as favourite") to (f.favouriteName != null)
                    Extra.REPEAT -> (f.repeat?.let { "Repeats ${it.label.lowercase()}" } ?: "Repeat") to (f.repeat != null)
                    Extra.SPLIT -> (if (f.split.isEmpty()) "Split" else "Split · ${f.split.size + 1} people") to f.split.isNotEmpty()
                    Extra.TRIP -> (state.trips.firstOrNull { it.trip.id == f.tripId }?.trip?.name ?: "Trip") to (f.tripId != null)
                    Extra.CURRENCY -> (f.foreignCurrency ?: "₹ INR") to (f.foreignCurrency != null)
                    Extra.RECEIPTS -> (if (f.receipts.isEmpty()) "Receipt" else "${f.receipts.size} ${if (f.receipts.size == 1) "receipt" else "receipts"}") to f.receipts.isNotEmpty()
                }
                val icon = when (e) {
                    Extra.FAVOURITE -> Icons.Rounded.Star
                    Extra.REPEAT -> Icons.Rounded.Repeat
                    Extra.SPLIT -> Icons.Rounded.CallSplit
                    Extra.TRIP -> Icons.Rounded.FlightTakeoff
                    Extra.CURRENCY -> Icons.Rounded.CurrencyExchange
                    Extra.RECEIPTS -> Icons.Rounded.PhotoCamera
                }
                SelectChip(on, label, { onOpen(e) }, icon = icon, modifier = Modifier.originAnchor(anchors.getValue(e)))
            }
        }
    }
}

/**
 * Favourites, above everything else in Quick Add: a tap adds one straight away, touch and hold
 * fills the form in instead, to change something first.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FavouritesRow(state: EntryUiState, enabled: Boolean, onAdd: (Long) -> Unit, onFill: (Long) -> Unit) {
    if (state.favourites.isEmpty()) return
    LazyRow(contentPadding = PaddingValues(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        items(state.favourites, key = { it.id }) { f ->
            val shape = RoundedCornerShape(18.dp)
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(shape)
                    .background(Mnyboxd.colors.card)
                    .combinedClickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClickLabel = "Add now",
                        onLongClickLabel = "Change before adding",
                        onLongClick = { onFill(f.id) },
                        onClick = { onAdd(f.id) },
                    )
                    .semantics(mergeDescendants = true) { contentDescription = "Favourite: ${f.name}, ${spokenAmount(f.amountPaise)}" }
                    .padding(horizontal = Space.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Star, contentDescription = null, tint = Mnyboxd.colors.muted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(Space.sm))
                Text(f.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp).clearAndSetSemantics {})
                Spacer(Modifier.width(Space.sm))
                Text(Money.format(f.amountPaise), style = MaterialTheme.typography.labelLarge, color = Mnyboxd.colors.muted, modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }
}

/** Notes typed before. The row keeps its height, so the field under it doesn't jump while typing. */
@Composable
internal fun NoteSuggestionsRow(notes: List<String>, onPick: (String) -> Unit) {
    LazyRow(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        contentPadding = PaddingValues(horizontal = Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalAlignment = Alignment.CenterVertically,
    ) {
        items(notes, key = { it }) { n -> SelectChip(false, n, { onPick(n) }) }
    }
}

@Composable
internal fun FavouritePopup(visible: Boolean, anchor: OriginAnchor, state: EntryUiState, onSet: (String?) -> Unit, onDismiss: () -> Unit) {
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDismiss) {
        val f = state.form
        var name by remember(visible) { mutableStateOf(f.favouriteName ?: f.note.trim().take(40).ifBlank { state.categories.firstOrNull { it.id == f.categoryId }?.name.orEmpty() }) }
        Column(Modifier.padding(Space.xl)) {
            PopupTitle("Save as a favourite", "Next time it's one tap at the top of Quick Add, or on the Favourites widget: same amount, category and account.")
            OutlinedTextField(
                value = name, onValueChange = { name = it.take(40) }, label = { Text("Name") }, placeholder = { Text("e.g. Tea") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.align(Alignment.End).padding(top = Space.md)) {
                TextButton(onClick = { onSet(null); onDismiss() }) { Text(if (f.favouriteName == null) "Cancel" else "Don't save it") }
                TextButton(onClick = { onSet(name.trim()); onDismiss() }) { Text("Save as favourite") }
            }
        }
    }
}

@Composable
private fun PopupTitle(text: String, sub: String? = null) {
    Text(text, style = MaterialTheme.typography.titleLarge)
    if (sub != null) {
        Spacer(Modifier.height(Space.xs))
        Text(sub, style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted)
    }
    Spacer(Modifier.height(Space.lg))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RepeatPopup(visible: Boolean, anchor: OriginAnchor, state: EntryUiState, onPick: (RepeatEvery?) -> Unit, onDismiss: () -> Unit) {
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDismiss) {
        val f = state.form
        val date = Instant.ofEpochMilli(f.occurredAt).atZone(ZoneId.systemDefault()).toLocalDate()
        Column(Modifier.padding(Space.xl)) {
            PopupTitle("Repeat this", "MNYBOXD adds it again on the day, every time. Change or stop it in Budgets → Repeating.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                SelectChip(f.repeat == null, "Doesn't repeat", { onPick(null) })
                RepeatEvery.entries.forEach { e -> SelectChip(f.repeat == e, e.label, { onPick(e) }) }
            }
            f.repeat?.let { e ->
                Spacer(Modifier.height(Space.md))
                Text(
                    RepeatMath.describe(e, 1, date) + ". Next: " + io.github.sharveshar.mnyboxd.ui.common.Formats.relativeDay(RepeatMath.next(date, e, 1, date.dayOfMonth), date) + ".",
                    style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted,
                )
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Done") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SplitPopup(visible: Boolean, anchor: OriginAnchor, state: EntryUiState, vm: EntryViewModel, onDismiss: () -> Unit) {
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDismiss) {
        val f = state.form
        var name by rememberSaveable { mutableStateOf("") }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.xl)) {
            PopupTitle("Split with friends", "Only your share counts as spending. Each friend's share shows in Lent & borrowed until they pay you back.")
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(40) },
                    placeholder = { Text("Add a friend") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { vm.addFriend(name); name = "" }),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Space.sm))
                Button(onClick = { vm.addFriend(name); name = "" }, enabled = name.isNotBlank()) { Text("Add") }
            }
            val suggestions = state.people.filter { p -> f.split.none { it.name.equals(p, true) } }.take(8)
            if (suggestions.isNotEmpty()) {
                Spacer(Modifier.height(Space.sm))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    suggestions.forEach { p -> SelectChip(false, "+ $p", { vm.addFriend(p) }) }
                }
            }
            if (f.split.isNotEmpty()) {
                Spacer(Modifier.height(Space.lg))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    SelectChip(f.splitEqual, "Equally", { vm.setSplitEqual(true) })
                    SelectChip(!f.splitEqual, "By amount", { vm.setSplitEqual(false) })
                }
                Spacer(Modifier.height(Space.md))
                val shares = f.shares()
                f.split.forEach { friend ->
                    Row(Modifier.fillMaxWidth().padding(vertical = Space.xxs), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { vm.removeFriend(friend.name) }) { Icon(Icons.Rounded.Close, contentDescription = "Remove ${friend.name}") }
                        Text(friend.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        if (f.splitEqual) {
                            Text(Money.format(shares.firstOrNull { it.person == friend.name }?.amountPaise ?: 0), style = MaterialTheme.typography.bodyLarge)
                        } else {
                            OutlinedTextField(
                                value = friend.amountText, onValueChange = { vm.setShare(friend.name, it) },
                                prefix = { Text("₹") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.width(130.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(Space.sm))
                val mine = f.myShare()
                Text(
                    when {
                        f.amount.paise == null -> "Type the whole bill on the keypad."
                        mine == null -> "Friends' parts add up to the whole bill or more: your share must be more than ₹0."
                        else -> "Your share: ${Money.format(mine)} of ${Money.format(f.amount.paise!!)}"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = if (mine == null && f.amount.paise != null) Mnyboxd.colors.negative else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(Space.md))
                Text("Who paid?", style = MaterialTheme.typography.labelMedium, color = Mnyboxd.colors.muted)
                Spacer(Modifier.height(Space.xs))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    SelectChip(f.splitPaidBy == null, "You", { vm.setPaidBy(null) })
                    f.split.forEach { friend -> SelectChip(f.splitPaidBy == friend.name, friend.name, { vm.setPaidBy(friend.name) }) }
                }
                Spacer(Modifier.height(Space.xs))
                Text(
                    if (f.splitPaidBy == null) "The whole bill leaves the account you paid with; your friends owe you their parts."
                    else "You owe ${f.splitPaidBy} your share. Pay them back from Lent & borrowed.",
                    style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted,
                )
            }
            Row(Modifier.align(Alignment.End).padding(top = Space.md)) {
                if (f.split.isNotEmpty()) TextButton(onClick = { vm.clearSplit(); onDismiss() }) { Text("Don't split") }
                TextButton(onClick = onDismiss) { Text("Done") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TripPopup(visible: Boolean, anchor: OriginAnchor, state: EntryUiState, onPick: (Long?) -> Unit, onDismiss: () -> Unit) {
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.xl)) {
            PopupTitle("Part of a trip?")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                SelectChip(state.form.tripId == null, "No trip", { onPick(null) })
                state.trips.forEach { t -> SelectChip(state.form.tripId == t.trip.id, t.trip.name, { onPick(t.trip.id) }) }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Done") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CurrencyPopup(visible: Boolean, anchor: OriginAnchor, state: EntryUiState, vm: EntryViewModel, onDismiss: () -> Unit) {
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDismiss) {
        val f = state.form
        Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.xl)) {
            PopupTitle("Paid in", "Type the amount in that currency. MNYBOXD works out the rupees from the rate you give, and every total uses the rupees.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                SelectChip(f.foreignCurrency == null, "₹ INR", { vm.setCurrency(null) })
                Currencies.ALL.forEach { c -> SelectChip(f.foreignCurrency == c.code, "${c.symbol} ${c.code}", { vm.setCurrency(c.code) }) }
            }
            f.foreignCurrency?.let { code ->
                Spacer(Modifier.height(Space.lg))
                OutlinedTextField(
                    value = f.rateText, onValueChange = vm::setRate,
                    label = { Text("₹ for 1 $code") }, placeholder = { Text("e.g. 83.25") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = { Text("From your card statement or exchange receipt. Remembered for next time.") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Done") }
        }
    }
}

@Composable
internal fun ReceiptsPopup(visible: Boolean, anchor: OriginAnchor, state: EntryUiState, vm: EntryViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var cameraUri by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris -> vm.addReceipts(uris.map { it.toString() }) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> cameraUri?.let { if (ok) vm.addReceipts(listOf(it)) } }
    OriginPopup(visible = visible, anchor = anchor, onDismissRequest = onDismiss) {
        val f = state.form
        Column(Modifier.padding(Space.xl)) {
            PopupTitle("Receipt photos", "Kept only on this phone, made smaller, and without the location the camera saved. Included in encrypted backups.")
            if (f.receipts.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    f.receipts.forEach { uri ->
                        item(key = uri) {
                            Box {
                                Thumbnail(uri, Modifier.size(96.dp).clip(RoundedCornerShape(12.dp)))
                                IconButton(
                                    onClick = { vm.removeReceipt(uri) },
                                    modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.background.copy(alpha = 0.8f)),
                                ) { Icon(Icons.Rounded.Close, contentDescription = "Remove photo", modifier = Modifier.size(16.dp)) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(Space.md))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedButton(onClick = {
                    val dir = File(context.cacheDir, "camera").apply { mkdirs() }
                    val file = File(dir, UUID.randomUUID().toString() + ".jpg")
                    val uri = FileProvider.getUriForFile(context, context.packageName + AppUpdater.AUTHORITY_SUFFIX, file)
                    cameraUri = uri.toString()
                    runCatching { camera.launch(uri) }
                }, enabled = f.receipts.size < 6) {
                    Icon(Icons.Rounded.PhotoCamera, contentDescription = null)
                    Spacer(Modifier.width(Space.xs))
                    Text("Take photo")
                }
                OutlinedButton(onClick = { runCatching { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }, enabled = f.receipts.size < 6) {
                    Icon(Icons.Rounded.PhotoLibrary, contentDescription = null)
                    Spacer(Modifier.width(Space.xs))
                    Text("Choose")
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Done") }
        }
    }
}

/** A small picture of the photo at [uri], decoded off the main thread at thumbnail size. */
@Composable
internal fun Thumbnail(uri: String, modifier: Modifier) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val u = uri.toUri()
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 300) sample *= 2
                context.contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(modifier.background(Mnyboxd.colors.card)) {
        bitmap?.let { Image(it, contentDescription = "Receipt photo", contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize()) }
    }
}
