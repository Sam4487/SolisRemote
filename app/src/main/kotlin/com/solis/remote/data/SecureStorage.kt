package com.solis.remote.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.solis.remote.core.BlobStore
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * AES-256-GCM key generated inside the Android Keystore. The key material never leaves the
 * Keystore; it encrypts the pairing identity and the paired-device list on disk.
 */
object KeystoreKey {
    private const val ALIAS = "solis_remote_credentials_v1"
    @Volatile private var cached: SecretKey? = null

    @Synchronized
    fun get(): SecretKey {
        cached?.let { return it }
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(ALIAS, null) as? SecretKey
        val key = existing ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            generateKey()
        }
        cached = key
        return key
    }
}

/** App-private files in no_backup/, written atomically. */
class FileBlobStore(context: Context) : BlobStore {
    private val dir = File(context.noBackupFilesDir, "secure").apply { mkdirs() }

    override fun read(name: String): ByteArray? = File(dir, name).takeIf { it.isFile }?.readBytes()

    override fun write(name: String, data: ByteArray) {
        val tmp = File(dir, "$name.tmp")
        tmp.writeBytes(data)
        if (!tmp.renameTo(File(dir, name))) {
            File(dir, name).writeBytes(data)
            tmp.delete()
        }
    }

    override fun delete(name: String) {
        File(dir, name).delete()
    }
}
