package com.vsulimov.resonance.core.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.UnrecoverableEntryException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException

/**
 * Handles symmetric encryption and decryption of sensitive strings (e.g., passwords)
 * using the Android KeyStore system.
 *
 * Uses AES/GCM/NoPadding which provides authenticated encryption.
 */
class KeystoreCryptoManager {

    /** Core constants for Keystore initialization and AES encryption specification. */
    companion object {
        private const val TAG = "KeystoreCryptoManager"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "resonance_credentials_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SIZE_BITS = 256
        private const val AUTH_TAG_LENGTH_BITS = 128
        private const val AUTH_TAG_LENGTH_BYTES = AUTH_TAG_LENGTH_BITS / Byte.SIZE_BITS
        private const val IV_LENGTH_BYTES = 12
    }

    /** Synchronization lock protecting all KeyStore key lifecycle and cipher operations. */
    private val lock = Any()

    /** Lazily loaded Android KeyStore instance to avoid KeyStore IPC during construction. */
    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply {
            load(null)
        }
    }

    /**
     * Encrypts a plain text string.
     *
     * @param plainText The string to encrypt.
     * @return A byte array containing the Initialization Vector (IV) followed by the cipher text.
     */
    fun encrypt(plainText: String): ByteArray = synchronized(lock) {
        val plainTextBytes = plainText.toByteArray(Charsets.UTF_8)
        try {
            val existingKey = getExistingKey()
            if (existingKey == null) {
                encryptWithKey(createKey(), plainTextBytes)
            } else {
                try {
                    encryptWithKey(existingKey, plainTextBytes)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (isRecoverableKeyFailure(e)) {
                        deleteKey()
                        encryptWithKey(createKey(), plainTextBytes)
                    } else {
                        throw e
                    }
                }
            }
        } finally {
            plainTextBytes.fill(0)
        }
    }

    /**
     * Decrypts a byte array previously encrypted by [encrypt].
     *
     * @param encryptedData A byte array containing the IV followed by the cipher text.
     * @return The decrypted plain text string.
     */
    fun decrypt(encryptedData: ByteArray): String = synchronized(lock) {
        require(encryptedData.size >= IV_LENGTH_BYTES + AUTH_TAG_LENGTH_BYTES) {
            "Encrypted data is too short to contain an IV and authentication tag"
        }

        val iv = encryptedData.copyOfRange(0, IV_LENGTH_BYTES)
        val cipherText = encryptedData.copyOfRange(IV_LENGTH_BYTES, encryptedData.size)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(AUTH_TAG_LENGTH_BITS, iv)

        try {
            val secretKey = getExistingKey()
                ?: throw KeyStoreException("Keystore key does not exist")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
            val plainTextBytes = cipher.doFinal(cipherText)
            try {
                String(plainTextBytes, Charsets.UTF_8)
            } finally {
                plainTextBytes.fill(0)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (e is AEADBadTagException || isRecoverableKeyFailure(e)) {
                deleteKey()
            }
            throw e
        }
    }

    /**
     * Deletes the existing key from the KeyStore if present, logging unexpected failures without sensitive data.
     */
    fun deleteKey() = synchronized(lock) {
        try {
            if (keyStore.containsAlias(ALIAS)) {
                keyStore.deleteEntry(ALIAS)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "Failed to delete keystore entry", e)
        }
    }

    /**
     * Encrypts [plainTextBytes] using a fresh [Cipher] instance initialized with [secretKey].
     */
    private fun encryptWithKey(secretKey: SecretKey, plainTextBytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = requireNotNull(cipher.iv) { "Cipher IV must not be null" }
        check(iv.size == IV_LENGTH_BYTES) { "Unexpected IV length: ${iv.size}" }
        val cipherText = cipher.doFinal(plainTextBytes)
        return iv + cipherText
    }

    /**
     * Retrieves an existing [SecretKey] from the Android KeyStore without generating a new one.
     *
     * @return The existing [SecretKey], or `null` if no entry exists for [ALIAS].
     */
    private fun getExistingKey(): SecretKey? {
        val existingKey = keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry
        return existingKey?.secretKey
    }

    /**
     * Returns whether [error] represents a corrupted or invalidated KeyStore key that can be recreated.
     * Covers [android.security.keystore.KeyPermanentlyInvalidatedException] (a subclass of
     * [InvalidKeyException]) and [java.security.UnrecoverableKeyException] (a subclass of
     * [UnrecoverableEntryException]).
     */
    private fun isRecoverableKeyFailure(error: Throwable): Boolean = error is InvalidKeyException ||
        error is UnrecoverableEntryException ||
        error is ProviderException

    /**
     * Generates and stores a new AES-256 key in the Android KeyStore.
     * The key is configured strictly for encryption and decryption using GCM block mode
     * without any padding. It requires randomized encryption to be true.
     *
     * @return The newly generated [SecretKey].
     */
    private fun createKey(): SecretKey {
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )

        val keyGenParameterSpec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setKeySize(KEY_SIZE_BITS)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build()

        keyGenerator.init(keyGenParameterSpec)
        return keyGenerator.generateKey()
    }
}
