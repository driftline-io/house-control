package com.houseconsole.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ai.GemmaModelCatalog
import com.houseconsole.app.ai.OnDeviceGemmaManager
import com.houseconsole.app.assistant.ProviderWaterfallRouter
import com.houseconsole.app.assistant.VoiceAckCue
import com.houseconsole.app.assistant.VoiceSatelliteConfig
import com.houseconsole.app.core.AppConfigStore
import com.houseconsole.core.ha.CoreVoiceAndProviderPolicy
import kotlinx.coroutines.launch

private val GEMMA_VIOLET = Color(0xFF7C3AED)
private val GEMMA_EMERALD = Color(0xFF119B67)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnDeviceAiSettingsCard(
    manager: OnDeviceGemmaManager,
    configStore: AppConfigStore? = null,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    val settings by manager.settings.collectAsStateWithLifecycle()
    val appConfigState = configStore?.config?.collectAsStateWithLifecycle()
    val voiceCfg = appConfigState?.value?.entities?.voiceSatellite ?: VoiceSatelliteConfig()
    val dlState by manager.downloadState.collectAsStateWithLifecycle()
    val engState by manager.engineState.collectAsStateWithLifecycle()
    val downloadedIds by manager.downloadedIds.collectAsStateWithLifecycle()
    val partialBytes by manager.partialBytes.collectAsStateWithLifecycle()
    val deviceRamGb = remember { manager.deviceRamGb() }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) manager.importLocalModel(uri)
    }

    WcCard(padding = 20.dp) {
        // Guided Voice & AI Preset (simple first, advanced Gemma controls below)
        if (configStore != null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.sunken)
                    .border(1.dp, t.border, RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("QUICK VOICE & AI PRESET", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.sp), color = t.inkMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        VoiceSatelliteConfig.PRESET_SIMPLE to "Simple (HA Assist)",
                        VoiceSatelliteConfig.PRESET_LOCAL to "Local (On-Device)",
                        VoiceSatelliteConfig.PRESET_CUSTOM to "Custom",
                    ).forEach { (presetId, label) ->
                        val active = voiceCfg.setupPreset == presetId
                        AiMiniPill(
                            label = label,
                            bg = if (active) t.accent else t.surface,
                            fg = if (active) Color.White else t.ink,
                        ) {
                            configStore.update { cur ->
                                cur.copy(entities = cur.entities.copy(voiceSatellite = cur.entities.voiceSatellite.copy(setupPreset = presetId)))
                            }
                            if (presetId == VoiceSatelliteConfig.PRESET_LOCAL && !settings.enabled) {
                                manager.updateSettings { it.copy(enabled = true) }
                            } else if (presetId == VoiceSatelliteConfig.PRESET_SIMPLE && settings.enabled) {
                                manager.updateSettings { it.copy(enabled = false) }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Wake-word confirmation beep", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                        Text(
                            "Soft chime when toggled or when local Assist starts listening",
                            style = WcType.bodySm.copy(fontSize = 11.sp),
                            color = t.inkMuted,
                        )
                    }
                    Switch(
                        checked = voiceCfg.ackBeepEnabled,
                        onCheckedChange = { on ->
                            configStore.update { cur ->
                                cur.copy(entities = cur.entities.copy(voiceSatellite = cur.entities.voiceSatellite.copy(ackBeepEnabled = on)))
                            }
                            if (on) VoiceAckCue.playAckBeep(true)
                        },
                    )
                }
                LenaVoiceAndFirewallSection(voiceCfg) { updater ->
                    configStore.update { cur ->
                        cur.copy(entities = cur.entities.copy(voiceSatellite = updater(cur.entities.voiceSatellite)))
                    }
                }
                val wfTelemetry by ProviderWaterfallRouter.telemetry.collectAsStateWithLifecycle()
                Text("AI & TTS WATERFALL · 8S FOLLOW-UP", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.9.sp), color = t.inkMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        CoreVoiceAndProviderPolicy.ROUTING_AUTO to "Auto Fallback",
                        CoreVoiceAndProviderPolicy.AI_LOCAL_GEMMA to "Local Gemma Only",
                        CoreVoiceAndProviderPolicy.AI_HA_ASSIST to "HA Assist Only",
                    ).forEach { (modeId, label) ->
                        val active = voiceCfg.aiRoutingMode == modeId
                        AiMiniPill(label, bg = if (active) t.accent else t.surface, fg = if (active) Color.White else t.ink) {
                            configStore.update { cur -> cur.copy(entities = cur.entities.copy(voiceSatellite = cur.entities.voiceSatellite.copy(aiRoutingMode = modeId))) }
                        }
                    }
                    val firstAi = voiceCfg.aiProviderOrder.firstOrNull() ?: CoreVoiceAndProviderPolicy.AI_LOCAL_GEMMA
                    AiMiniPill(
                        label = if (firstAi == CoreVoiceAndProviderPolicy.AI_LOCAL_GEMMA) "Priority: Gemma → HA" else "Priority: HA → Gemma",
                        bg = t.surface,
                        fg = t.accent2,
                    ) {
                        val nextOrder = if (firstAi == CoreVoiceAndProviderPolicy.AI_LOCAL_GEMMA) {
                            listOf(CoreVoiceAndProviderPolicy.AI_HA_ASSIST, CoreVoiceAndProviderPolicy.AI_LOCAL_GEMMA)
                        } else {
                            listOf(CoreVoiceAndProviderPolicy.AI_LOCAL_GEMMA, CoreVoiceAndProviderPolicy.AI_HA_ASSIST)
                        }
                        configStore.update { cur -> cur.copy(entities = cur.entities.copy(voiceSatellite = cur.entities.voiceSatellite.copy(aiProviderOrder = nextOrder))) }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Speak voice replies aloud", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                        Text("Routes HA Speakers → Device TTS fallback (quiet hours respected)", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                    }
                    Switch(
                        checked = voiceCfg.speakRepliesEnabled,
                        onCheckedChange = { on ->
                            configStore.update { cur -> cur.copy(entities = cur.entities.copy(voiceSatellite = cur.entities.voiceSatellite.copy(speakRepliesEnabled = on))) }
                        },
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "Follow-up Off", 5 to "5s", 8 to "8s window", 12 to "12s").forEach { (sec, label) ->
                        val active = (if (!voiceCfg.followUpEnabled) 0 else voiceCfg.followUpWindowSec) == sec
                        AiMiniPill(label, bg = if (active) t.accent else t.surface, fg = if (active) Color.White else t.ink) {
                            configStore.update { cur ->
                                cur.copy(entities = cur.entities.copy(voiceSatellite = cur.entities.voiceSatellite.copy(followUpEnabled = sec > 0, followUpWindowSec = if (sec > 0) sec else voiceCfg.followUpWindowSec)))
                            }
                        }
                    }
                }
                val firstLbl = wfTelemetry.aiFirstChoice?.let(CoreVoiceAndProviderPolicy::providerDisplayName)
                    ?: CoreVoiceAndProviderPolicy.providerDisplayName(voiceCfg.aiProviderOrder.firstOrNull() ?: CoreVoiceAndProviderPolicy.AI_LOCAL_GEMMA)
                val activeLbl = wfTelemetry.aiLastActive?.let(CoreVoiceAndProviderPolicy::providerDisplayName) ?: "Not yet run"
                Text("First choice: $firstLbl · Last active: $activeLbl", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
            }
            Spacer(Modifier.height(14.dp))
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(GEMMA_VIOLET.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.AutoAwesome, null, tint = GEMMA_VIOLET, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("ON-DEVICE AI (GEMMA)", style = WcType.label.copy(fontSize = 12.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                Text(
                    if (settings.enabled) "Private local flows, house Q&A & camera vision"
                    else "Optional · Off (zero RAM or storage used)",
                    style = WcType.bodySm,
                    color = if (settings.enabled) t.ink else t.inkMuted,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = settings.enabled,
                onCheckedChange = { on -> manager.updateSettings { it.copy(enabled = on) } },
            )
        }

        if (!settings.enabled) return@WcCard

        Spacer(Modifier.height(10.dp))
        val statusText = when (val st = engState) {
            is OnDeviceGemmaManager.EngineState.Unloaded ->
                if (manager.activeModelFile() != null) "Model ready on disk · lazy-loaded on demand (${deviceRamGb} GB RAM)"
                else "Download a Gemma model below (no login required) · ${deviceRamGb} GB RAM detected"
            is OnDeviceGemmaManager.EngineState.Loading -> "Loading ${st.modelName}…"
            is OnDeviceGemmaManager.EngineState.Ready -> "Loaded in RAM (${st.backendLabel}) · auto-unloads after ${settings.idleUnloadMinutes}m idle"
            is OnDeviceGemmaManager.EngineState.Busy -> st.taskLabel
            is OnDeviceGemmaManager.EngineState.Error -> "Engine error: ${st.message}"
        }
        Text(
            statusText,
            style = WcType.bodySm.copy(fontSize = 11.5.sp),
            color = if (engState is OnDeviceGemmaManager.EngineState.Error) t.alert else t.inkMuted,
        )

        // Download / Import progress banner
        when (val dl = dlState) {
            is OnDeviceGemmaManager.DownloadState.Downloading -> {
                Spacer(Modifier.height(10.dp))
                val frac = if (dl.totalBytes > 0L) (dl.bytesRead.toFloat() / dl.totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                val doneGb = "%.2f".format(dl.bytesRead / 1e9)
                val totGb = "%.2f".format(dl.totalBytes / 1e9)
                val speed = if (dl.bytesPerSec > 0L) " · ${"%.1f".format(dl.bytesPerSec / 1e6)} MB/s" else ""
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(GEMMA_VIOLET.copy(alpha = 0.10f))
                        .border(1.dp, GEMMA_VIOLET.copy(alpha = 0.30f), RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            dl.statusNote ?: "Downloading $doneGb / $totGb GB$speed",
                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                            color = t.ink,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "Cancel",
                            style = WcType.label.copy(fontSize = 11.sp),
                            color = t.alert,
                            modifier = Modifier.clickable { manager.cancelDownload() }.padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)),
                        color = GEMMA_VIOLET,
                        trackColor = t.sunken,
                    )
                    if (dl.statusNote == null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Continues safely in background — you can switch apps or turn off the screen.",
                            style = WcType.bodySm.copy(fontSize = 10.5.sp),
                            color = t.inkMuted,
                        )
                    }
                }
            }
            is OnDeviceGemmaManager.DownloadState.Importing -> {
                Spacer(Modifier.height(10.dp))
                Text("Importing ${dl.fileName}…", style = WcType.bodySm, color = GEMMA_VIOLET)
            }
            is OnDeviceGemmaManager.DownloadState.Error -> {
                Spacer(Modifier.height(8.dp))
                Text(dl.message, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.alert)
            }
            is OnDeviceGemmaManager.DownloadState.Idle -> Unit
        }

        // Model catalog
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GemmaModelCatalog.MODELS.forEach { spec ->
                val installed = spec.id in downloadedIds
                val savedPart = partialBytes[spec.id] ?: 0L
                val selected = settings.selectedModelId == spec.id
                val busyDl = dlState is OnDeviceGemmaManager.DownloadState.Downloading
                val tightRam = deviceRamGb < spec.recommendedRamGb
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (selected && installed) GEMMA_VIOLET.copy(alpha = 0.09f) else t.sunken)
                        .border(1.dp, if (selected && installed) GEMMA_VIOLET.copy(alpha = 0.45f) else t.border, RoundedCornerShape(16.dp))
                        .clickable(enabled = installed) { manager.updateSettings { it.copy(selectedModelId = spec.id) } }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(spec.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (selected && installed) {
                                Box(Modifier.clip(RoundedCornerShape(50)).background(GEMMA_EMERALD).padding(horizontal = 7.dp, vertical = 2.dp)) {
                                    Text("Active", style = WcType.label.copy(fontSize = 9.5.sp), color = Color.White, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        val partNote = if (!installed && savedPart > 1_000_000L) " · ${"%.2f".format(savedPart / 1e9)} GB saved" else ""
                        Text(
                            "${spec.sizeLabel}$partNote · ${spec.subtitle}" + if (tightRam) " (may be heavy on ${deviceRamGb} GB RAM)" else "",
                            style = WcType.bodySm.copy(fontSize = 11.sp),
                            color = t.inkMuted,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    if (installed) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (!selected) {
                                AiMiniPill("Use", GEMMA_VIOLET, Color.White) {
                                    manager.updateSettings { it.copy(selectedModelId = spec.id) }
                                }
                            }
                            Box(
                                Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(8.dp))
                                    .clickable { manager.deleteModel(spec.id) },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.DeleteOutline, "Delete model", tint = t.inkMuted, modifier = Modifier.size(16.dp)) }
                        }
                    } else {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (busyDl) t.surface else GEMMA_VIOLET)
                                .clickable(enabled = !busyDl) { manager.downloadModel(spec.id) }
                                .padding(horizontal = 13.dp, vertical = 7.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.CloudDownload, null, tint = if (busyDl) t.inkMuted else Color.White, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    if (savedPart > 1_000_000L) "Resume" else "Get",
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (busyDl) t.inkMuted else Color.White,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }

            // Custom local .litertlm import row
            val hasCustom = GemmaModelCatalog.MODEL_CUSTOM in downloadedIds
            val customSelected = settings.selectedModelId == GemmaModelCatalog.MODEL_CUSTOM && hasCustom
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (customSelected) GEMMA_VIOLET.copy(alpha = 0.09f) else t.sunken)
                    .border(1.dp, if (customSelected) GEMMA_VIOLET.copy(alpha = 0.45f) else t.border, RoundedCornerShape(16.dp))
                    .clickable(enabled = hasCustom) { manager.updateSettings { it.copy(selectedModelId = GemmaModelCatalog.MODEL_CUSTOM) } }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (hasCustom) "Local: ${settings.customModelName.ifBlank { "Custom Gemma" }}" else "Import local .litertlm model",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                        color = t.ink,
                    )
                    Text(
                        if (hasCustom) "${"%.2f".format(manager.modelFileSizeBytes(GemmaModelCatalog.MODEL_CUSTOM) / 1e9)} GB · imported from device storage"
                        else "Use any downloaded Gemma 3 1B / Gemma 4 .litertlm file offline",
                        style = WcType.bodySm.copy(fontSize = 11.sp),
                        color = t.inkMuted,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable { filePicker.launch(arrayOf("*/*")) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.FolderOpen, null, tint = t.ink, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(if (hasCustom) "Replace" else "Import", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.ink, maxLines = 1, softWrap = false)
                        }
                    }
                    if (hasCustom) {
                        Box(
                            Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(8.dp))
                                .clickable { manager.deleteModel(GemmaModelCatalog.MODEL_CUSTOM) },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.DeleteOutline, "Delete", tint = t.inkMuted, modifier = Modifier.size(16.dp)) }
                    }
                }
            }
        }

        // Acceleration & RAM auto-unload controls
        Spacer(Modifier.height(12.dp))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Accelerator:", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, modifier = Modifier.align(Alignment.CenterVertically))
            listOf("auto" to "Auto", "gpu" to "GPU", "cpu" to "CPU").forEach { (id, lbl) ->
                AiMiniPill(lbl, if (settings.backend == id) GEMMA_VIOLET else t.sunken, if (settings.backend == id) Color.White else t.ink) {
                    manager.updateSettings { it.copy(backend = id) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Free RAM after idle:", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, modifier = Modifier.align(Alignment.CenterVertically))
            listOf(1, 2, 5).forEach { mins ->
                AiMiniPill("${mins}m", if (settings.idleUnloadMinutes == mins) GEMMA_VIOLET else t.sunken, if (settings.idleUnloadMinutes == mins) Color.White else t.ink) {
                    manager.updateSettings { it.copy(idleUnloadMinutes = mins) }
                }
            }
        }

        // Per-feature opt-in switches
        Spacer(Modifier.height(12.dp))
        AiFeatureToggle(
            title = "Plain-English Flow Builder",
            subtitle = "Use Gemma to turn natural sentences into validated HA flows",
            checked = settings.enableFlowBuilder,
            onChecked = { on -> manager.updateSettings { it.copy(enableFlowBuilder = on) } },
        )
        AiFeatureToggle(
            title = "Smart Search & House Q&A",
            subtitle = "Ask private questions & get safe 1-tap controls in Quick Search",
            checked = settings.enableSmartSearch,
            onChecked = { on -> manager.updateSettings { it.copy(enableSmartSearch = on) } },
        )
        AiFeatureToggle(
            title = "Camera & Doorbell Vision",
            subtitle = "Describe camera snapshots locally using multimodal Gemma 4",
            checked = settings.enableCameraVision,
            onChecked = { on -> manager.updateSettings { it.copy(enableCameraVision = on) } },
        )
        if (settings.enableCameraVision) {
            AiFeatureToggle(
                title = "Auto-describe doorbell rings",
                subtitle = "Automatically summarize visitors & packages when the doorbell rings",
                checked = settings.autoDescribeDoorbell,
                onChecked = { on -> manager.updateSettings { it.copy(autoDescribeDoorbell = on) } },
            )
        }

        // Quick self-test & manual RAM unload
        if (manager.activeModelFile() != null) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (testing) GEMMA_VIOLET.copy(alpha = 0.55f) else GEMMA_VIOLET)
                        .clickable(enabled = !testing) {
                            testing = true
                            testResult = null
                            scope.launch {
                                manager.runSelfTest()
                                    .onSuccess { testResult = it }
                                    .onFailure { testResult = "Test failed: ${it.message}" }
                                testing = false
                            }
                        }
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (testing) "Testing…" else "Test Gemma", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
                    }
                }
                if (engState is OnDeviceGemmaManager.EngineState.Ready) {
                    AiMiniPill("Unload RAM now", t.sunken, t.ink) { manager.unloadNow() }
                }
            }
            testResult?.let { res ->
                Spacer(Modifier.height(6.dp))
                Text(res, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = if (res.startsWith("Test failed")) t.alert else GEMMA_EMERALD)
            }
        }
    }
}

@Composable
private fun AiFeatureToggle(title: String, subtitle: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    val t = LocalWc.current
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            Text(subtitle, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}

@Composable
private fun AiMiniPill(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
    val t = LocalWc.current
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, if (bg == t.sunken) t.border else Color.Transparent, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    ) {
        Text(label, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = fg, maxLines = 1, softWrap = false)
    }
}
