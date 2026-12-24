// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.ui.settings

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import io.github.sharveshar.mnyboxd.R
import io.github.sharveshar.mnyboxd.ui.theme.Mnyboxd
import io.github.sharveshar.mnyboxd.ui.theme.Space

private data class License(val name: String, val license: String)

private val licenses = listOf(
    License("SQLCipher for Android (Community Edition), Zetetic LLC", "BSD-style licence · includes SQLite and LibTomCrypt (public domain)"),
    License("AndroidX, Jetpack Compose, Material 3 & Material Icons", "Apache License 2.0"),
    License("Kotlin, kotlinx.coroutines, kotlinx.serialization", "Apache License 2.0"),
    License("Okio, Guava ListenableFuture, JetBrains & JSpecify annotations", "Apache License 2.0"),
    License("Protocol Buffers (via AndroidX DataStore)", "BSD-3-Clause"),
)

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val version = remember {
        runCatching {
            val info = if (Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION") context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName
        }.getOrNull() ?: ""
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(Space.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
            Text("About", style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.gutter)) {
            Spacer(Modifier.height(Space.lg))
            Text("MNYBOXD", style = MaterialTheme.typography.displaySmall)
            Text("Version $version", style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
            Spacer(Modifier.height(Space.xl))
            AboutBlock(
                "Privacy",
                "MNYBOXD works offline. It goes online only to GitHub, to see whether there's a newer MNYBOXD: each time you open it (at most every 15 minutes) and every few hours in the background so it can notify you (switch both off in Settings → Tell me about updates) and when you tap Check for updates. An update is downloaded only when you say so. Nothing about you or your money is sent. " +
                    "There is no account, no analytics, no ads and no tracking. " +
                    "Your records are stored in an encrypted database on this phone, protected by a key held in Android Keystore.",
            )
            AboutBlock(
                "Backups",
                "Android cloud and device-to-device backup are disabled for MNYBOXD, so your data is never copied to the cloud without you. " +
                    "Export an encrypted backup from Settings and keep it somewhere safe; Import backup brings it back. If you uninstall the app or reset your phone without a backup, your records can't be recovered.",
            )
            AboutBlock(
                "Voice entry",
                "Voice uses your phone's speech recognition service. Depending on the device, that service may process audio online. MNYBOXD never stores audio, and you always confirm before anything is saved.",
            )
            AboutBlock("Not a bank", "MNYBOXD never connects to banks or payment apps and never moves money. Balances are calculated from what you record.")
            Spacer(Modifier.height(Space.md))
            Text("Open-source licences", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(Space.sm))
            licenses.forEach {
                Column(Modifier.padding(vertical = Space.sm)) {
                    Text(it.name, style = MaterialTheme.typography.bodyMedium)
                    Text(it.license, style = MaterialTheme.typography.bodySmall, color = Mnyboxd.colors.muted)
                }
            }
            var showFull by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { showFull = !showFull }) { Text(if (showFull) "Hide full licence texts" else "Show full licence texts") }
            AnimatedVisibility(showFull) {
                val resources = LocalResources.current
                val notices = remember(resources) {
                    runCatching { resources.openRawResource(R.raw.open_source_notices).bufferedReader().use { it.readText() } }.getOrDefault("")
                }
                SelectionContainer {
                    Text(
                        notices,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = Mnyboxd.colors.muted,
                        modifier = Modifier.padding(vertical = Space.sm),
                    )
                }
            }
            Spacer(Modifier.height(Space.xxxl))
            BrandFooter()
            Spacer(Modifier.height(Space.xl))
        }
    }
}

@Composable
private fun AboutBlock(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(Space.xs))
    Text(body, style = MaterialTheme.typography.bodyMedium, color = Mnyboxd.colors.muted)
    Spacer(Modifier.height(Space.xl))
}
