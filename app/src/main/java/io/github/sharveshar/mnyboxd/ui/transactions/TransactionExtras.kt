// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.transactions

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sharveshar.mnyboxd.AppContainer
import io.github.sharveshar.mnyboxd.core.money.Money
import io.github.sharveshar.mnyboxd.data.db.AttachmentEntity
import io.github.sharveshar.mnyboxd.data.db.TransactionRow
import io.github.sharveshar.mnyboxd.data.repo.AttachmentRepository
import io.github.sharveshar.mnyboxd.domain.currency.Currencies
import io.github.sharveshar.mnyboxd.domain.model.LoanKind
import io.github.sharveshar.mnyboxd.ui.components.DetailRow
import io.github.sharveshar.mnyboxd.ui.components.SectionCard
import io.github.sharveshar.mnyboxd.ui.components.SectionHeader
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space
import io.github.sharveshar.mnyboxd.update.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Trip, other currency and split details for a transaction's page; nothing when it has none. */
@Composable
internal fun TransactionExtraDetails(container: AppContainer, row: TransactionRow) {
    val repos = container.repositories
    val trip by remember(row.tripId) { row.tripId?.let { repos.trips.observe(it) } ?: flowOf(null) }.collectAsStateWithLifecycle(null)
    val ref by produceState<String?>(null, row.id) { value = repos.transactions.getById(row.id)?.clientRef }
    val shares by remember(ref) { ref?.let { repos.loans.observeSplit(it) } ?: emptyFlow() }.collectAsStateWithLifecycle(emptyList())
    if (trip == null && row.foreignCurrency == null && shares.isEmpty()) return
    Spacer(Modifier.height(Space.md))
    SectionCard {
        trip?.let { DetailRow("Trip", it.name) }
        if (row.foreignCurrency != null && row.foreignAmount != null) {
            DetailRow("Paid in ${row.foreignCurrency}", Currencies.format(row.foreignCurrency, row.foreignAmount))
            val rate = java.math.BigDecimal.valueOf(row.amountPaise).divide(java.math.BigDecimal.valueOf(row.foreignAmount), 4, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
            DetailRow("Rate", "₹$rate per ${row.foreignCurrency}")
        }
        if (shares.isNotEmpty()) {
            val lent = shares.filter { it.loan.kind == LoanKind.LENT }
            if (lent.isNotEmpty()) {
                DetailRow("Split", "Your share, of ${Money.format(row.amountPaise + lent.sumOf { it.loan.amountPaise })}")
                lent.forEach { s ->
                    val left = s.loan.amountPaise - s.repaidPaise
                    DetailRow(s.loan.person, if (left == 0L) "Paid back" else "Owes you ${Money.format(left)}")
                }
            }
            shares.filter { it.loan.kind == LoanKind.BORROWED }.forEach { s ->
                val left = s.loan.amountPaise - s.repaidPaise
                DetailRow("Paid by", s.loan.person + if (left == 0L) " · paid back" else " · you owe ${Money.format(left)}")
            }
        }
    }
}

/** Receipt photos: see them, add more, or remove one. */
@Composable
internal fun ReceiptsSection(container: AppContainer, transactionId: Long) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = container.repositories.attachments
    val photos by remember(transactionId) { repo.observeFor(transactionId) }.collectAsStateWithLifecycle(emptyList())
    var open by remember { mutableStateOf<AttachmentEntity?>(null) }
    var cameraUri by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
        scope.launch { uris.forEach { repo.add(context, transactionId, it) } }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri ?: return@rememberLauncherForActivityResult
        scope.launch {
            if (ok) repo.add(context, transactionId, uri.toUri())
            withContext(Dispatchers.IO) { File(context.cacheDir, "camera").listFiles()?.forEach { it.delete() } }
        }
    }
    SectionHeader(if (photos.isEmpty()) "Receipt" else "Receipts · ${photos.size}", Modifier.padding(top = Space.md))
    if (photos.isNotEmpty()) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            items(photos, key = { it.id }) { a ->
                StoredPhoto(context, a, Modifier.size(104.dp).clip(RoundedCornerShape(14.dp)).clickable { open = a })
            }
        }
        Spacer(Modifier.height(Space.sm))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        OutlinedButton(onClick = {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val uri = FileProvider.getUriForFile(context, context.packageName + AppUpdater.AUTHORITY_SUFFIX, File(dir, UUID.randomUUID().toString() + ".jpg"))
            cameraUri = uri.toString()
            runCatching { camera.launch(uri) }
        }) {
            Icon(Icons.Rounded.PhotoCamera, contentDescription = null)
            Spacer(Modifier.width(Space.xs))
            Text("Take photo")
        }
        OutlinedButton(onClick = { runCatching { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }) {
            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null)
            Spacer(Modifier.width(Space.xs))
            Text("Choose")
        }
    }
    open?.let { a ->
        Dialog(onDismissRequest = { open = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
                StoredPhoto(context, a, Modifier.fillMaxSize(), fit = true, full = true)
                Row(Modifier.align(Alignment.TopEnd).padding(Space.sm)) {
                    IconButton(onClick = { scope.launch { repo.delete(context, a.id) }; open = null }) { Icon(Icons.Rounded.Delete, contentDescription = "Delete photo", tint = Color.White) }
                    IconButton(onClick = { open = null }) { Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White) }
                }
            }
        }
    }
}

@Composable
private fun StoredPhoto(context: android.content.Context, a: AttachmentEntity, modifier: Modifier, fit: Boolean = false, full: Boolean = false) {
    val bitmap by produceState<ImageBitmap?>(null, a.id, full) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val file = AttachmentRepository.file(context, a)
                val opts = BitmapFactory.Options().apply { inSampleSize = if (full) 1 else 4 }
                BitmapFactory.decodeFile(file.path, opts)?.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(modifier.background(if (full) Color.Black else Mnyboxd.colors.card), contentAlignment = Alignment.Center) {
        bitmap?.let { Image(it, contentDescription = "Receipt photo", contentScale = if (fit) ContentScale.Fit else ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            ?: Text(if (full) "" else "…", color = Mnyboxd.colors.muted, style = MaterialTheme.typography.bodySmall)
    }
}
