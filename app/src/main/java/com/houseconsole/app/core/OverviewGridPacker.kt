package com.houseconsole.app.core

/**
 * Span-aware multi-column Overview grid packer.
 * On 2+ column layouts (when NOT in Edit Mode), pulls the next 1× card forward to fill an open
 * half-row slot before a FullLine (`wide`) card, eliminating stranded half-empty gaps while
 * keeping relative order of wide cards unchanged.
 */
object OverviewGridPacker {
    fun packForColumns(
        keys: List<String>,
        isWide: (String) -> Boolean,
        columns: Int,
    ): List<String> {
        if (columns <= 1 || keys.size <= 2) return keys
        val remaining = keys.toMutableList()
        val out = ArrayList<String>(keys.size)
        var colCursor = 0
        while (remaining.isNotEmpty()) {
            val head = remaining.first()
            if (isWide(head)) {
                if (colCursor != 0) {
                    val fillerIdx = remaining.indexOfFirst { !isWide(it) }
                    if (fillerIdx > 0) {
                        val filler = remaining.removeAt(fillerIdx)
                        out.add(filler)
                        colCursor = (colCursor + 1) % columns
                        continue
                    }
                    colCursor = 0
                }
                out.add(remaining.removeAt(0))
                colCursor = 0
            } else {
                out.add(remaining.removeAt(0))
                colCursor = (colCursor + 1) % columns
            }
        }
        return out
    }
}
