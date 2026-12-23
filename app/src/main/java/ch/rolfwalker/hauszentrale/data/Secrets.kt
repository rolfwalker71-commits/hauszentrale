package ch.rolfwalker.hauszentrale.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Token and passwords, AES/GCM with a key in the Android Keystore (same scheme as ProxmoxCC). */
object Secrets {
    const val PROXMOX_TOKEN = "proxmoxToken"
    const val SYNOLOGY_PASSWORD = "synologyPassword"
    const val FRITZ_PASSWORD = "fritzPassword"
    const val EUFY_PASSWORD = "eufyPassword"
    const val FLIGHT_TOKEN = "flightToken"
    const val TRAFFIC_TOKEN = "trafficToken"
    const val GUEST_WIFI = "guestWifiPassword"
    /** Device cookie `hk_device` of the hockey app, from a login with name and PIN (the PIN itself is not kept). */
    const val HOCKEY_DEVICE = "hockeyDevice"
    const val POSCHTE_TOKEN = "poschteToken"
    const val SCHICHTKLAR = "schichtklarLink"
    const val CARDDAV1_PASSWORD = "carddav1Password"
    const val CARDDAV2_PASSWORD = "carddav2Password"
    const val HA_TOKEN = "homeAssistantToken"
    const val PAPERLESS_TOKEN = "paperlessToken"
    /** Code for Paperless titles and documents, as "salt:PBKDF2 hash" (never the code itself). */
    const val PAPERLESS_PIN = "paperlessPin"
    /** Xiaomi lamps: JSON list with name, device id, address and token. */
    const val LAMPS = "lamps"

    private const val ALIAS = "ch.rolfwalker.hauszentrale.secrets"
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    fun set(id: String, value: String) {
        if (value.isEmpty()) { prefs.edit().remove(id).apply(); return }
        runCatching {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key())
            val out = c.iv + c.doFinal(value.toByteArray())
            prefs.edit().putString(id, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
        }
    }

    fun get(id: String): String? = runCatching {
        val raw = Base64.decode(prefs.getString(id, null) ?: return null, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
        String(c.doFinal(raw, 12, raw.size - 12))
    }.getOrNull()

    fun has(id: String) = prefs.contains(id)
}
