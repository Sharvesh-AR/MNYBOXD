// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data

import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import androidx.test.core.app.ApplicationProvider
import io.github.sharveshar.mnyboxd.HangWatchdog
import io.github.sharveshar.mnyboxd.data.backup.PickedFolder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.minutes

/** The folder code against a documents provider like the one behind Android's folder picker. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PickedFolderTest {
    @get:Rule val watchdog = HangWatchdog(2.minutes)
    @get:Rule val tmp = TemporaryFolder()

    class Files : DocumentsProvider() {
        override fun onCreate() = true
        private fun file(id: String) = if (id == "root") dir else File(dir, id.removePrefix("root/"))
        override fun isChildDocument(parent: String, child: String) = child.startsWith(parent)
        override fun queryRoots(p: Array<out String>?) = MatrixCursor(arrayOf("root_id"))
        override fun queryChildDocuments(parent: String, p: Array<out String>?, sort: String?) = MatrixCursor(arrayOf(Document.COLUMN_DOCUMENT_ID))
        override fun queryDocument(id: String, p: Array<out String>?) = MatrixCursor(p ?: arrayOf(Document.COLUMN_DOCUMENT_ID)).apply {
            if (file(id).exists()) addRow(columnNames.map { if (it == Document.COLUMN_DOCUMENT_ID) id else file(id).name })
        }
        override fun createDocument(parent: String, mime: String, name: String): String { check(File(file(parent), name).createNewFile()); return "$parent/$name" }
        override fun deleteDocument(id: String) { check(file(id).delete()) }
        override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor = ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.parseMode(mode))
        companion object { lateinit var dir: File }
    }

    @Test fun `creates, writes, reads back, finds and deletes one file`() {
        Files.dir = tmp.newFolder("Backups")
        Robolectric.buildContentProvider(Files::class.java).create(
            ProviderInfo().apply {
                authority = "test.documents"; exported = true; grantUriPermissions = true
                readPermission = android.Manifest.permission.MANAGE_DOCUMENTS; writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
            },
        )
        val folder = PickedFolder(ApplicationProvider.getApplicationContext())
        val tree = DocumentsContract.buildTreeDocumentUri("test.documents", "root").toString()
        val file = folder.create(tree, "a.mnyboxd")
        val bytes = ByteArray(100_000) { (it % 251).toByte() }
        folder.write(file, bytes)
        assertArrayEquals(bytes, folder.read(file))
        assertArrayEquals(bytes, File(Files.dir, "a.mnyboxd").readBytes())
        assertTrue(folder.exists(file))
        folder.delete(file)
        assertFalse(folder.exists(file))
        assertEquals(0, Files.dir.list()!!.size)
        // Whatever a provider throws, the backup only has to deal with one kind of failure.
        assertThrows(IOException::class.java) { folder.read(file) }
        assertThrows(IOException::class.java) { folder.create(DocumentsContract.buildTreeDocumentUri("no.such.provider", "root").toString(), "b") }
    }
}
