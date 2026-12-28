package com.houseconsole.app.assistant

import com.houseconsole.app.ai.AiHouseAnswer
import com.houseconsole.app.ai.OnDeviceGemmaManager
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.ui.IntercomPlaybackEngine
import com.houseconsole.core.ha.CoreVoiceAndProviderPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Observable routing telemetry showing First Choice vs Last Active engine (no silent masking). */
data class ProviderWaterfallTelemetry(
    val aiFirstChoice: String? = null,
    val aiLastActive: String? = null,
    val aiFallbackUsed: Boolean = false,
    val aiLastError: String? = null,
    val ttsFirstChoice: String? = null,
    val ttsLastActive: String? = null,
    val ttsFallbackUsed: Boolean = false,
    val ttsLastError: String? = null,
)

data class AiRouteResult(
    val answer: AiHouseAnswer,
    val usedProvider: String,
    val firstChoiceProvider: String?,
    val fallbackUsed: Boolean,
)

/**
 * Coordinates Auto priority waterfall + Manual strict selection across AI engines
 * (On-Device Gemma vs Home Assistant Assist) and TTS outputs (HA Speakers vs Device TTS).
 */
object ProviderWaterfallRouter {
    private val _telemetry = MutableStateFlow(ProviderWaterfallTelemetry())
    val telemetry: StateFlow<ProviderWaterfallTelemetry> = _telemetry.asStateFlow()

    fun eligibleAiProviders(
        gemma: OnDeviceGemmaManager?,
        haOnline: Boolean,
        opsUnlocked: Boolean,
    ): Set<String> = buildSet {
        if (opsUnlocked && gemma != null && gemma.settings.value.enabled && gemma.activeModelFile() != null) {
            add(CoreVoiceAndProviderPolicy.AI_LOCAL_GEMMA)
        }
        if (opsUnlocked && haOnline) {
            add(CoreVoiceAndProviderPolicy.AI_HA_ASSIST)
        }
    }

    fun eligibleTtsProviders(
        haOnline: Boolean,
        opsUnlocked: Boolean,
        config: AppConfig,
        entities: Map<String, Entity>,
        hasDeviceTts: Boolean,
    ): Set<String> = buildSet {
        if (opsUnlocked && haOnline && EntityResolver.intercomSpeakers(config, entities).isNotEmpty()) {
            add(CoreVoiceAndProviderPolicy.TTS_HA_SPEAKERS)
        }
        if (hasDeviceTts) {
            add(CoreVoiceAndProviderPolicy.TTS_DEVICE_LOCAL)
        }
    }

    suspend fun askHouseWithWaterfall(
        query: String,
        voiceCfg: VoiceSatelliteConfig,
        ha: HaSocket,
        gemma: OnDeviceGemmaManager?,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        config: AppConfig,
        opsUnlocked: Boolean,
    ): Result<AiRouteResult> {
        val eligible = eligibleAiProviders(
            gemma = gemma,
            haOnline = ha.link.value == HaSocket.Link.Online,
            opsUnlocked = opsUnlocked,
        )
        val plan = CoreVoiceAndProviderPolicy.planProviderWaterfall(
            routingMode = voiceCfg.aiRoutingMode,
            priorityOrder = voiceCfg.aiProviderOrder,
            eligibleProviders = eligible,
            defaultOrder = CoreVoiceAndProviderPolicy.DEFAULT_AI_ORDER,
        )
        if (plan.candidates.isEmpty()) {
            val missingName = plan.firstChoice?.let(CoreVoiceAndProviderPolicy::providerDisplayName) ?: "AI/Assist"
            val msg = if (plan.isAutoMode) {
                "No eligible assistant engine available (check HA connection or enable On-Device Gemma)"
            } else {
                "$missingName is selected in Manual mode and is currently unavailable"
            }
            _telemetry.value = _telemetry.value.copy(aiFirstChoice = plan.firstChoice, aiLastError = msg)
            return Result.failure(IllegalStateException(msg))
        }

        var lastErr: Throwable? = null
        for ((idx, providerId) in plan.candidates.withIndex()) {
            val res = when (providerId) {
                CoreVoiceAndProviderPolicy.AI_LOCAL_GEMMA -> {
                    gemma?.askHouseWithAi(query, entities, areas, areaOf, config)
                        ?: Result.failure(IllegalStateException("Gemma unavailable"))
                }
                CoreVoiceAndProviderPolicy.AI_HA_ASSIST -> {
                    runCatching {
                        val r = ha.runAssist(query)
                        if (!r.success) error(r.speech.ifBlank { "Assist failed" })
                        AiHouseAnswer(answer = r.speech)
                    }
                }
                else -> Result.failure(IllegalStateException("Unknown AI provider: $providerId"))
            }
            res.onSuccess { ans ->
                val usedFallback = idx > 0
                _telemetry.value = _telemetry.value.copy(
                    aiFirstChoice = plan.firstChoice,
                    aiLastActive = providerId,
                    aiFallbackUsed = usedFallback,
                    aiLastError = null,
                )
                return Result.success(AiRouteResult(ans, providerId, plan.firstChoice, usedFallback))
            }.onFailure { err ->
                lastErr = err
            }
        }
        val errMsg = lastErr?.message?.take(120) ?: "Assistant failed"
        _telemetry.value = _telemetry.value.copy(aiFirstChoice = plan.firstChoice, aiLastError = errMsg)
        return Result.failure(lastErr ?: IllegalStateException(errMsg))
    }

    suspend fun speakReplyWithWaterfall(
        text: String,
        voiceCfg: VoiceSatelliteConfig,
        ha: HaSocket,
        entities: Map<String, Entity>,
        config: AppConfig,
        intercomPlayer: IntercomPlaybackEngine?,
        opsUnlocked: Boolean,
        quietSuppressed: Boolean,
        onDone: () -> Unit,
    ) {
        if (text.isBlank() || quietSuppressed) {
            onDone()
            return
        }
        val eligible = eligibleTtsProviders(
            haOnline = ha.link.value == HaSocket.Link.Online,
            opsUnlocked = opsUnlocked,
            config = config,
            entities = entities,
            hasDeviceTts = intercomPlayer != null,
        )
        val plan = CoreVoiceAndProviderPolicy.planProviderWaterfall(
            routingMode = voiceCfg.ttsRoutingMode,
            priorityOrder = voiceCfg.ttsProviderOrder,
            eligibleProviders = eligible,
            defaultOrder = CoreVoiceAndProviderPolicy.DEFAULT_TTS_ORDER,
        )
        for ((idx, ttsId) in plan.candidates.withIndex()) {
            when (ttsId) {
                CoreVoiceAndProviderPolicy.TTS_HA_SPEAKERS -> {
                    val speakers = EntityResolver.intercomSpeakers(config, entities).map { it.id }
                    val engineId = EntityResolver.primaryTtsEntity(entities)?.id
                    val ok = runCatching {
                        ha.speakTts(speakers, text, engineId)
                    }.isSuccess
                    if (ok) {
                        _telemetry.value = _telemetry.value.copy(
                            ttsFirstChoice = plan.firstChoice,
                            ttsLastActive = ttsId,
                            ttsFallbackUsed = idx > 0,
                            ttsLastError = null,
                        )
                        val estMs = (1_800L + text.length * 60L).coerceIn(2_000L, 10_000L)
                        delay(estMs)
                        onDone()
                        return
                    }
                }
                CoreVoiceAndProviderPolicy.TTS_DEVICE_LOCAL -> {
                    if (intercomPlayer != null) {
                        _telemetry.value = _telemetry.value.copy(
                            ttsFirstChoice = plan.firstChoice,
                            ttsLastActive = ttsId,
                            ttsFallbackUsed = idx > 0,
                            ttsLastError = null,
                        )
                        intercomPlayer.speakText(text, onDone = onDone)
                        return
                    }
                }
            }
        }
        onDone()
    }
}
