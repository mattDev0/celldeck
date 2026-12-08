package dev.mattdev0.celldeck.platform

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.mattdev0.celldeck.domain.ProfilePersistence
import dev.mattdev0.celldeck.model.RouterProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.cellDeckStore: DataStore<Preferences> by preferencesDataStore(name = "celldeck_profiles")

/**
 * Saved routers, including their passwords, encrypted with an AES-GCM key that never leaves the
 * Android Keystore. Plain-text data written by v1.0.x is migrated on first load.
 */
class ProfileStore(
    private val context: Context,
) : ProfilePersistence {
    private val json = Json { ignoreUnknownKeys = true }
    private val keyEncrypted = stringPreferencesKey("profiles_enc")
    private val keyLegacyPlain = stringPreferencesKey("profiles_json")
    private val keyActiveId = stringPreferencesKey("active_profile_id")

    override suspend fun loadProfiles(): Pair<List<RouterProfile>, String?> = withContext(Dispatchers.IO) {
        val prefs = context.cellDeckStore.data.first()
        val activeId = prefs[keyActiveId]

        val legacy = prefs[keyLegacyPlain]
        if (!legacy.isNullOrBlank()) {
            val migrated = decode(legacy)
            saveProfiles(migrated, activeId)
            return@withContext migrated to activeId
        }

        val sealed = prefs[keyEncrypted] ?: return@withContext emptyList<RouterProfile>() to activeId
        val plain = try {
            ProfileCipher.decrypt(sealed)
        } catch (e: Exception) {
            // The key is gone (app data restored onto another device, or keystore reset).
            Log.w(TAG, "Saved routers could not be decrypted; starting fresh", e)
            null
        }
        (plain?.let(::decode) ?: emptyList()) to activeId
    }

    override suspend fun saveProfiles(profiles: List<RouterProfile>, activeId: String?) {
        val sealed = withContext(Dispatchers.IO) { ProfileCipher.encrypt(json.encodeToString(profiles)) }
        context.cellDeckStore.edit { prefs ->
            prefs[keyEncrypted] = sealed
            prefs.remove(keyLegacyPlain)
            if (activeId != null) {
                prefs[keyActiveId] = activeId
            } else {
                prefs.remove(keyActiveId)
            }
        }
    }

    private fun decode(raw: String): List<RouterProfile> =
        try {
            json.decodeFromString<List<RouterProfile>>(raw)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Saved routers were unreadable; starting fresh", e)
            emptyList()
        }

    private companion object {
        const val TAG = "CellDeckProfiles"
    }
}

private object ProfileCipher {
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "celldeck.profiles.v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128

    fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.iv + cipher.doFinal(plain.encodeToByteArray())
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    fun decrypt(encoded: String): String {
        val sealed = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES).decodeToString()
    }

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            .apply { init(spec) }
            .generateKey()
    }
}
