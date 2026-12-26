package com.houseconsole.app.core

/**
 * #1.2 / #2.2 / #5.2 Extracted Navigation State Controller (strangler extraction from MainActivity).
 * Pure JVM-testable back-stack & Settings sub-category state holder.
 */
data class ConsoleNavEntry(
    val tabKey: String,
    val areaId: String? = null,
    val settingsOpen: Boolean = false,
)

class ConsoleNavController(
    private val maxDepth: Int = 30,
) {
    private val stack = ArrayDeque<ConsoleNavEntry>()

    var currentTab: String = "overview"
        private set
    var currentAreaId: String? = null
        private set
    var settingsOpen: Boolean = false
        private set
    var settingsCategory: String = "hub"
        private set

    fun depth(): Int = stack.size

    fun navigateTo(
        tabKey: String,
        areaId: String? = null,
        openSettings: Boolean = false,
        homeTab: String = "overview",
    ) {
        val cur = ConsoleNavEntry(currentTab, currentAreaId, settingsOpen)
        val next = ConsoleNavEntry(tabKey, areaId, openSettings)
        if (cur == next) return
        if (tabKey == homeTab && areaId == null && !openSettings) {
            stack.clear()
        } else {
            stack.addLast(cur)
            while (stack.size > maxDepth) stack.removeFirst()
        }
        if (openSettings != settingsOpen) {
            settingsCategory = "hub"
        }
        currentTab = tabKey
        currentAreaId = areaId
        settingsOpen = openSettings
    }

    fun selectSettingsCategory(category: String) {
        settingsCategory = category.ifBlank { "hub" }
    }

    /** Returns true if navigation consumed the back event. */
    fun navigateBack(homeTab: String = "overview"): Boolean {
        if (settingsOpen && settingsCategory != "hub") {
            settingsCategory = "hub"
            return true
        }
        settingsCategory = "hub"
        if (stack.isNotEmpty()) {
            val prev = stack.removeLast()
            currentTab = prev.tabKey
            currentAreaId = prev.areaId
            settingsOpen = prev.settingsOpen
            return true
        }
        val wasAway = currentTab != homeTab || currentAreaId != null || settingsOpen
        currentTab = homeTab
        currentAreaId = null
        settingsOpen = false
        return wasAway
    }
}
