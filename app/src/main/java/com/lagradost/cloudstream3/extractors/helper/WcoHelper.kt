package com.lagradost.cloudstream3.extractors.helper

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.app
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

class WcoHelper {
    companion object {
        private const val BACKUP_KEY_DATA = "github_keys_backup"

        @Serializable
        data class ExternalKeys(
            @JsonProperty("wco_key") @SerialName("wco_key") val wcoKey: String? = null,
            @JsonProperty("wco_cipher_key") @SerialName("wco_cipher_key") val wcocipher: String? = null,
        )

        @Serializable
        data class NewExternalKeys(
            @JsonProperty("cipherKey") @SerialName("cipherKey") val cipherkey: String? = null,
            @JsonProperty("encryptKey") @SerialName("encryptKey") val encryptKey: String? = null,
            @JsonProperty("mainKey") @SerialName("mainKey") val mainKey: String? = null,
        )

        private var keys: ExternalKeys? = null
        private var newKeys: NewExternalKeys? = null
        // (Phase 1 native Home) Renamed from getKeys()/getNewKeys():
        // kotlinc 1.9.24's JVM-declaration check (active once the Compose
        // compiler plugin is enabled) falsely reports a
        // CONFLICTING_JVM_DECLARATIONS clash between the private `keys` /
        // `newKeys` properties' getters (getKeys()/getNewKeys()) and these
        // private suspend funs of the same name — the check does not account
        // for the suspend functions' implicit Continuation parameter, so it
        // sees two getKeys() with no params. The compiler then crashes
        // while rendering that diagnostic (IrBasedFieldDescriptor.
        // getContextReceiverParameters: NotImplementedError), hiding the
        // pair. K1 baseline builds never flagged it. Renaming these two
        // PRIVATE funs (no ABI change: they are private to this companion
        // object) is the minimal fix; the properties and behaviour are
        // untouched.
        private suspend fun loadKeys() {
            keys = keys
                ?: app.get("https://raw.githubusercontent.com/reduplicated/Cloudstream/master/docs/keys.json")
                    .parsedSafe<ExternalKeys>()
        }

        suspend fun getWcoKey(): ExternalKeys? {
            loadKeys()
            return keys
        }

        private suspend fun loadNewKeys() {
            newKeys = newKeys
                ?: app.get("https://raw.githubusercontent.com/chekaslowakiya/BruhFlow/main/keys.json")
                    .parsedSafe<NewExternalKeys>()
        }

        suspend fun getNewWcoKey(): NewExternalKeys? {
            loadNewKeys()
            return newKeys
        }
    }
}
