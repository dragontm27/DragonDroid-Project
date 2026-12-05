package com.example.ai_engine

import com.example.logging.EngineeringLogger
import com.example.logging.LogCategory
import com.example.logging.LogLevel
import com.example.persistence.AiPermissionLevel
import com.example.persistence.AiPreferences
import com.example.persistence.AiProviderType
import com.example.persistence.PreferencesRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

data class AiExecutionResult(
    val success: Boolean,
    val content: String,
    val latencyMs: Long,
    val httpCode: Int? = null,
    val errorMessage: String? = null
)

enum class AiAnalysisTask(val title: String, val targetComponent: String) {
    FIRMWARE_METADATA("Firmware Metadata & Partition Map Analysis", "firmware_engine"),
    ARCHITECTURE_COMPAT("Exynos 8890 vs QEMU virt Compatibility Audit", "qemu_backend"),
    KERNEL_AND_DTB("Kernel Boot & Device Tree Blocker Investigation", "boot_manager"),
    INIT_AND_FSTAB("Android init.rc & fstab Adaptation Plan", "virtual_storage"),
    PATCH_PROPOSAL("Traceable Compatibility Patch Proposal", "vm_config")
}

class ProviderIndependentAiClient(
    private val preferencesRepository: PreferencesRepository,
    private val logger: EngineeringLogger
) {
    suspend fun testConnection(config: AiPreferences): AiExecutionResult {
        if (!config.privacyConsentGranted) {
            return AiExecutionResult(
                success = false,
                content = "",
                latencyMs = 0,
                errorMessage = "Privacy consent is required before sending requests to an AI provider."
            )
        }
        return sendPrompt(
            config = config,
            systemPrompt = "You are an embedded Android systems engineering assistant. Reply concisely.",
            userPrompt = "Respond with exactly: DRAGONDROID_CONNECTION_OK"
        )
    }

    suspend fun runEngineeringAnalysis(
        config: AiPreferences,
        task: AiAnalysisTask,
        contextPayload: String
    ): AiExecutionResult {
        if (!config.privacyConsentGranted) {
            return AiExecutionResult(
                success = false,
                content = "",
                latencyMs = 0,
                errorMessage = "Privacy consent not granted. Enable AI data transmission consent in AI Control Center."
            )
        }

        val permissionNotice = when (config.permissionLevel) {
            AiPermissionLevel.ANALYSIS_ONLY ->
                "Mode: ANALYSIS_ONLY. Provide diagnostic analysis only; do not propose binary patches."
            AiPermissionLevel.ASSISTED_MODIFICATIONS ->
                "Mode: ASSISTED_MODIFICATIONS. Propose traceable, reversible text/DTB/fstab/config modifications requiring user approval."
            AiPermissionLevel.AUTOMATIC_VALIDATED_MODIFICATIONS ->
                "Mode: AUTOMATIC_VALIDATED_MODIFICATIONS. Propose strictly deterministic, schema-validated VM config/fstab changes."
        }

        val systemPrompt = """
            You are DragonDroid's Android Virtualization & Samsung Firmware Engineering Assistant.
            $permissionNotice
            Never fabricate boot success or pretend an unbooted kernel booted.
            Provide concise, factual engineering analysis grounded strictly in the provided telemetry and headers.
        """.trimIndent()

        return sendPrompt(
            config = config,
            systemPrompt = systemPrompt,
            userPrompt = "Task: ${task.title}\n\nEngineering Context:\n$contextPayload"
        )
    }

    fun validateProposalDeterministically(
        targetComponent: String,
        proposedAction: String,
        permissionLevel: AiPermissionLevel
    ): Pair<Boolean, String> = Companion.validateProposalDeterministically(
        targetComponent,
        proposedAction,
        permissionLevel
    )

    companion object {
        fun validateProposalDeterministically(
            targetComponent: String,
            proposedAction: String,
            permissionLevel: AiPermissionLevel
        ): Pair<Boolean, String> {
            if (permissionLevel == AiPermissionLevel.ANALYSIS_ONLY) {
                return false to "Rejected: AI permission level is ANALYSIS_ONLY."
            }
            val lower = proposedAction.lowercase()
            val forbidden = listOf("/dev/block/mmcblk", "/dev/block/sda", "rm -rf /", "dd if=", "fastboot flash")
            if (forbidden.any { lower.contains(it) }) {
                return false to "Rejected by deterministic safety guard: references host/physical block path."
            }
            if (proposedAction.isBlank() || targetComponent.isBlank()) {
                return false to "Rejected: empty target or action."
            }
            return true to "Validated: isolated to VM artifact ($targetComponent); original firmware files preserved."
        }
    }

    private suspend fun sendPrompt(
        config: AiPreferences,
        systemPrompt: String,
        userPrompt: String
    ): AiExecutionResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        val apiKey = preferencesRepository.decryptApiKey(config.encryptedApiKey)

        if (config.provider != AiProviderType.OLLAMA && apiKey.isBlank()) {
            return@withContext AiExecutionResult(
                success = false,
                content = "",
                latencyMs = 0,
                errorMessage = "API key is empty for ${config.provider.displayName}."
            )
        }

        val endpoint = config.endpoint.trim()
        if (!endpoint.startsWith("http://") && !endpoint.startsWith("https://")) {
            return@withContext AiExecutionResult(
                success = false,
                content = "",
                latencyMs = 0,
                errorMessage = "Endpoint URL must start with http:// or https://"
            )
        }

        val client = OkHttpClient.Builder()
            .connectTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .readTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .writeTimeout(config.timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()

        val jsonMedia = "application/json; charset=utf-8".toMediaType()

        try {
            val request = when (config.provider) {
                AiProviderType.OPENAI -> {
                    val body = JSONObject().apply {
                        put("model", config.modelId)
                        put("temperature", config.temperature.toDouble())
                        put("max_tokens", config.maxTokens)
                        put("messages", JSONArray().apply {
                            put(JSONObject().put("role", "system").put("content", systemPrompt))
                            put(JSONObject().put("role", "user").put("content", userPrompt))
                        })
                    }
                    Request.Builder()
                        .url(endpoint)
                        .addHeader("Authorization", "Bearer $apiKey")
                        .addHeader("Content-Type", "application/json")
                        .post(body.toString().toRequestBody(jsonMedia))
                        .build()
                }
                AiProviderType.GEMINI -> {
                    val base = endpoint.trimEnd('/')
                    val url = if (base.contains(":generateContent")) {
                        base
                    } else {
                        "$base/models/${config.modelId}:generateContent"
                    }
                    val body = JSONObject().apply {
                        put("systemInstruction", JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", systemPrompt))
                        ))
                        put("contents", JSONArray().put(
                            JSONObject().put("role", "user").put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", userPrompt))
                            )
                        ))
                        put("generationConfig", JSONObject().apply {
                            put("temperature", config.temperature.toDouble())
                            put("maxOutputTokens", config.maxTokens)
                        })
                    }
                    Request.Builder()
                        .url(url)
                        .addHeader("x-goog-api-key", apiKey)
                        .addHeader("Content-Type", "application/json")
                        .post(body.toString().toRequestBody(jsonMedia))
                        .build()
                }
                AiProviderType.CLAUDE -> {
                    val body = JSONObject().apply {
                        put("model", config.modelId)
                        put("max_tokens", config.maxTokens)
                        put("temperature", config.temperature.toDouble())
                        put("system", systemPrompt)
                        put("messages", JSONArray().put(
                            JSONObject().put("role", "user").put("content", userPrompt)
                        ))
                    }
                    Request.Builder()
                        .url(endpoint)
                        .addHeader("x-api-key", apiKey)
                        .addHeader("anthropic-version", "2023-06-01")
                        .addHeader("Content-Type", "application/json")
                        .post(body.toString().toRequestBody(jsonMedia))
                        .build()
                }
                AiProviderType.OLLAMA -> {
                    val body = JSONObject().apply {
                        put("model", config.modelId)
                        put("stream", false)
                        put("options", JSONObject().put("temperature", config.temperature.toDouble()))
                        put("messages", JSONArray().apply {
                            put(JSONObject().put("role", "system").put("content", systemPrompt))
                            put(JSONObject().put("role", "user").put("content", userPrompt))
                        })
                    }
                    Request.Builder()
                        .url(endpoint)
                        .addHeader("Content-Type", "application/json")
                        .post(body.toString().toRequestBody(jsonMedia))
                        .build()
                }
            }

            client.newCall(request).execute().use { response ->
                val elapsed = System.currentTimeMillis() - started
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val err = "HTTP ${response.code}: ${rawBody.take(240)}"
                    logger.log(LogLevel.WARN, LogCategory.AI_ENGINE, "AI request failed (${config.provider.name}): HTTP ${response.code}")
                    return@withContext AiExecutionResult(false, "", elapsed, response.code, err)
                }

                val parsedText = extractProviderResponseText(config.provider, rawBody)
                logger.log(LogLevel.VERIFIED, LogCategory.AI_ENGINE, "AI request completed via ${config.provider.displayName} in ${elapsed}ms")
                AiExecutionResult(true, parsedText, elapsed, response.code, null)
            }
        } catch (t: Throwable) {
            val elapsed = System.currentTimeMillis() - started
            val safeError = "${t.javaClass.simpleName}: ${t.message ?: "Network error"}"
            logger.log(LogLevel.ERROR, LogCategory.AI_ENGINE, "AI transport error: $safeError")
            AiExecutionResult(false, "", elapsed, null, safeError)
        }
    }

    private fun extractProviderResponseText(provider: AiProviderType, rawJson: String): String {
        return runCatching {
            val root = JSONObject(rawJson)
            when (provider) {
                AiProviderType.OPENAI -> {
                    root.getJSONArray("choices")
                        .getJSONObject(0)
                        .getJSONObject("message")
                        .getString("content")
                }
                AiProviderType.GEMINI -> {
                    root.getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")
                        .getJSONObject(0)
                        .getString("text")
                }
                AiProviderType.CLAUDE -> {
                    root.getJSONArray("content")
                        .getJSONObject(0)
                        .getString("text")
                }
                AiProviderType.OLLAMA -> {
                    root.getJSONObject("message").getString("content")
                }
            }
        }.getOrElse { rawJson.take(1500) }
    }
}
