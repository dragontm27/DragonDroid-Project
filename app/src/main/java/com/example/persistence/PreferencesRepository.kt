package com.example.persistence

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.design_system.ThemePreference
import com.example.security.SecretCipher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dragonDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "dragondroid_settings"
)

enum class AiProviderType(val displayName: String, val defaultEndpoint: String, val defaultModel: String) {
    OPENAI("OpenAI / Compatible", "https://api.openai.com/v1/chat/completions", "gpt-4o-mini"),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-2.5-flash"),
    CLAUDE("Anthropic Claude", "https://api.anthropic.com/v1/messages", "claude-3-5-sonnet-latest"),
    OLLAMA("Local / LAN Ollama", "http://192.168.1.100:11434/api/chat", "qwen2.5-coder:7b")
}

enum class AiPermissionLevel(val displayName: String, val description: String) {
    ANALYSIS_ONLY("Analysis Only", "Read metadata, logs, and reports without proposing binary writes."),
    ASSISTED_MODIFICATIONS("Assisted Modifications", "Generate traceable patch proposals requiring explicit user confirmation."),
    AUTOMATIC_VALIDATED_MODIFICATIONS("Automatic Validated Modifications", "Apply only deterministically verified patches inside isolated VM files.")
}

data class AiPreferences(
    val provider: AiProviderType = AiProviderType.OPENAI,
    val endpoint: String = AiProviderType.OPENAI.defaultEndpoint,
    val encryptedApiKey: String = "",
    val modelId: String = AiProviderType.OPENAI.defaultModel,
    val temperature: Float = 0.2f,
    val maxTokens: Int = 1024,
    val timeoutSeconds: Int = 30,
    val privacyConsentGranted: Boolean = false,
    val permissionLevel: AiPermissionLevel = AiPermissionLevel.ANALYSIS_ONLY
)

data class AppSettings(
    val themePreference: ThemePreference = ThemePreference.DARK,
    val selectedVariantId: String = "sm_g930f_herolte",
    val selectedVmId: String = "vm_s7_herolte_primary",
    val aiPreferences: AiPreferences = AiPreferences()
)

class PreferencesRepository(
    private val context: Context,
    private val secretCipher: SecretCipher
) {
    private object Keys {
        val THEME = stringPreferencesKey("theme_preference")
        val SELECTED_VARIANT = stringPreferencesKey("selected_variant_id")
        val SELECTED_VM = stringPreferencesKey("selected_vm_id")
        val AI_PROVIDER = stringPreferencesKey("ai_provider")
        val AI_ENDPOINT = stringPreferencesKey("ai_endpoint")
        val AI_ENCRYPTED_KEY = stringPreferencesKey("ai_encrypted_key")
        val AI_MODEL = stringPreferencesKey("ai_model")
        val AI_TEMP = floatPreferencesKey("ai_temp")
        val AI_MAX_TOKENS = intPreferencesKey("ai_max_tokens")
        val AI_TIMEOUT_SEC = intPreferencesKey("ai_timeout_sec")
        val AI_CONSENT = booleanPreferencesKey("ai_consent")
        val AI_PERMISSION = stringPreferencesKey("ai_permission")
    }

    val settingsFlow: Flow<AppSettings> = context.dragonDataStore.data.map { prefs ->
        val theme = runCatching {
            ThemePreference.valueOf(prefs[Keys.THEME] ?: ThemePreference.DARK.name)
        }.getOrDefault(ThemePreference.DARK)

        val provider = runCatching {
            AiProviderType.valueOf(prefs[Keys.AI_PROVIDER] ?: AiProviderType.OPENAI.name)
        }.getOrDefault(AiProviderType.OPENAI)

        val permission = runCatching {
            AiPermissionLevel.valueOf(prefs[Keys.AI_PERMISSION] ?: AiPermissionLevel.ANALYSIS_ONLY.name)
        }.getOrDefault(AiPermissionLevel.ANALYSIS_ONLY)

        AppSettings(
            themePreference = theme,
            selectedVariantId = prefs[Keys.SELECTED_VARIANT] ?: "sm_g930f_herolte",
            selectedVmId = prefs[Keys.SELECTED_VM] ?: "vm_s7_herolte_primary",
            aiPreferences = AiPreferences(
                provider = provider,
                endpoint = prefs[Keys.AI_ENDPOINT] ?: provider.defaultEndpoint,
                encryptedApiKey = prefs[Keys.AI_ENCRYPTED_KEY] ?: "",
                modelId = prefs[Keys.AI_MODEL] ?: provider.defaultModel,
                temperature = prefs[Keys.AI_TEMP] ?: 0.2f,
                maxTokens = prefs[Keys.AI_MAX_TOKENS] ?: 1024,
                timeoutSeconds = prefs[Keys.AI_TIMEOUT_SEC] ?: 30,
                privacyConsentGranted = prefs[Keys.AI_CONSENT] ?: false,
                permissionLevel = permission
            )
        )
    }

    suspend fun setTheme(theme: ThemePreference) {
        context.dragonDataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun setSelectedVariant(variantId: String) {
        context.dragonDataStore.edit { it[Keys.SELECTED_VARIANT] = variantId }
    }

    suspend fun setSelectedVm(vmId: String) {
        context.dragonDataStore.edit { it[Keys.SELECTED_VM] = vmId }
    }

    suspend fun saveAiConfig(
        provider: AiProviderType,
        endpoint: String,
        plainApiKey: String?,
        modelId: String,
        temperature: Float,
        maxTokens: Int,
        timeoutSeconds: Int,
        consentGranted: Boolean,
        permissionLevel: AiPermissionLevel
    ) {
        val encrypted = if (plainApiKey != null) {
            if (plainApiKey.isBlank()) "" else secretCipher.encrypt(plainApiKey.trim())
        } else {
            null
        }
        context.dragonDataStore.edit { prefs ->
            prefs[Keys.AI_PROVIDER] = provider.name
            prefs[Keys.AI_ENDPOINT] = endpoint.trim()
            if (encrypted != null) {
                prefs[Keys.AI_ENCRYPTED_KEY] = encrypted
            }
            prefs[Keys.AI_MODEL] = modelId.trim()
            prefs[Keys.AI_TEMP] = temperature.coerceIn(0f, 2f)
            prefs[Keys.AI_MAX_TOKENS] = maxTokens.coerceIn(64, 16384)
            prefs[Keys.AI_TIMEOUT_SEC] = timeoutSeconds.coerceIn(5, 180)
            prefs[Keys.AI_CONSENT] = consentGranted
            prefs[Keys.AI_PERMISSION] = permissionLevel.name
        }
    }

    fun decryptApiKey(encrypted: String): String {
        if (encrypted.isBlank()) return ""
        return runCatching { secretCipher.decrypt(encrypted) }.getOrDefault("")
    }
}
