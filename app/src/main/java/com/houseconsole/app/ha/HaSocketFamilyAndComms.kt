package com.houseconsole.app.ha

import android.util.Base64
import android.util.Log
import com.houseconsole.app.core.Endpoints
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Loads the live set of available Home Assistant `notify.<service>` names via `get_services`. */
internal suspend fun HaSocket.refreshNotifyServicesImpl(): Set<String> {
    val services = runCatching {
        call("get_services").obj()?.get("notify")?.obj()?.keys.orEmpty()
    }.getOrNull()
    if (services != null && services.isNotEmpty()) {
        _notifyServices.value = services
    }
    return _notifyServices.value
}

/**
 * Loads synced Family Chat messages from Home Assistant's hidden Lovelace storage
 * (`url_path = "house-console-family-chat"`). Readable by all household users; survives HA restarts.
 */
internal suspend fun HaSocket.loadFamilyMessagesImpl(): List<com.houseconsole.app.family.FamilyMessage> {
    if (guestModeActive) return emptyList()
    val entries = runCatching {
        val doc = call("lovelace/config", buildJsonObject { put("url_path", com.houseconsole.app.family.FamilyMessaging.HA_STORAGE_URL_PATH) }).obj()
        doc?.let { com.houseconsole.app.family.FamilyMessaging.parseFromLovelaceDoc(it) }
    }.getOrNull()
    val pendingRelays = runCatching {
        HaSocketHelpers.parseRelayedFamilyMessages(call("persistent_notification/get").arr().orEmpty(), _entities.value).map { it.second }
    }.getOrNull().orEmpty()
    if (entries != null || pendingRelays.isNotEmpty()) {
        _familyMessages.value = com.houseconsole.app.family.FamilyMessaging.mergeMessages(
            local = _familyMessages.value,
            remote = entries.orEmpty() + pendingRelays,
        )
    }
    return _familyMessages.value
}

/**
 * Admin-only persistence helper: merges [extraMessages] with remote `house-console-family-chat`
 * storage and saves via `lovelace/config/save` (auto-creating the hidden storage dashboard on first write).
 */
internal suspend fun HaSocket.persistFamilyMessagesAdminImpl(
    extraMessages: List<com.houseconsole.app.family.FamilyMessage>,
): List<com.houseconsole.app.family.FamilyMessage> {
    val urlPath = com.houseconsole.app.family.FamilyMessaging.HA_STORAGE_URL_PATH
    val remote = runCatching {
        call("lovelace/config", buildJsonObject { put("url_path", urlPath) }).obj()
            ?.let { com.houseconsole.app.family.FamilyMessaging.parseFromLovelaceDoc(it) }
    }.getOrNull() ?: _familyMessages.value
    val merged = com.houseconsole.app.family.FamilyMessaging.mergeMessages(
        local = _familyMessages.value + extraMessages,
        remote = remote,
    )
    val doc = com.houseconsole.app.family.FamilyMessaging.buildLovelaceDoc(merged, System.currentTimeMillis())
    saveLovelaceDocWithCreate(
        urlPath = urlPath,
        title = "House Console Family Chat",
        icon = "mdi:message-text",
        doc = doc,
    )
    _familyMessages.value = merged
    return merged
}

/** Relays a self-pause/resume state for non-admin adults so online admin consoles sync `pausedMembers`. */
internal suspend fun HaSocket.relaySelfPauseImpl(personId: String, untilMs: Long) {
    if (guestModeActive || !personId.startsWith("person.")) return
    val slug = personId.removePrefix("person.").replace(Regex("[^a-zA-Z0-9_]"), "_")
    val nid = "${HaSocket.PAUSE_RELAY_PREFIX}$slug"
    val payload = buildJsonObject {
        put("personId", personId)
        put("untilMs", untilMs)
        put("ts", System.currentTimeMillis())
    }.toString()
    runCatching {
        call(
            "call_service",
            buildJsonObject {
                put("domain", "persistent_notification")
                put("service", "create")
                put(
                    "service_data",
                    buildJsonObject {
                        put("notification_id", nid)
                        put("title", "House Console Pause Sync")
                        put("message", payload)
                    },
                )
            },
        )
    }
}

/**
 * Ingests ephemeral non-admin family message relays (`hc_fmsg_*`) and adult pause relays
 * (`hc_fpause_*`) from HA persistent notifications and immediately dismisses them.
 */
internal suspend fun HaSocket.ingestRelayedFamilyMessagesImpl() {
    if (!_isAdmin.value || _link.value != HaSocket.Link.Online) return
    val raw = runCatching { call("persistent_notification/get").arr().orEmpty() }.getOrNull().orEmpty()
    val entitiesSnap = _entities.value
    val relayed = HaSocketHelpers.parseRelayedFamilyMessages(raw, entitiesSnap)
    val pauseUpdates = raw.mapNotNull { el ->
        val o = el.obj() ?: return@mapNotNull null
        val nid = o.s("notification_id")?.takeIf { it.startsWith(HaSocket.PAUSE_RELAY_PREFIX) } ?: return@mapNotNull null
        val pobj = runCatching { Json.parseToJsonElement(o.s("message").orEmpty().trim()).jsonObject }.getOrNull() ?: return@mapNotNull null
        val pid = pobj.s("personId") ?: return@mapNotNull null
        val until = (pobj["untilMs"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
        val creatorUserId = o["context"].obj()?.s("user_id")
        val pUser = entitiesSnap[pid]?.str("user_id")
        if (!creatorUserId.isNullOrBlank() && !pUser.isNullOrBlank() && creatorUserId != pUser) null else Triple(nid, pid, until)
    }

    if (pauseUpdates.isNotEmpty()) {
        val shared = _remoteSharedConfig.value ?: Endpoints.currentConfig().toSharedHomeConfig()
        val fl = shared.entities.familyLocator
        val nowMs = System.currentTimeMillis()
        val nextMap = fl.pausedMembers.filterValues { it > nowMs }.toMutableMap()
        for ((nid, pid, until) in pauseUpdates) {
            if (until > nowMs) nextMap[pid] = until else nextMap.remove(pid)
            runCatching {
                call(
                    "call_service",
                    buildJsonObject {
                        put("domain", "persistent_notification")
                        put("service", "dismiss")
                        put("service_data", buildJsonObject { put("notification_id", nid) })
                    },
                )
            }
        }
        val updated = shared.copy(
            updatedAt = System.currentTimeMillis(),
            entities = shared.entities.copy(familyLocator = fl.copy(pausedMembers = nextMap)),
        )
        runCatching { saveSharedConfig(updated) }
    }

    if (relayed.isEmpty()) return
    // Promote validated inline non-admin base64 voice notes into HA's local media_source.
    val promoted = relayed.map { (nid, msg) ->
        val upgraded = if (msg.audioMediaId.isBlank() && msg.audioBase64.isNotBlank()) {
            runCatching {
                val decoded = Base64.decode(msg.audioBase64, Base64.DEFAULT)
                if (decoded.size in 128..HaSocket.MAX_RELAY_AUDIO_BYTES && HaSocketHelpers.isValidAudioBytes(decoded)) {
                    val safeSuffix = msg.id.takeLast(4).replace(Regex("[^a-zA-Z0-9_-]"), "0")
                    val fileName = "fmsg_${msg.ts}_$safeSuffix.m4a"
                    val mediaId = uploadLocalMedia(fileName, decoded, "audio/mp4")
                    msg.copy(audioMediaId = mediaId, audioBase64 = "")
                } else {
                    msg.copy(audioBase64 = "")
                }
            }.getOrDefault(msg.copy(audioBase64 = ""))
        } else {
            msg
        }
        nid to upgraded
    }
    runCatching {
        persistFamilyMessagesAdminImpl(promoted.map { it.second })
        for ((nid, _) in promoted) {
            runCatching {
                call(
                    "call_service",
                    buildJsonObject {
                        put("domain", "persistent_notification")
                        put("service", "dismiss")
                        put("service_data", buildJsonObject { put("notification_id", nid) })
                    },
                )
            }
        }
    }
}

/**
 * Sends a direct or group family message from the Family screen:
 *  1. Dispatches instant Home Assistant `notify.mobile_app_*` push notifications to the recipient's phone(s).
 *  2. Persists the message to synced `house-console-family-chat` storage (directly if admin, or via ephemeral
 *     `hc_fmsg_*` relay ingested by the House Brain / any admin device for non-admin/child accounts).
 *  Never available in Guest Mode.
 */
internal suspend fun HaSocket.sendFamilyMessageImpl(
    senderPersonId: String,
    senderName: String,
    senderDeviceId: String,
    recipientPersonId: String,
    recipientName: String,
    text: String,
): com.houseconsole.app.family.FamilyMessage {
    if (guestModeActive) throw SecurityException("Family messaging is unavailable in Guest Mode")
    val cleanText = text.trim().take(com.houseconsole.app.family.FamilyMessaging.MAX_TEXT_LENGTH)
    require(cleanText.isNotEmpty()) { "Message cannot be empty" }

    val nowMs = System.currentTimeMillis()
    val msgId = "${senderDeviceId.take(10).ifBlank { "dev" }}_${nowMs}_${(Math.random() * 9000 + 1000).toInt()}"
    val ents = _entities.value
    val availNotify = _notifyServices.value.ifEmpty { runCatching { refreshNotifyServices() }.getOrDefault(emptySet()) }
    val notifyTargets = com.houseconsole.app.family.FamilyMessaging.resolveNotifyServices(
        recipientPersonId = recipientPersonId,
        senderPersonId = senderPersonId,
        entities = ents,
        availableNotifyServices = availNotify,
    )

    val pushTitle = if (recipientPersonId == com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID) {
        "$senderName · Family"
    } else {
        senderName
    }
    val threadKey = com.houseconsole.app.family.FamilyMessaging.threadKey(senderPersonId, recipientPersonId)
    var pushCount = 0
    for (svc in notifyTargets) {
        // Strictly allow only mobile_app_* phone push services (safe for both admin & non-admin accounts)
        if (!svc.startsWith("mobile_app_")) continue
        runCatching {
            call(
                "call_service",
                buildJsonObject {
                    put("domain", "notify")
                    put("service", svc)
                    put(
                        "service_data",
                        buildJsonObject {
                            put("title", pushTitle)
                            put("message", cleanText)
                            put(
                                "data",
                                buildJsonObject {
                                    put("tag", "hc-msg-${threadKey.take(48)}")
                                    put("group", "house-family-chat")
                                    put("channel", "Family Messages")
                                },
                            )
                        },
                    )
                },
            )
            pushCount++
        }
    }

    val deliveryNote = when {
        recipientPersonId == com.houseconsole.app.family.FamilyMessaging.HOME_ID -> "Sent to Home Tablet"
        pushCount > 1 -> "In-app + pushed to $pushCount devices"
        pushCount == 1 -> "In-app + phone push sent"
        else -> "Delivered in House Control"
    }
    val message = com.houseconsole.app.family.FamilyMessage(
        id = msgId,
        ts = nowMs,
        senderPersonId = senderPersonId,
        senderName = senderName,
        senderDeviceId = senderDeviceId,
        recipientPersonId = recipientPersonId,
        recipientName = recipientName,
        text = cleanText,
        pushSent = pushCount > 0,
        deliveryNote = deliveryNote,
    )

    // Optimistically update local feed right away
    _familyMessages.value = com.houseconsole.app.family.FamilyMessaging.mergeMessages(
        local = _familyMessages.value + message,
        remote = emptyList(),
    )

    try {
        if (_isAdmin.value) persistFamilyMessagesAdminImpl(listOf(message))
        else call("call_service", buildJsonObject {
            put("domain", "persistent_notification"); put("service", "create")
            put("service_data", buildJsonObject {
                put("notification_id", "${com.houseconsole.app.family.FamilyMessaging.RELAY_NOTIF_PREFIX}$msgId")
                put("title", "Family Message Relay")
                put("message", com.houseconsole.app.family.FamilyMessaging.encodeRelayEnvelope(message))
            })
        })
    } catch (err: Throwable) {
        _familyMessages.value = _familyMessages.value.filterNot { it.id == msgId }
        Log.w(HaSocket.TAG, "family message persistence/relay failed: ${err.message}")
        throw err
    }
    return message
}

/**
 * Sends a direct or group **voice message** to another family member, Family Chat, or Home Tablet.
 *  - Admin accounts upload `.m4a` audio straight to HA's local `media_source`.
 *  - Non-admin / child accounts gracefully fall back to compact inline base64 relay (<= 48 KB)
 *    which any online admin console / Wall Tablet auto-promotes into HA `media_source` on ingest.
 *  - Dispatches instant `notify.mobile_app_*` phone push notifications (`🎤 Voice message (0:07)`).
 */
internal suspend fun HaSocket.sendFamilyVoiceMessageImpl(
    senderPersonId: String,
    senderName: String,
    senderDeviceId: String,
    recipientPersonId: String,
    recipientName: String,
    audioBytes: ByteArray,
    durationSec: Int,
    waveform: List<Int>,
    preUploadedMediaId: String? = null,
): com.houseconsole.app.family.FamilyMessage {
    if (guestModeActive) throw SecurityException("Family messaging is unavailable in Guest Mode")
    require(audioBytes.size >= 256 || !preUploadedMediaId.isNullOrBlank()) { "Voice clip is too short" }

    val nowMs = System.currentTimeMillis()
    val msgId = "${senderDeviceId.take(10).ifBlank { "dev" }}_${nowMs}_${(Math.random() * 9000 + 1000).toInt()}"
    val cleanDur = durationSec.coerceIn(1, 60)
    val cleanWave = waveform.take(24).map { it.coerceIn(8, 100) }

    var uploadedMediaId = preUploadedMediaId?.trim().orEmpty()
    var inlineBase64 = ""
    if (uploadedMediaId.isBlank()) {
        if (_isAdmin.value) {
            uploadedMediaId = uploadLocalMedia("fmsg_${nowMs}.m4a", audioBytes, "audio/mp4")
        } else {
            // Non-admin accounts cannot call /api/media_source/local_source/upload directly in HA;
            // try once in case custom permissions allow it, otherwise use compact inline relay.
            val tryUpload = runCatching { uploadLocalMedia("fmsg_${nowMs}.m4a", audioBytes, "audio/mp4") }.getOrNull()
            if (!tryUpload.isNullOrBlank()) {
                uploadedMediaId = tryUpload
            } else {
                require(audioBytes.size <= com.houseconsole.app.family.FamilyMessaging.MAX_INLINE_AUDIO_BYTES) {
                    "Keep voice notes under ~12 seconds on standard accounts"
                }
                inlineBase64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
            }
        }
    }

    val summaryText = com.houseconsole.app.family.FamilyMessaging.voiceNoteSummaryText(cleanDur)
    val ents = _entities.value
    val availNotify = _notifyServices.value.ifEmpty { runCatching { refreshNotifyServices() }.getOrDefault(emptySet()) }
    val notifyTargets = com.houseconsole.app.family.FamilyMessaging.resolveNotifyServices(
        recipientPersonId = recipientPersonId,
        senderPersonId = senderPersonId,
        entities = ents,
        availableNotifyServices = availNotify,
    )

    val pushTitle = if (recipientPersonId == com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID) {
        "$senderName · Family"
    } else {
        senderName
    }
    val threadKey = com.houseconsole.app.family.FamilyMessaging.threadKey(senderPersonId, recipientPersonId)
    val pushCount = HaSocketHelpers.pushFamilyVoiceMobileNotifications(
        notifyTargets = notifyTargets,
        pushTitle = pushTitle,
        summaryText = summaryText,
        threadKey = threadKey,
    ) { type, payload -> call(type, payload) }

    val deliveryNote = when {
        recipientPersonId == com.houseconsole.app.family.FamilyMessaging.HOME_ID -> "Voice note sent to Home Tablet"
        pushCount > 1 -> "Voice note + pushed to $pushCount devices"
        pushCount == 1 -> "Voice note + phone push sent"
        else -> "Voice note delivered in House Control"
    }
    val message = com.houseconsole.app.family.FamilyMessage(
        id = msgId,
        ts = nowMs,
        senderPersonId = senderPersonId,
        senderName = senderName,
        senderDeviceId = senderDeviceId,
        recipientPersonId = recipientPersonId,
        recipientName = recipientName,
        text = summaryText,
        pushSent = pushCount > 0,
        deliveryNote = deliveryNote,
        audioMediaId = uploadedMediaId,
        audioBase64 = inlineBase64,
        audioDurationSec = cleanDur,
        audioWaveform = cleanWave,
    )

    _familyMessages.value = com.houseconsole.app.family.FamilyMessaging.mergeMessages(
        local = _familyMessages.value + message,
        remote = emptyList(),
    )

    try {
        if (_isAdmin.value) persistFamilyMessagesAdminImpl(listOf(message))
        else call("call_service", buildJsonObject {
            put("domain", "persistent_notification"); put("service", "create")
            put("service_data", buildJsonObject {
                put("notification_id", "${com.houseconsole.app.family.FamilyMessaging.RELAY_NOTIF_PREFIX}$msgId")
                put("title", "Family Message Relay")
                put("message", com.houseconsole.app.family.FamilyMessaging.encodeRelayEnvelope(message))
            })
        })
    } catch (err: Throwable) {
        _familyMessages.value = _familyMessages.value.filterNot { it.id == msgId }
        Log.w(HaSocket.TAG, "family voice message persistence/relay failed: ${err.message}")
        throw err
    }
    return message
}
