package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalLaundryService
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.FamilyNote
import com.houseconsole.app.core.HouseIntelligence
import com.houseconsole.app.core.ScrapbookEntry
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.ha.Entity
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/* -------------------------------------------------------------------------- */
/* FAMILY STICKY NOTES & ARRIVAL-TRIGGERED WELCOME NOTES                      */
/* -------------------------------------------------------------------------- */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FamilyNotesCard(
    notes: List<FamilyNote>,
    people: List<Entity>,
    authorName: String,
    onAddNote: (FamilyNote) -> Unit,
    onDeleteNote: (String) -> Unit,
) {
    val t = LocalWc.current
    var showAdd by remember { mutableStateOf(false) }

    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(WcTokens.Amber.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.StickyNote2, null, tint = WcTokens.Amber, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("FAMILY NOTES", style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                Text("Pinned or triggered when someone arrives home", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkDim)
            }
            Spacer(Modifier.width(12.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.accent.copy(alpha = 0.14f))
                    .border(1.dp, t.accent.copy(alpha = 0.30f), RoundedCornerShape(50))
                    .clickable { showAdd = true }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Add, null, tint = t.accent, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("Note", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
            }
        }
        if (notes.isEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("No active notes — leave a reminder for the tablet or someone arriving home.", style = WcType.bodySm, color = t.inkDim)
        } else {
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                notes.forEach { n ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(n.text, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                            val sub = buildList {
                                if (n.triggerPersonName.isNotBlank()) add("When ${n.triggerPersonName} arrives")
                                else add("Pinned on tablet")
                                if (n.author.isNotBlank()) add("by ${n.author}")
                            }.joinToString(" · ")
                            Text(sub, style = WcType.label.copy(fontSize = 10.5.sp), color = if (n.triggerPersonName.isNotBlank()) t.accent else t.inkDim)
                        }
                        Spacer(Modifier.width(12.dp))
                        Icon(
                            Icons.Filled.DeleteOutline,
                            "Remove",
                            tint = t.inkMuted,
                            modifier = Modifier.size(18.dp).clickable { onDeleteNote(n.id) },
                        )
                    }
                }
            }
        }
    }

    if (showAdd) {
        var text by remember { mutableStateOf("") }
        var triggerPersonId by remember { mutableStateOf("") }
        var triggerPersonName by remember { mutableStateOf("") }
        Dialog(onDismissRequest = { showAdd = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable { showAdd = false }.padding(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .widthIn(max = 440.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(t.surface)
                        .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Leave a Family Note", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable { showAdd = false },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(16.dp)) }
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.take(180) },
                        placeholder = { Text("e.g. Parcel on the bench, dinner in the oven") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3,
                    )
                    if (people.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text("SHOW WHEN", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val pinnedSel = triggerPersonId.isBlank()
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (pinnedSel) t.accent else t.sunken)
                                    .clickable { triggerPersonId = ""; triggerPersonName = "" }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) { Text("Pin immediately", style = WcType.bodySm.copy(fontSize = 12.sp), color = if (pinnedSel) Color.White else t.ink) }
                            people.forEach { p ->
                                val first = p.name.substringBefore(' ').ifBlank { p.name }
                                val sel = triggerPersonId == p.id
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (sel) t.accent else t.sunken)
                                        .clickable { triggerPersonId = p.id; triggerPersonName = first }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) { Text("When $first arrives", style = WcType.bodySm.copy(fontSize = 12.sp), color = if (sel) Color.White else t.ink) }
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (text.isNotBlank()) t.accent else t.sunken)
                            .clickable(enabled = text.isNotBlank()) {
                                onAddNote(
                                    FamilyNote(
                                        id = "note_${System.currentTimeMillis()}",
                                        text = text.trim(),
                                        author = authorName,
                                        triggerPersonId = triggerPersonId,
                                        triggerPersonName = triggerPersonName,
                                        createdAt = System.currentTimeMillis(),
                                    ),
                                )
                                showAdd = false
                            }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Save Note", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (text.isNotBlank()) Color.White else t.inkMuted)
                    }
                }
            }
        }
    }
}

@Composable
fun WelcomeHomeNoteBanner(
    note: FamilyNote?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = note != null,
        modifier = modifier,
        enter = fadeIn() + slideInVertically { -it },
        exit = fadeOut() + slideOutVertically { -it },
    ) {
        val n = note ?: return@AnimatedVisibility
        Row(
            Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF5151C28))
                .border(1.dp, WcTokens.Amber.copy(alpha = 0.55f), RoundedCornerShape(22.dp))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(WcTokens.Amber.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.NotificationsActive, null, tint = WcTokens.Amber, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (n.triggerPersonName.isNotBlank()) "WELCOME HOME, ${n.triggerPersonName.uppercase()}" else "FAMILY NOTE",
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.Bold),
                    color = WcTokens.Amber,
                )
                Text(n.text, style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Medium), color = Color.White)
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Close, "Dismiss", tint = Color.White, modifier = Modifier.size(16.dp)) }
        }
    }
}
