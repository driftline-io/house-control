package com.houseconsole.app.family

import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/**
 * One family direct or group message synced across every House Console device via Home Assistant
 * (`house-console-family-chat` hidden Lovelace storage) and delivered to recipient phones via
 * Home Assistant `notify.mobile_app_*` push notifications.
 */
@Serializable
data class FamilyMessage(
    val id: String,
    val ts: Long,
    /** Sender `person.*` entity ID, or [FamilyMessaging.HOME_ID] (`"home"`) for a shared wall tablet. */
    val senderPersonId: String,
    val senderName: String,
    val senderDeviceId: String = "",
    /** Recipient `person.*` entity ID, [FamilyMessaging.FAMILY_GROUP_ID] (`"family"`), or [FamilyMessaging.HOME_ID] (`"home"`). */
    val recipientPersonId: String,
    val recipientName: String = "",
    val text: String,
    val pushSent: Boolean = false,
    val deliveryNote: String = "",
    /** Home Assistant `media-source://media_source/local/...` URI for voice messages. */
    val audioMediaId: String = "",
    /** Compact inline AAC base64 fallback used only for non-admin relay before admin promotion. */
    val audioBase64: String = "",
    /** Recorded voice note duration in seconds. */
    val audioDurationSec: Int = 0,
    /** Compact 0..100 amplitude bars for interactive voice bubble waveforms. */
    val audioWaveform: List<Int> = emptyList(),
    /** #6 Optional HA-local STT transcription for voice messages. */
    val transcript: String = "",
    /** #7 Emoji reaction -> list of sender IDs who reacted. */
    val reactions: Map<String, List<String>> = emptyMap(),
    /** #7 Optional ID of the message this replies to. */
    val replyToId: String = "",
    /** #7 Non-zero epoch ms when the message text was last edited. */
    val editedAt: Long = 0L,
    /** #7 Soft-delete tombstone so deleted messages stay deleted across sync merges. */
    val deleted: Boolean = false,
    /** #7 Pinned message flag for household announcements. */
    val pinned: Boolean = false,
    /** #7 Attribution when forwarded from another sender/thread. */
    val forwardedFrom: String = "",
) {
    val isVoiceNote: Boolean get() = audioMediaId.isNotBlank() || audioBase64.isNotBlank()

    fun threadKey(): String = FamilyMessaging.threadKey(senderPersonId, recipientPersonId)
}

@Serializable
data class FamilyChatDocument(
    val version: Int = 1,
    val updatedAt: Long = 0L,
    val messages: List<FamilyMessage> = emptyList(),
)

object FamilyMessaging {
    const val FAMILY_GROUP_ID = "family"
    const val HOME_ID = "home"
    const val HA_STORAGE_URL_PATH = "house-console-family-chat"
    const val HA_DOC_KEY = "house_console_family_chat"
    const val RELAY_NOTIF_PREFIX = "hc_fmsg_"
    const val MAX_MESSAGES = 250
    const val MAX_TEXT_LENGTH = 500
    const val MAX_INLINE_AUDIO_BYTES = 48_000

    fun voiceNoteSummaryText(durationSec: Int): String {
        val s = durationSec.coerceAtLeast(1)
        return "Voice message (%d:%02d)".format(s / 60, s % 60)
    }

    val syncJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Canonical thread identifier shared by both sides of a 1-on-1 DM or the Family group chat. */
    fun threadKey(a: String, b: String): String {
        val x = a.trim().lowercase()
        val y = b.trim().lowercase()
        if (x == FAMILY_GROUP_ID || y == FAMILY_GROUP_ID) return FAMILY_GROUP_ID
        val first = if (x <= y) x else y
        val second = if (x <= y) y else x
        return "dm:$first|$second"
    }

    /** Returns the peer ID for [msg] from the perspective of [selfId]. */
    fun peerIdFor(msg: FamilyMessage, selfId: String): String {
        if (msg.recipientPersonId == FAMILY_GROUP_ID) return FAMILY_GROUP_ID
        return if (msg.senderPersonId.equals(selfId, ignoreCase = true)) {
            msg.recipientPersonId
        } else {
            msg.senderPersonId
        }
    }

    /** Filters all messages belonging to the conversation between [selfId] and [peerId], sorted oldest → newest. */
    fun messagesForThread(
        messages: List<FamilyMessage>,
        selfId: String,
        peerId: String,
    ): List<FamilyMessage> {
        val key = threadKey(selfId, peerId)
        return messages
            .filter { it.threadKey() == key }
            .sortedBy { it.ts }
    }

    /** True when [msg] is addressed to this user/device and was not sent from this same device. */
    fun isAddressedToDevice(
        msg: FamilyMessage,
        selfId: String,
        thisDeviceId: String,
        isTabletMode: Boolean,
    ): Boolean {
        if (thisDeviceId.isNotBlank() && msg.senderDeviceId == thisDeviceId) return false
        if (msg.senderPersonId.equals(selfId, ignoreCase = true) && !isTabletMode) return false
        return when {
            msg.recipientPersonId.equals(FAMILY_GROUP_ID, ignoreCase = true) -> true
            msg.recipientPersonId.equals(selfId, ignoreCase = true) -> true
            msg.recipientPersonId.equals(HOME_ID, ignoreCase = true) && isTabletMode -> true
            else -> false
        }
    }

    fun unreadCountForPeer(
        messages: List<FamilyMessage>,
        selfId: String,
        peerId: String,
        lastReadMs: Long,
        thisDeviceId: String,
        isTabletMode: Boolean,
    ): Int {
        val key = threadKey(selfId, peerId)
        return messages.count { msg ->
            msg.threadKey() == key &&
                msg.ts > lastReadMs &&
                isAddressedToDevice(msg, selfId, thisDeviceId, isTabletMode)
        }
    }

    fun totalUnreadCount(
        messages: List<FamilyMessage>,
        selfId: String,
        lastReadByThread: Map<String, Long>,
        thisDeviceId: String,
        isTabletMode: Boolean,
    ): Int = messages.count { msg ->
        if (!isAddressedToDevice(msg, selfId, thisDeviceId, isTabletMode)) return@count false
        val readAt = lastReadByThread[msg.threadKey()] ?: 0L
        msg.ts > readAt
    }

    fun mergeMessages(
        local: List<FamilyMessage>,
        remote: List<FamilyMessage>,
        maxKeep: Int = MAX_MESSAGES,
    ): List<FamilyMessage> {
        val byId = LinkedHashMap<String, FamilyMessage>()
        fun offer(m: FamilyMessage) {
            if (m.id.isBlank() || (!m.deleted && m.text.isBlank() && !m.isVoiceNote)) return
            val cur = byId[m.id]
            if (cur == null) {
                byId[m.id] = m
                return
            }
            // Merge metadata deterministically: tombstones win; latest edit wins; non-blank transcript/media preserved
            val winner = when {
                m.deleted && !cur.deleted -> m
                cur.deleted && !m.deleted -> cur
                m.editedAt > cur.editedAt -> m
                cur.editedAt > m.editedAt -> cur
                cur.audioMediaId.isBlank() && m.audioMediaId.isNotBlank() -> m
                !cur.pushSent && m.pushSent && (m.audioMediaId.isNotBlank() || cur.audioMediaId.isBlank()) -> m
                else -> cur
            }
            val mergedReactions = buildMap<String, List<String>> {
                val keys = cur.reactions.keys + m.reactions.keys
                for (k in keys) {
                    val users = (cur.reactions[k].orEmpty() + m.reactions[k].orEmpty()).distinct()
                    if (users.isNotEmpty()) put(k, users)
                }
            }
            byId[m.id] = winner.copy(
                transcript = winner.transcript.ifBlank { m.transcript.ifBlank { cur.transcript } },
                audioMediaId = winner.audioMediaId.ifBlank { m.audioMediaId.ifBlank { cur.audioMediaId } },
                pinned = cur.pinned || m.pinned,
                reactions = mergedReactions,
            )
        }
        remote.forEach(::offer)
        local.forEach(::offer)
        return byId.values
            .sortedBy { it.ts }
            .takeLast(maxKeep)
    }

    /** #7 Toggles an emoji reaction by [actorId] on [msg]. */
    fun toggleReaction(msg: FamilyMessage, emoji: String, actorId: String): FamilyMessage {
        val cleanEmoji = emoji.trim()
        val cleanActor = actorId.trim()
        if (cleanEmoji.isEmpty() || cleanActor.isEmpty()) return msg
        val existing = msg.reactions[cleanEmoji].orEmpty()
        val updated = if (cleanActor in existing) existing - cleanActor else existing + cleanActor
        val nextMap = msg.reactions.toMutableMap()
        if (updated.isEmpty()) nextMap.remove(cleanEmoji) else nextMap[cleanEmoji] = updated
        return msg.copy(reactions = nextMap)
    }

    /** #7 Edits a message's text cleanly and bumps [FamilyMessage.editedAt]. */
    fun editMessage(msg: FamilyMessage, newText: String, nowMs: Long = System.currentTimeMillis()): FamilyMessage {
        val trimmed = newText.trim().take(MAX_TEXT_LENGTH)
        if (trimmed.isBlank() || msg.deleted) return msg
        return msg.copy(text = trimmed, editedAt = maxOf(nowMs, msg.editedAt + 1L))
    }

    /** #7 Soft-deletes a message (tombstone survives sync merges). */
    fun deleteMessage(msg: FamilyMessage, nowMs: Long = System.currentTimeMillis()): FamilyMessage =
        msg.copy(
            text = "",
            audioMediaId = "",
            audioBase64 = "",
            transcript = "",
            deleted = true,
            pinned = false,
            reactions = emptyMap(),
            editedAt = maxOf(nowMs, msg.editedAt + 1L),
        )

    /** #7 Toggles pinned state on a message. */
    fun togglePin(msg: FamilyMessage): FamilyMessage =
        if (msg.deleted) msg else msg.copy(pinned = !msg.pinned)

    /** #7 Builds a forwarded copy addressed to a new recipient. */
    fun forwardMessage(
        msg: FamilyMessage,
        newId: String,
        senderPersonId: String,
        senderName: String,
        recipientPersonId: String,
        recipientName: String,
        ts: Long = System.currentTimeMillis(),
    ): FamilyMessage = FamilyMessage(
        id = newId,
        ts = ts,
        senderPersonId = senderPersonId,
        senderName = senderName,
        recipientPersonId = recipientPersonId,
        recipientName = recipientName,
        text = msg.text,
        audioMediaId = msg.audioMediaId,
        audioDurationSec = msg.audioDurationSec,
        audioWaveform = msg.audioWaveform,
        transcript = msg.transcript,
        forwardedFrom = msg.forwardedFrom.ifBlank { msg.senderName },
    )

    /** #7 Builds a clean Home Assistant `todo.add_item` summary title from a message or voice transcript. */
    fun toTodoItemTitle(msg: FamilyMessage, maxLen: Int = 120): String? {
        if (msg.deleted) return null
        val raw = msg.text.ifBlank { msg.transcript }.trim()
        if (raw.isBlank()) return null
        return raw.replace(Regex("\\s+"), " ").take(maxLen)
    }

    fun buildLovelaceDoc(
        messages: List<FamilyMessage>,
        updatedAt: Long = System.currentTimeMillis(),
    ): JsonObject {
        val trimmed = messages
            .sortedBy { it.ts }
            .takeLast(MAX_MESSAGES)
            .map { m ->
                m.copy(
                    text = m.text.trim().take(MAX_TEXT_LENGTH).ifBlank {
                        if (m.isVoiceNote) voiceNoteSummaryText(m.audioDurationSec) else ""
                    },
                    audioWaveform = m.audioWaveform.take(24).map { it.coerceIn(0, 100) },
                    // Never persist redundant base64 once promoted to HA local media_source
                    audioBase64 = if (m.audioMediaId.isNotBlank()) "" else m.audioBase64,
                )
            }
        val payload = FamilyChatDocument(version = 1, updatedAt = updatedAt, messages = trimmed)
        return buildJsonObject {
            put("title", "House Console Family Chat")
            put("views", JsonArray(emptyList()))
            put(HA_DOC_KEY, syncJson.encodeToJsonElement(payload))
        }
    }

    fun parseFromLovelaceDoc(doc: JsonObject): List<FamilyMessage> {
        val raw = doc[HA_DOC_KEY] ?: return emptyList()
        val parsed = runCatching {
            when (raw) {
                is JsonObject -> syncJson.decodeFromString<FamilyChatDocument>(raw.toString())
                is JsonPrimitive -> if (raw.isString && raw.content.isNotBlank()) {
                    syncJson.decodeFromString<FamilyChatDocument>(raw.content)
                } else null
                else -> null
            }
        }.getOrNull() ?: return emptyList()
        return parsed.messages.sortedBy { it.ts }
    }

    /** Encodes a single message for ephemeral non-admin relay via Home Assistant `persistent_notification`. */
    fun encodeRelayEnvelope(msg: FamilyMessage): String =
        syncJson.encodeToString(FamilyMessage.serializer(), msg)

    fun parseRelayEnvelope(notificationId: String, body: String): FamilyMessage? {
        if (!notificationId.startsWith(RELAY_NOTIF_PREFIX)) return null
        return runCatching { syncJson.decodeFromString(FamilyMessage.serializer(), body.trim()) }.getOrNull()
    }

    /**
     * Resolves the best Home Assistant `notify.<service>` name(s) (without the `notify.` prefix)
     * for [recipientPersonId], matching against [availableNotifyServices] from `get_services` when available.
     */
    fun resolveNotifyServices(
        recipientPersonId: String,
        senderPersonId: String,
        entities: Map<String, Entity>,
        availableNotifyServices: Set<String> = emptySet(),
    ): List<String> {
        val target = recipientPersonId.trim().lowercase()
        if (target.isEmpty() || target == HOME_ID) return emptyList()

        val allPeople = EntityResolver.people(entities)
        if (target == FAMILY_GROUP_ID) {
            return allPeople
                .filterNot { it.id.equals(senderPersonId, ignoreCase = true) }
                .flatMap { p -> resolveForPerson(p, allPeople, entities, availableNotifyServices) }
                .distinct()
        }

        val person = entities[recipientPersonId]
            ?: allPeople.firstOrNull { it.id.equals(recipientPersonId, ignoreCase = true) }
            ?: return emptyList()
        return resolveForPerson(person, allPeople, entities, availableNotifyServices)
    }

    private fun resolveForPerson(
        person: Entity,
        allPeople: List<Entity>,
        entities: Map<String, Entity>,
        availableNotifyServices: Set<String>,
    ): List<String> {
        val trackers = (person.strings("device_trackers") + listOfNotNull(person.str("source")))
            .filter { it.startsWith("device_tracker.") }
            .distinct()

        val mobileAvail = availableNotifyServices.filter { it.startsWith("mobile_app_") }

        // 1. Direct match from the person's linked device_trackers
        if (mobileAvail.isNotEmpty()) {
            val exact = trackers.mapNotNull { tid ->
                val candidate = "mobile_app_${tid.substringAfter('.')}"
                mobileAvail.firstOrNull { it.equals(candidate, ignoreCase = true) }
            }.distinct()
            if (exact.isNotEmpty()) return exact

            // 2. Fallback: match by person first-name / slug tokens against live mobile_app_* services
            //    while excluding services explicitly owned by another person's tracker.
            val otherTrackerServices = allPeople
                .filterNot { it.id.equals(person.id, ignoreCase = true) }
                .flatMap { it.strings("device_trackers") + listOfNotNull(it.str("source")) }
                .filter { it.startsWith("device_tracker.") }
                .map { "mobile_app_${it.substringAfter('.')}".lowercase() }
                .toSet()

            val personTokens = buildSet {
                val slug = person.id.substringAfter('.').lowercase()
                slug.split('_', '-', ' ').filter { it.length >= 3 }.forEach(::add)
                person.name.lowercase().split(' ', '_', '-').filter { it.length >= 3 }.forEach(::add)
            }
            if (personTokens.isNotEmpty()) {
                val fuzzy = mobileAvail.filter { svc ->
                    val low = svc.lowercase()
                    if (low in otherTrackerServices) return@filter false
                    val svcTokens = low.removePrefix("mobile_app_").split('_', '-').filter { it.isNotEmpty() }.toSet()
                    personTokens.any { tok ->
                        tok in svcTokens || svcTokens.any { it.startsWith(tok) && it.length <= tok.length + 2 }
                    }
                }.distinct()
                if (fuzzy.isNotEmpty()) return fuzzy
            }
            return emptyList()
        }

        // 3. When get_services hasn't populated yet, fall back to GPS tracker heuristic
        return trackers
            .filter { tid ->
                val tr = entities[tid]
                tr == null || tr.str("source_type") == "gps" || tr.str("source_type") == null
            }
            .map { "mobile_app_${it.substringAfter('.')}" }
            .distinct()
    }

    /** Context-aware 1-tap quick messages for the composer & incoming banner. */
    fun quickMessagesFor(peerId: String, isAway: Boolean, isDriving: Boolean): List<String> = when {
        peerId == FAMILY_GROUP_ID -> listOf(
            "Dinner's ready!",
            "Heading home now",
            "Anyone need anything?",
            "Leaving in 10 mins",
        )
        peerId == HOME_ID -> listOf(
            "I'm 5 mins away",
            "Dinner's ready!",
            "Can someone open the garage?",
            "Just got here",
        )
        isDriving -> listOf(
            "Safe drive!",
            "What's your ETA?",
            "Can you grab milk on the way?",
            "Dinner's ready when you're home",
        )
        isAway -> listOf(
            "What's your ETA?",
            "Heading home soon?",
            "Need anything picked up?",
            "Call me when you're free",
        )
        else -> listOf(
            "Dinner's ready!",
            "Come downstairs",
            "Need a hand?",
            "On my way",
        )
    }

    fun quickReplies(): List<String> = listOf("Got it 👍", "On my way", "Call you soon")
}
