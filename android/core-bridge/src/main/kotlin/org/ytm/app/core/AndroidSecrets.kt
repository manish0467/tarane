package org.ytm.app.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Log
import uniffi.ytm_ffi.SecretStore
import uniffi.ytm_ffi.YtmException
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class AndroidSecrets(
    context: Context,
    profileId: String = DEFAULT_PROFILE_ID,
) : SecretStore {
    private val root = AccountProfileStore.credentialsDir(context, profileId)

    @Synchronized
    override fun get(name: String): ByteArray? = try {
        val encrypted = file(name).readFully()
        check(encrypted.size >= IV_LENGTH + TAG_LENGTH / 8)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_LENGTH, encrypted, 0, IV_LENGTH))
        cipher.updateAAD(name.encodeToByteArray())
        cipher.doFinal(encrypted, IV_LENGTH, encrypted.size - IV_LENGTH)
    } catch (_: FileNotFoundException) {
        null
    } catch (_: Exception) {
        Log.w("YtmApp", "Could not read saved credentials")
        null
    }

    @Synchronized
    override fun set(name: String, secret: ByteArray) {
        try {
            check(root.isDirectory || root.mkdirs())
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(name.encodeToByteArray())
            check(cipher.iv.size == IV_LENGTH)
            val encrypted = cipher.iv + cipher.doFinal(secret)
            val file = file(name)
            val stream = file.startWrite()
            try {
                stream.write(encrypted)
                file.finishWrite(stream)
            } catch (error: Exception) {
                file.failWrite(stream)
                throw error
            }
        } catch (_: Exception) {
            throw YtmException.Storage()
        }
    }

    @Synchronized
    override fun delete(name: String) {
        file(name).delete()
    }

    private fun file(name: String): AtomicFile {
        val filename = MessageDigest.getInstance("SHA-256").digest(name.encodeToByteArray()).toHexString()
        return AtomicFile(File(root, filename))
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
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
        const val ALIAS = "org.ytm.app.credentials.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
        const val TAG_LENGTH = 128
    }
}
