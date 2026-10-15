package com.vsulimov.resonance.data.credentials

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import com.vsulimov.resonance.core.crypto.KeystoreCryptoManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Repository responsible for securely storing and retrieving Subsonic server credentials.
 * Uses standard [SharedPreferences] for basic strings and [KeystoreCryptoManager] for the password.
 *
 * @param context The context used to obtain the application context for [SharedPreferences].
 * @property cryptoManager The manager handling AES/GCM/NoPadding encryption.
 */
class CredentialsRepository(context: Context, private val cryptoManager: KeystoreCryptoManager) {

    /** SharedPreferences keys and logging tag for credential persistence. */
    companion object {
        private const val TAG = "CredentialsRepository"
        private const val PREFS_NAME = "resonance_credentials"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_USERNAME = "username"
        private const val KEY_PASSWORD_ENCRYPTED = "password_encrypted_base64"
    }

    private val appContext: Context = context.applicationContext

    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val lock = Any()

    @Volatile
    private var cachedCredentials: SubsonicCredentials? = null

    @Volatile
    private var isLoaded: Boolean = false

    /**
     * Returns whether credentials have already been loaded from persistent storage into memory.
     */
    fun isLoaded(): Boolean = isLoaded

    /**
     * Preloads credentials from disk and Android KeyStore on [Dispatchers.IO] if not yet loaded.
     *
     * @return True if valid credentials are present, false otherwise.
     */
    suspend fun ensureLoaded(): Boolean = withContext(Dispatchers.IO) {
        ensureLoadedSync()
        cachedCredentials != null
    }

    /**
     * Checks if a user is currently configured/logged in.
     *
     * @return True if credentials exist, false otherwise.
     */
    fun hasCredentials(): Boolean {
        ensureLoadedSync()
        return cachedCredentials != null
    }

    /**
     * Retrieves the current credentials synchronously from memory (loading from storage if needed).
     *
     * @return The current [SubsonicCredentials] or null if not logged in.
     */
    fun getCredentials(): SubsonicCredentials? {
        ensureLoadedSync()
        return cachedCredentials
    }

    /**
     * Validates, encrypts the password, and commits all credentials to persistent storage on [Dispatchers.IO].
     *
     * @param credentials The credentials to save.
     */
    suspend fun saveCredentials(credentials: SubsonicCredentials) {
        require(credentials.serverUrl.isNotBlank()) { "serverUrl must not be blank" }
        require(credentials.username.isNotBlank()) { "username must not be blank" }
        require(credentials.passwordPlain.isNotEmpty()) { "passwordPlain must not be empty" }

        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val encryptedPasswordBytes = cryptoManager.encrypt(credentials.passwordPlain)
                val base64EncryptedPassword = Base64.encodeToString(encryptedPasswordBytes, Base64.NO_WRAP)

                prefs.edit(commit = true) {
                    putString(KEY_SERVER_URL, credentials.serverUrl)
                    putString(KEY_USERNAME, credentials.username)
                    putString(KEY_PASSWORD_ENCRYPTED, base64EncryptedPassword)
                }

                cachedCredentials = credentials
                isLoaded = true
            }
        }
    }

    /**
     * Clears credentials from persistent storage and deletes the Android KeyStore key on [Dispatchers.IO].
     */
    suspend fun clearCredentials() {
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                prefs.edit(commit = true) { clear() }
                cryptoManager.deleteKey()
                cachedCredentials = null
                isLoaded = true
            }
        }
    }

    /**
     * Ensures credentials have been loaded from [SharedPreferences] under [lock].
     */
    private fun ensureLoadedSync() {
        if (isLoaded) return
        synchronized(lock) {
            if (!isLoaded) {
                cachedCredentials = loadCredentialsFromDisk()
                isLoaded = true
            }
        }
    }

    /**
     * Internal method to read and decrypt credentials from storage.
     * Must be called while holding [lock].
     *
     * @return The decrypted [SubsonicCredentials] or null if missing, incomplete, or decryption fails.
     */
    private fun loadCredentialsFromDisk(): SubsonicCredentials? = try {
        val serverUrl = prefs.getString(KEY_SERVER_URL, null)
        val username = prefs.getString(KEY_USERNAME, null)
        val encryptedPasswordBase64 = prefs.getString(KEY_PASSWORD_ENCRYPTED, null)

        val hasAnyStoredValue = serverUrl != null || username != null || encryptedPasswordBase64 != null
        if (serverUrl.isNullOrBlank() || username.isNullOrBlank() || encryptedPasswordBase64.isNullOrBlank()) {
            if (hasAnyStoredValue) {
                Log.w(TAG, "Incomplete stored credentials detected; clearing preferences")
                prefs.edit(commit = true) { clear() }
                cryptoManager.deleteKey()
            }
            null
        } else {
            val encryptedBytes = Base64.decode(encryptedPasswordBase64, Base64.NO_WRAP)
            val decryptedPassword = cryptoManager.decrypt(encryptedBytes)
            SubsonicCredentials(
                serverUrl = serverUrl,
                username = username,
                passwordPlain = decryptedPassword
            )
        }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        Log.w(TAG, "Failed to load credentials (${e::class.java.simpleName}); clearing stored credentials")
        prefs.edit(commit = true) { clear() }
        cryptoManager.deleteKey()
        null
    }
}
