package com.houseconsole.app

import androidx.compose.runtime.Stable
import com.houseconsole.app.assistant.AssistantEngine
import com.houseconsole.app.assistant.AssistantLogEntry
import com.houseconsole.app.assistant.HomeHealthScanner
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.ConsoleCommandHelper
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.ResolvedUnitPrefs
import com.houseconsole.app.core.UserAccessPolicy
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.ui.AreaSummary
import com.houseconsole.app.ui.IntercomPlaybackEngine
import com.houseconsole.app.ui.Tab
import com.houseconsole.core.ha.CoreVoiceAndProviderPolicy
import com.houseconsole.core.ha.HouseControlProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonElement
import java.time.ZoneId

/**
 * Shared UI/session environment bundle passed cleanly across extracted Space and dialog hosts
 * so MainActivity.Console stays compact and well under JVM method bytecode limits.
 */
@Stable
internal data class MainConsoleEnv(
    val app: HouseApp,
    val cmd: ConsoleCommandHelper,
    val assistant: AssistantEngine,
    val scope: CoroutineScope,
    val rest: suspend (String) -> JsonElement,
    val online: Boolean,
    val wide: Boolean,
    val isTabletMode: Boolean,
    val homeName: String,
    val senderName: String,
    val familySenderId: String,
    val familySenderName: String,
    val deviceId: String,
    val homeZone: ZoneId,
    val unitPrefs: ResolvedUnitPrefs,
    val appConfig: AppConfig,
    val entities: Map<String, Entity>,
    val areas: List<Area>,
    val summaries: List<AreaSummary>,
    val areaOf: Map<String, String>,
    val platformOf: Map<String, String>,
    val deviceOf: Map<String, HaSocket.Device>,
    val labelsOf: Map<String, Set<String>>,
    val isHaAdmin: Boolean,
    val haUser: HaSocket.HaUser?,
    val activeAccessPolicy: UserAccessPolicy?,
    val forcedKidMode: Boolean,
    val kidMode: Boolean,
    val guestActive: Boolean,
    val canUse3d: Boolean,
    val useHaBrain: Boolean,
    val haBrainState: HouseControlProtocol.StateSnapshot?,
    val brainStatus: AssistantEngine.BrainStatus,
    val brainLogs: List<AssistantLogEntry>,
    val healthReport: HomeHealthScanner.HealthReport,
    val vacationActive: Boolean,
    val toggle: (Entity) -> Unit,
    val bright: (Entity, Int) -> Unit,
    val runHa: (String, suspend () -> Unit) -> Unit,
    val recordUndo: (String, Iterable<Entity>) -> Unit,
    val saveAndSyncEntityConfig: (EntityConfig) -> Unit,
    val onNavigate: (Tab) -> Unit,
    val onNavigateToArea: (String) -> Unit,
    val onNavigateToSpaceKey: (String) -> Unit,
    val onActionError: (String) -> Unit,
    val onOpen3d: (String?, String?) -> Unit,
    val onOpenHistory: (Entity) -> Unit,
    val onOpenCamera: (String, String) -> Unit,
    val onOpenCameraAt: (String, String, Long) -> Unit,
    val onOpenClimate: (String) -> Unit,
    val onOpenCover: (String) -> Unit,
    val onOpenMedia: (String) -> Unit,
    val onOpenVacuum: (String) -> Unit,
    val onExplainEntity: (String) -> Unit,
    val wanSnapshot: CoreVoiceAndProviderPolicy.WanSnapshot = CoreVoiceAndProviderPolicy.WanSnapshot(),
    val quietHoursActive: Boolean = false,
    val intercomPlayer: IntercomPlaybackEngine? = null,
    val onActionInfo: (String) -> Unit = {},
)
