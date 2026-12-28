package com.houseconsole.wear.core

import com.houseconsole.core.ha.CoreHaDeltaSync
import com.houseconsole.core.ha.RawDeltaEntity
import kotlinx.serialization.json.JsonObject

internal object WearHaDeltaParser {
    fun applyCompressedDelta(base: Map<String, WearEntity>, ev: JsonObject, replaceAll: Boolean = false): Map<String, WearEntity> {
        val rawBase = base.mapValues { (id, e) -> RawDeltaEntity(id, e.state, e.attrs, e.lastChangedSec) }
        val updated = CoreHaDeltaSync.applyCompressedDelta(rawBase, ev, replaceAll = replaceAll, defaultState = "")
        return updated.mapValues { (id, r) -> WearEntity(id, r.state, r.attrs, r.lastChangedSec) }
    }
}
