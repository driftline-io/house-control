package com.houseconsole.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.CommandReceipt
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.ReceiptStatus
import com.houseconsole.app.house
import com.houseconsole.core.ha.AlertOwnershipPolicy
import com.houseconsole.core.ha.BedtimeQuietCheckEngine
import com.houseconsole.core.ha.CoreTvAndMediaControl
import com.houseconsole.core.ha.HandoverPacketEngine
import com.houseconsole.core.ha.HouseControlProtocol
import com.houseconsole.core.ha.MeasuredBillImpactEngine
import com.houseconsole.core.ha.ReliabilityScorecardEngine
import com.houseconsole.core.ha.SettledStreakEngine
import com.houseconsole.core.ha.UtilitySplitEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.util.Locale
import androidx.core.content.edit

/** #12 Actionable "I've Got It" / "Snooze 20m" ownership chips synced through HA Brain batons when active. */
@Composable
fun AlertOwnershipRow(
    alertKey: String,
    alertTitle: String,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val ha = remember(ctx) { (ctx.applicationContext as? com.houseconsole.app.HouseApp)?.ha }
    val brainActiveFlow = remember(ha) { ha?.haBrainActive ?: MutableStateFlow(false) }
    val brainStateFlow = remember(ha) { ha?.haBrainState ?: MutableStateFlow<HouseControlProtocol.StateSnapshot?>(null) }
    val currentUserFlow = remember(ha) { ha?.currentUser ?: MutableStateFlow<com.houseconsole.app.ha.HaSocket.HaUser?>(null) }
    val brainActive by brainActiveFlow.collectAsStateWithLifecycle()
    val brainState by brainStateFlow.collectAsStateWithLifecycle()
    val currentUser by currentUserFlow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var localClaim by remember(alertKey) { mutableStateOf<AlertOwnershipPolicy.AlertClaim?>(null) }
    val syncedClaim = remember(brainState, alertKey) {
        val entry = brainState?.batons?.get(alertKey.take(64)) ?: return@remember null
        when {
            entry.status == "snoozed" && entry.snoozeUntilMs > 0L ->
                AlertOwnershipPolicy.AlertClaim(alertKey, entry.doneBy.ifBlank { "Member" }, "snoozed", entry.snoozeUntilMs)
            entry.doneAtMs > 0L ->
                AlertOwnershipPolicy.AlertClaim(alertKey, entry.doneBy.ifBlank { "Member" }, entry.status.ifBlank { "claimed" }, entry.doneAtMs + AlertOwnershipPolicy.DEFAULT_CLAIM_MS)
            else -> null
        }
    }
    val activeClaim = listOfNotNull(localClaim, syncedClaim).maxByOrNull { it.expiresAtMs }
    val silenced = AlertOwnershipPolicy.isSilenced(activeClaim)
    val actor = currentUser?.name?.ifBlank { "Member" } ?: "Member"

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (silenced) {
            val c = activeClaim!!
            Text(
                if (c.status == "snoozed") "Snoozed 20m by ${c.claimedBy}" else "Claimed by ${c.claimedBy}",
                style = WcType.label,
                color = t.accent,
                modifier = Modifier.weight(1f),
            )
        } else {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(t.accent.copy(alpha = 0.14f))
                    .clickable {
                        localClaim = AlertOwnershipPolicy.createClaim(alertKey, actor)
                        if (ha != null && brainActive) {
                            scope.launch {
                                runCatching {
                                    ha.call(HouseControlProtocol.CMD_ACK_BATON, buildJsonObject {
                                        put("baton_id", alertKey.take(64))
                                        put("title", alertTitle.take(120))
                                        put("done", true)
                                        put("actor", actor)
                                        put("status", "claimed")
                                    })
                                }
                            }
                        }
                    }.padding(horizontal = 10.dp, vertical = 4.dp),
            ) { Text("I've got it", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = t.accent) }
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50))
                    .clickable {
                        val snooze = AlertOwnershipPolicy.createSnooze(alertKey, actor)
                        localClaim = snooze
                        if (ha != null && brainActive) {
                            scope.launch {
                                runCatching {
                                    ha.call(HouseControlProtocol.CMD_ACK_BATON, buildJsonObject {
                                        put("baton_id", alertKey.take(64))
                                        put("title", alertTitle.take(120))
                                        put("done", true)
                                        put("actor", actor)
                                        put("status", "snoozed")
                                        put("snooze_until_ms", snooze.expiresAtMs)
                                    })
                                }
                            }
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) { Text("Snooze 20m", style = WcType.label, color = t.inkMuted) }
        }
    }
}

/** #31 Kids' Bedtime Quiet Check dialog (dims sleeping-room lights, caps living TVs, logs Settled Streak). */
@Composable
fun BedtimeQuietCheckDialog(
    areas: List<Area>,
    entities: Map<String, Entity>,
    areaOf: Map<String, String>,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val app = remember(ctx) { ctx.applicationContext as? com.houseconsole.app.HouseApp }
    val scope = rememberCoroutineScope()
    val prefs = remember(ctx) { ctx.getSharedPreferences("overview_layout", Context.MODE_PRIVATE) }
    val cfgFlow = remember(app) { app?.config?.config ?: MutableStateFlow(com.houseconsole.app.core.AppConfig()) }
    val cfg by cfgFlow.collectAsStateWithLifecycle()
    var status by remember { mutableStateOf<String?>(null) }

    val plan = remember(areas, entities, areaOf, cfg.entities.tvRooms) {
        BedtimeQuietCheckEngine.evaluate(
            areas = areas.map { BedtimeQuietCheckEngine.SimpleArea(it.id, it.name) },
            lights = entities.values.filter { it.domain == "light" }.map { l ->
                val pct = ((l.double("brightness") ?: if (l.on) 255.0 else 0.0) / 255.0 * 100.0).toInt()
                BedtimeQuietCheckEngine.SimpleLight(l.id, l.name, areaOf[l.id].orEmpty(), l.on, pct)
            },
            tvRooms = cfg.entities.tvRooms.rooms.map { r ->
                val tvSt = r.tvEntity.takeIf { it.isNotBlank() }?.let { entities[it]?.state }
                val strSt = r.streamerMedia.takeIf { it.isNotBlank() }?.let { entities[it]?.state }
                val truth = CoreTvAndMediaControl.resolveTvPowerTruth(r, tvSt, strSt)
                BedtimeQuietCheckEngine.SimpleTvRoom(r.roomId, r.name, r.areaId, truth.isOn == true, truth.streamerAwakeWhileTvOff)
            },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Kids' Bedtime Quiet Check", style = WcType.headlineSm, color = t.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(plan.summary, style = WcType.bodySm, color = t.inkMuted)
                if (plan.awakeSleepingStreamers.isNotEmpty()) {
                    Text(
                        "Still awake: ${plan.awakeSleepingStreamers.joinToString(", ")}",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = t.alert,
                    )
                }
                status?.let { Text(it, style = WcType.label, color = t.battery) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch {
                    val haClient = app?.ha
                    if (haClient != null) {
                        plan.dimLightIds.forEach { lid ->
                            runCatching { haClient.callService("light", "turn_on", lid, buildJsonObject { put("brightness_pct", JsonPrimitive(15)) }) }
                        }
                        plan.livingTvCaps.forEach { rid ->
                            runCatching { haClient.call(CoreTvAndMediaControl.CMD_TV_COMMAND, buildJsonObject { put("room_id", rid); put("action", "volume"); put("param", 35) }) }
                        }
                    }
                    val allLocked = entities.values.filter { it.domain == "lock" }.all { it.state == "locked" }
                    val prev = SettledStreakEngine.StreakState(
                        streakNights = prefs.getInt("settled_streak_nights", 0),
                        lastDateIso = prefs.getString("settled_streak_date", "").orEmpty(),
                    )
                    val next = SettledStreakEngine.recordNight(prev, LocalDate.now().toString(), allLocked, plan.awakeSleepingStreamers.isEmpty())
                    prefs.edit { putInt("settled_streak_nights", next.streakNights); putString("settled_streak_date", next.lastDateIso) }
                    status = SettledStreakEngine.morningGreeting(next)?.first ?: "Applied bedtime quiet mode."
                }
            }) { Text("Run Quiet Check") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** #4 + #33 Printable Outage & Expiring Handover Sheet (copies Markdown or prints via Android PrintManager). */
@Composable
fun PrintableHandoverPacketDialog(
    homeName: String,
    wifiSsid: String,
    wifiPassword: String,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val handoverPrefs = remember(ctx) { ctx.getSharedPreferences("handover_packet", Context.MODE_PRIVATE) }
    var water by remember { mutableStateOf(handoverPrefs.getString("water", "").orEmpty()) }
    var gas by remember { mutableStateOf(handoverPrefs.getString("gas", "").orEmpty()) }
    var breaker by remember { mutableStateOf(handoverPrefs.getString("breaker", "").orEmpty()) }
    var contacts by remember { mutableStateOf(handoverPrefs.getString("contacts", "").orEmpty()) }
    var lockTips by remember { mutableStateOf(handoverPrefs.getString("lock_tips", "").orEmpty()) }
    var expires by remember { mutableStateOf(handoverPrefs.getString("expires", "").orEmpty()) }
    var status by remember { mutableStateOf<String?>(null) }

    fun saveField(key: String, value: String) {
        handoverPrefs.edit { putString(key, value) }
    }

    fun buildCfg() = HandoverPacketEngine.HandoverConfig(
        homeName = homeName,
        guestWifiSsid = wifiSsid,
        guestWifiPassword = wifiPassword,
        waterShutoff = water,
        gasShutoff = gas,
        breakerPanel = breaker,
        emergencyContacts = contacts,
        manualLockTips = lockTips,
        expiresAtIso = expires,
    )

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(24.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Handover & Outage Sheet", style = WcType.headlineSm, color = t.ink)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Printable fridge sheet for sitters, guests, or outages.", style = WcType.bodySm, color = t.inkMuted)
                OutlinedTextField(value = water, onValueChange = { water = it; saveField("water", it) }, label = { Text("Water shutoff location") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = gas, onValueChange = { gas = it; saveField("gas", it) }, label = { Text("Gas shutoff location") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = breaker, onValueChange = { breaker = it; saveField("breaker", it) }, label = { Text("Breaker panel location") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = contacts, onValueChange = { contacts = it; saveField("contacts", it) }, label = { Text("Emergency contacts") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = lockTips, onValueChange = { lockTips = it; saveField("lock_tips", it) }, label = { Text("Manual lock / outage tips") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = expires, onValueChange = { expires = it; saveField("expires", it) }, label = { Text("Valid until (YYYY-MM-DD, optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                status?.let { Text(it, style = WcType.label, color = t.accent) }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val md = HandoverPacketEngine.buildMarkdown(buildCfg())
                    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Handover Sheet", md))
                    status = "Copied Markdown handover sheet."
                }) { Text("Copy Text") }
                TextButton(onClick = onDismiss) { Text("Close") }
                TextButton(onClick = {
                    val html = HandoverPacketEngine.buildPrintableHtml(buildCfg())
                    runCatching {
                        val webView = WebView(ctx)
                        webView.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView, url: String) {
                                val pm = ctx.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
                                val adapter = view.createPrintDocumentAdapter("House_Handover_Sheet")
                                pm.print("House Handover Sheet", adapter, PrintAttributes.Builder().build())
                            }
                        }
                        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                        status = "Opening print / Save as PDF…"
                    }.onFailure { status = "Print unavailable: ${it.message}" }
                }) { Text("Print / PDF") }
            }
        }
    }
}

/** #1 + #2 + #34 Measured Bill Impact, Shared-House Utility Split & Live Reliability Scorecard (Tuning mode). */
@Composable
fun MeasuredProofAndUtilityCard(
    currencySymbol: String,
    residentNames: List<String>,
    monthlyBillEstimate: Double?,
    dailySamples: List<MeasuredBillImpactEngine.DailyMeterSample> = emptyList(),
    isAdmin: Boolean = false,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val house = remember(ctx) { ctx.applicationContext as? com.houseconsole.app.HouseApp }
    val ha = house?.ha
    val brainActiveFlow = remember(ha) { ha?.haBrainActive ?: MutableStateFlow(false) }
    val receiptsFlow = remember(house) { house?.optimisticOverlay?.recentReceipts ?: MutableStateFlow(emptyList<CommandReceipt>()) }
    val brainActive by brainActiveFlow.collectAsStateWithLifecycle()
    val receipts by receiptsFlow.collectAsStateWithLifecycle()
    var ledgerScorecard by remember(ha, brainActive, isAdmin) { mutableStateOf<ReliabilityScorecardEngine.Scorecard?>(null) }
    LaunchedEffect(ha, brainActive, isAdmin) {
        if (ha == null || !brainActive || !isAdmin) {
            ledgerScorecard = null
            return@LaunchedEffect
        }
        val raw = runCatching {
            ha.call(HouseControlProtocol.CMD_GET_LEDGER, buildJsonObject {
                put("limit", 200)
                put("include_summary", true)
            })
        }.getOrNull() as? JsonObject ?: return@LaunchedEffect
        val summary = raw["summary"] as? JsonObject ?: return@LaunchedEffect
        val total = (summary["total"] as? JsonPrimitive)?.intOrNull ?: 0
        if (total <= 0) return@LaunchedEffect
        val verified = (summary["verified_10s"] as? JsonPrimitive)?.intOrNull ?: 0
        val failed = (summary["failed"] as? JsonPrimitive)?.intOrNull ?: 0
        val pct = (summary["verified_pct"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        val median = (summary["median_latency_ms"] as? JsonPrimitive)?.longOrNull
        val enough = total >= ReliabilityScorecardEngine.MIN_ACTIONS
        val badge = if (!enough) {
            "Collecting data ($total/${ReliabilityScorecardEngine.MIN_ACTIONS} verified actions)"
        } else {
            "${pct}% verified in 10s" + (median?.let { " · ${it}ms median" }.orEmpty())
        }
        ledgerScorecard = ReliabilityScorecardEngine.Scorecard(total, verified, failed, pct, median, enough, badge)
    }
    val scorecard = ledgerScorecard ?: remember(receipts) {
        ReliabilityScorecardEngine.evaluate(
            receipts.map { r ->
                ReliabilityScorecardEngine.ReceiptSample(
                    confirmed = r.status == ReceiptStatus.CONFIRMED,
                    failed = r.status == ReceiptStatus.FAILED,
                )
            },
        )
    }
    val billProof = remember(dailySamples, currencySymbol) {
        MeasuredBillImpactEngine.evaluate(dailySamples, currencySymbol)
    }
    val splits = remember(monthlyBillEstimate, residentNames) {
        if (monthlyBillEstimate != null && residentNames.size >= 2) {
            UtilitySplitEngine.computeMonthlySplit(monthlyBillEstimate, residentNames)
        } else emptyList()
    }

    WcCard(padding = 16.dp) {
        Text("RELIABILITY & MEASURED PROOF", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.3.sp), color = t.inkMuted)
        Spacer(Modifier.height(6.dp))
        Text("Command reliability: ${scorecard.badgeText}", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
        Spacer(Modifier.height(4.dp))
        Text("Bill impact: ${billProof.headline}", style = WcType.bodySm, color = t.inkMuted)
        if (splits.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("SHARED UTILITY SPLIT", style = WcType.label, color = t.inkMuted)
            splits.forEach { s ->
                Text(
                    "${s.name}: $currencySymbol${"%.2f".format(Locale.US, s.totalOwed)} ($currencySymbol${"%.2f".format(Locale.US, s.sharedPortion)} shared)",
                    style = WcType.bodySm,
                    color = t.ink,
                )
            }
        }
    }
}

val DEFAULT_DAY7_CANDIDATES: List<Pair<String, String>> = listOf(
    "energy_insights" to "Daily Insights Card",
    "todays_highlights" to "Today's Highlights",
    "wall_moments" to "Wall Moments Strip",
)

object Day7CardVoteStore {
    private const val PREFS = "overview_layout"

    fun isCardMuted(ctx: Context, cardKey: String): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("d7_vote_$cardKey", null) == "mute"

    fun recordVote(ctx: Context, cardKey: String, vote: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString("d7_vote_$cardKey", vote) }
    }

    fun mutedKeys(ctx: Context, candidates: List<Pair<String, String>> = DEFAULT_DAY7_CANDIDATES): List<String> {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return candidates.map { it.first }.filter { prefs.getString("d7_vote_$it", null) == "mute" }
    }

    fun restoreAllMuted(ctx: Context, candidates: List<Pair<String, String>> = DEFAULT_DAY7_CANDIDATES) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit {
            candidates.forEach { (k, _) ->
                if (prefs.getString("d7_vote_$k", null) == "mute") remove("d7_vote_$k")
            }
        }
    }
}

/** #5 After 7 days on this device, offers non-admin members a calm Keep/Mute vote across optional Home cards. */
@Composable
fun Day7CardVotePrompt(candidates: List<Pair<String, String>> = DEFAULT_DAY7_CANDIDATES) {
    val ctx = LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences("overview_layout", Context.MODE_PRIVATE) }
    val firstSeen = remember(ctx) {
        val existing = prefs.getLong("fw_first_seen_ms", 0L)
        if (existing == 0L) {
            val now = System.currentTimeMillis()
            prefs.edit { putLong("fw_first_seen_ms", now) }
            now
        } else existing
    }
    var rev by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val nextCandidate = remember(rev, candidates) {
        candidates.firstOrNull { (k, _) -> prefs.getString("d7_vote_$k", null) == null }
    }
    val eligible = System.currentTimeMillis() - firstSeen >= 7L * 86_400_000L && nextCandidate != null
    if (!eligible) return
    val (cardKey, cardTitle) = nextCandidate
    val t = LocalWc.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(12.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Keep \"$cardTitle\" on Home?", style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
        Text("Keep", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.accent, modifier = Modifier.clickable {
            Day7CardVoteStore.recordVote(ctx, cardKey, "keep"); rev++
        }.padding(4.dp))
        Text("Mute", style = WcType.label, color = t.inkMuted, modifier = Modifier.clickable {
            Day7CardVoteStore.recordVote(ctx, cardKey, "mute"); rev++
        }.padding(4.dp))
    }
}
