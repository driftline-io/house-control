import Foundation
import HouseCore

extension AppState {
    func dismissAttentionAndSync(_ id: String) {
        let item = tabAttentionByTab.values.joined().first { $0.id == id }
        dismissedAttentionIds.insert(id)
        rebuildDerivedCaches()
        guard useHaBrain, AttentionDismissalSync.isHouseholdSyncable(id) else { return }
        let payload = AttentionDismissalSync.dismissAttentionPayload(
            attentionId: id,
            actor: familySenderName,
            entityChangedMs: item?.occurredAtMs ?? 0
        )
        Task { [weak self] in
            _ = await self?.ha.callHaBrain(AttentionDismissalSync.cmdDismissAttention, payload: payload)
        }
    }
}
