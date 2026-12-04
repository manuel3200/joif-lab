package com.joif.lab.storage

import android.content.Context
import com.joif.lab.config.ProfileJsonCodec
import com.joif.lab.model.LabProfile
import com.joif.lab.model.LabProtocol
import com.joif.lab.model.LabTransport
import com.joif.lab.model.MuxProtocol
import org.json.JSONArray

class ProfileRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadProfiles(): List<LabProfile> {
        val raw = prefs.getString(KEY_PROFILES, null) ?: return defaultLabProfiles()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optString(i)
                    if (item.isNotBlank()) {
                        add(ProfileJsonCodec.importFromJson(item))
                    }
                }
            }.ifEmpty { defaultLabProfiles() }
        }.getOrElse { defaultLabProfiles() }
    }

    fun saveProfiles(profiles: List<LabProfile>) {
        val arr = JSONArray().apply {
            profiles.forEach { put(ProfileJsonCodec.exportProfileJson(it)) }
        }
        prefs.edit().putString(KEY_PROFILES, arr.toString()).apply()
    }

    fun loadActiveProfileId(): String? = prefs.getString(KEY_ACTIVE_ID, null)

    fun saveActiveProfileId(id: String) {
        prefs.edit().putString(KEY_ACTIVE_ID, id).apply()
    }

    companion object {
        private const val PREFS_NAME = "joif_lab_profiles"
        private const val KEY_PROFILES = "profiles_json"
        private const val KEY_ACTIVE_ID = "active_profile_id"

        fun defaultLabProfiles(): List<LabProfile> = listOf(
            LabProfile(
                id = "preset-vmess-httpupgrade",
                name = "VMess AEAD + HTTPUpgrade :80",
                protocol = LabProtocol.VMESS,
                server = "lab.example.invalid",
                serverPort = 80,
                uuid = "11111111-1111-4111-8111-111111111111",
                transport = LabTransport.HTTPUPGRADE,
                wsPath = "/lab",
                multiplexEnabled = true,
                muxProtocol = MuxProtocol.SMUX
            ),
            LabProfile(
                id = "preset-vless-ws",
                name = "VLESS + WS RFC6455 + Mux",
                protocol = LabProtocol.VLESS,
                server = "lab.example.invalid",
                serverPort = 80,
                uuid = "11111111-1111-4111-8111-111111111111",
                vlessPacketEncoding = "xudp",
                transport = LabTransport.WS,
                wsPath = "/lab",
                multiplexEnabled = true,
                muxProtocol = MuxProtocol.SMUX
            ),
            LabProfile(
                id = "preset-trojan-tls",
                name = "Trojan + TLS :443",
                protocol = LabProtocol.TROJAN,
                server = "lab.example.invalid",
                serverPort = 443,
                password = "CHANGE_ME",
                transport = LabTransport.TLS,
                tlsEnabled = true,
                multiplexEnabled = false
            )
        )
    }
}
