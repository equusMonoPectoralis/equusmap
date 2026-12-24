package io.github.equusmap.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import android.util.Log
import io.github.equusmap.net.AppJson
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException

/** Keeps [AppData] in one private file, written atomically. */
class AppStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "data.json"))
    private val unreadable = File(context.filesDir, "data.json.unreadable")
    private val state = MutableStateFlow(read())
    val data: StateFlow<AppData> = state.asStateFlow()

    private fun read(): AppData = try {
        AppJson.decodeFromString(file.readFully().decodeToString())
    } catch (_: FileNotFoundException) {
        AppData()
    } catch (_: SerializationException) {
        // Never seen, but it holds the saved places: kept aside instead of being replaced.
        file.baseFile.copyTo(unreadable, overwrite = true)
        AppData()
    }

    fun erase() {
        unreadable.delete()
        update { AppData() }
    }

    /** When the storage is full, the change is kept in memory and written with the next one. */
    @Synchronized
    fun update(change: (AppData) -> AppData) {
        val next = change(state.value)
        if (next == state.value) return
        state.value = next
        var out: FileOutputStream? = null
        try {
            out = file.startWrite()
            out.write(AppJson.encodeToString(AppData.serializer(), next).encodeToByteArray())
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            Log.w("equusMap", "The data could not be written", e)
        }
    }
}

/** Encrypts small secrets with a hardware-backed key when the phone has one. */
object SecretBox {
    private const val ALIAS = "equusmap-token"
    private const val STORE = "AndroidKeyStore"
    private const val IV_BYTES = 12

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply { init(spec) }.generateKey()
    }

    fun seal(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.encodeToByteArray()), Base64.NO_WRAP)
    }

    /** Null when the key is gone, for example after restoring the app on another phone. */
    fun open(sealed: String): String? = try {
        val bytes = Base64.decode(sealed, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
