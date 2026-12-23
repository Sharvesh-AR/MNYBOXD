// SPDX-FileCopyrightText: 2026 ARS (Sharvesh-AR)
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.sharveshar.mnyboxd.data.backup

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps the automatic backup's password so it can run without asking for it. */
interface BackupVault {
    fun lock(password: CharArray): String

    /** Null when it can't be read any more (the phone's Keystore lost the key). */
    fun unlock(stored: String): CharArray?
    fun forget()
}

/**
 * The password is encrypted with an AES-256-GCM key that lives in the Android Keystore and never
 * leaves it; only the encrypted form is stored. The key is used for nothing else.
 */
class KeystoreVault : BackupVault {
    override fun lock(password: CharArray): String {
        val buffer = Charsets.UTF_8.encode(CharBuffer.wrap(password))
        val plain = ByteArray(buffer.remaining()).also { buffer.get(it) }
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key(create = true)!!)
            cipher.updateAAD(AAD)
            val ct = cipher.doFinal(plain)
            return Base64.getEncoder().encodeToString(byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + ct)
        } finally {
            plain.fill(0)
            buffer.array().fill(0)
        }
    }

    override fun unlock(stored: String): CharArray? = runCatching {
        val blob = Base64.getDecoder().decode(stored)
        val n = blob[0].toInt()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(create = false)!!, GCMParameterSpec(128, blob, 1, n))
        cipher.updateAAD(AAD)
        val plain = cipher.doFinal(blob, 1 + n, blob.size - 1 - n)
        val chars = Charsets.UTF_8.decode(ByteBuffer.wrap(plain))
        plain.fill(0)
        CharArray(chars.remaining()).also { chars.get(it); chars.array().fill('\u0000') }
    }.getOrNull()

    override fun forget() {
        runCatching { KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(ALIAS) }
    }

    private fun key(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "mnyboxd_auto_backup_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        val AAD = "mnyboxd-auto-backup-v1".toByteArray()
    }
}
