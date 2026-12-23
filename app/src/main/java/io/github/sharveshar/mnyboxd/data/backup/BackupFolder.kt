// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.backup

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.core.net.toUri
import java.io.IOException

/** The folder automatic backups go to. Files are named by the string [create] returns. */
interface BackupFolder {
    @Throws(IOException::class) fun create(folder: String, name: String): String
    @Throws(IOException::class) fun write(file: String, bytes: ByteArray)
    @Throws(IOException::class) fun read(file: String): ByteArray
    fun exists(file: String): Boolean
    fun delete(file: String)
}

/** A folder the user picked with Android's own picker. MNYBOXD can use that folder and no other. */
class PickedFolder(context: Context) : BackupFolder {
    private val resolver: ContentResolver = context.contentResolver

    override fun create(folder: String, name: String): String = io {
        val tree = folder.toUri()
        val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        DocumentsContract.createDocument(resolver, dir, BackupCodec.MIME_TYPE, name)?.toString()
    }

    override fun write(file: String, bytes: ByteArray) {
        io { resolver.openOutputStream(file.toUri(), "wt")?.use { it.write(bytes); it.flush() } }
    }

    override fun read(file: String): ByteArray = io { resolver.openInputStream(file.toUri())?.use { BackupCodec.readBounded(it) } }

    override fun exists(file: String): Boolean = runCatching {
        resolver.query(file.toUri(), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), Bundle.EMPTY, null)?.use { it.moveToFirst() } == true
    }.getOrDefault(false)

    override fun delete(file: String) {
        runCatching { DocumentsContract.deleteDocument(resolver, file.toUri()) }
    }

    /** Providers throw all sorts (SecurityException, IllegalArgumentException) when a folder has gone. */
    private fun <T : Any> io(block: () -> T?): T = try {
        block() ?: throw IOException("The folder didn't answer")
    } catch (e: IOException) {
        throw e
    } catch (e: RuntimeException) {
        throw IOException(e)
    }

    companion object {
        private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /** Keeps the grant for the picked folder across restarts, and returns the folder's name. */
        fun keep(context: Context, tree: Uri): String {
            context.contentResolver.takePersistableUriPermission(tree, ACCESS)
            return runCatching {
                val dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                context.contentResolver.query(dir, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), Bundle.EMPTY, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: "The folder you chose"
        }

        fun release(context: Context, tree: String?) {
            if (tree != null) runCatching { context.contentResolver.releasePersistableUriPermission(tree.toUri(), ACCESS) }
        }
    }
}
