// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.repo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import io.github.sharveshar.mnyboxd.data.db.AttachmentEntity
import io.github.sharveshar.mnyboxd.data.db.MnyboxdDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * Receipt photos. Each is re-saved as a JPEG of at most [MAX_SIDE] pixels a side in MNYBOXD's
 * private files (receipts/), which also drops everything else the photo carried, such as where it
 * was taken. Nothing leaves the phone except in an encrypted backup.
 */
class AttachmentRepository(private val db: MnyboxdDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao = db.attachmentDao()

    fun observeFor(transactionId: Long): Flow<List<AttachmentEntity>> = dao.observeFor(transactionId)

    /** Adds the photo at [uri] to [transactionId]. Null with the photo added, else why not. */
    suspend fun add(context: Context, transactionId: Long, uri: Uri): String? = withContext(Dispatchers.IO) {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input -> shrink(input) { context.contentResolver.openInputStream(uri) } }
        }.getOrNull() ?: return@withContext "That photo couldn't be read"
        addBytes(context, transactionId, bytes)
    }

    /** Stores already-shrunk JPEG [bytes] (a restore, or a photo just taken). */
    suspend fun addBytes(context: Context, transactionId: Long, bytes: ByteArray, createdAt: Long = clock()): String? = withContext(Dispatchers.IO) {
        if (db.transactionDao().getById(transactionId) == null) return@withContext "The transaction is gone"
        val name = UUID.randomUUID().toString() + ".jpg"
        val file = File(dir(context), name)
        runCatching { file.writeBytes(bytes) }.getOrElse { return@withContext "There's no room to save the photo" }
        dao.insert(AttachmentEntity(transactionId = transactionId, fileName = name, sizeBytes = bytes.size.toLong(), createdAt = createdAt))
        null
    }

    suspend fun delete(context: Context, id: Long) = withContext(Dispatchers.IO) {
        val a = dao.get(id) ?: return@withContext
        dao.delete(id)
        file(context, a).delete()
    }

    suspend fun getAll(): List<AttachmentEntity> = dao.getAll()

    /** Photos of deleted transactions, and files no row points at, go. */
    suspend fun tidy(context: Context) = withContext(Dispatchers.IO) {
        dao.orphans().forEach { dao.delete(it.id); file(context, it).delete() }
        val known = dao.getAll().map { it.fileName }.toSet()
        dir(context).listFiles()?.filter { it.name !in known }?.forEach { it.delete() }
    }

    /** Every photo goes (Reset, or before a restore brings its own). */
    suspend fun deleteAll(context: Context) = withContext(Dispatchers.IO) {
        dao.deleteAll()
        dir(context).listFiles()?.forEach { it.delete() }
    }

    companion object {
        const val MAX_SIDE = 1600
        const val QUALITY = 80

        fun dir(context: Context): File = File(context.filesDir, "receipts").apply { mkdirs() }
        fun file(context: Context, a: AttachmentEntity): File = File(dir(context), File(a.fileName).name)

        private fun degrees(orientation: Int): Int = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 270
            else -> 0
        }

        /** Decodes at no more than twice [MAX_SIDE], turns it upright, scales and re-encodes. */
        fun shrink(input: InputStream, reopen: () -> InputStream?): ByteArray? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(input, null, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
            val decoded = reopen()?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: return null
            val rotation = reopen()?.use { runCatching { degrees(ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) }.getOrDefault(0) } ?: 0
            val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(decoded.width, decoded.height))
            val m = Matrix().apply { if (scale < 1f) postScale(scale, scale); if (rotation != 0) postRotate(rotation.toFloat()) }
            val out = if (scale < 1f || rotation != 0) Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true) else decoded
            return java.io.ByteArrayOutputStream().use { o ->
                out.compress(Bitmap.CompressFormat.JPEG, QUALITY, o)
                if (out !== decoded) out.recycle()
                decoded.recycle()
                o.toByteArray()
            }
        }
    }
}
