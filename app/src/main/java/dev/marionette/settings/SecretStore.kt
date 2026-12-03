package dev.marionette.settings

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object SecretStore {
    private const val KEY_ALIAS = "marionette.secrets"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private val opened = ConcurrentHashMap<String, String>()
    private val unreadable = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var cachedKey: SecretKey? = null

    fun seal(plain: String, previous: String?): String = when {
        plain.isEmpty() && unreadable(previous) -> previous!!
        plain.isNotEmpty() && !previous.isNullOrEmpty() && decrypt(previous) == plain -> previous
        else -> encrypt(plain)
    }

    fun unreadable(sealed: String?): Boolean = !sealed.isNullOrEmpty() && sealed in unreadable

    fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.iv + cipher.doFinal(plain.toByteArray())
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    fun decrypt(sealed: String): String {
        if (sealed.isEmpty()) return ""
        opened[sealed]?.let { return it }
        return runCatching {
            val bytes = Base64.decode(sealed, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            String(cipher.doFinal(bytes, 12, bytes.size - 12))
        }.onSuccess {
            opened[sealed] = it
            unreadable.remove(sealed)
        }.onFailure { unreadable.add(sealed) }.getOrDefault("")
    }

    private fun key(): SecretKey = cachedKey ?: loadKey().also { cachedKey = it }

    private fun loadKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }
}
