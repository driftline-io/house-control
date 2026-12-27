package com.houseconsole.app.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.houseconsole.app.ui.Tab

/**
 * Extracted navigation stack and modal/selection coordinator for [com.houseconsole.app.MainActivity]
 * so deep-links, access-policy sanitization, and back-stack capping are decoupled and unit-testable.
 */
class ConsoleNavController(
    private val maxHistorySize: Int = 30,
) {
    data class NavEntry(
        val tab: Tab,
        val area: String? = null,
        val settings: Boolean = false,
    )

    val stack = mutableStateListOf<NavEntry>()
    val openAreaState = mutableStateOf<String?>(null)
    var openArea: String? by openAreaState

    fun sanitizeForPolicy(
        currentTab: Tab,
        allowedTabSet: Set<Tab>,
        fallbackTab: Tab,
        policy: UserAccessPolicy?,
        onTabChanged: (Tab) -> Unit,
    ) {
        if (currentTab !in allowedTabSet) {
            stack.clear()
            onTabChanged(fallbackTab)
            openArea = null
        } else if (openArea != null && !UserAccessControl.isAreaAllowed(openArea!!, policy)) {
            openArea = null
        }
    }

    fun navigateTo(
        currentTab: Tab,
        currentSettingsOpen: Boolean,
        newTab: Tab,
        newArea: String? = null,
        newSettings: Boolean = false,
        allowedTabSet: Set<Tab>,
        fallbackTab: Tab,
        policy: UserAccessPolicy?,
        onApplyState: (nextTab: Tab, nextSettings: Boolean, resetSettingsCategory: Boolean) -> Unit,
    ) {
        if (!newSettings && newTab !in allowedTabSet) return
        if (newArea != null && !UserAccessControl.isAreaAllowed(newArea, policy)) return
        val cur = NavEntry(currentTab, openArea, currentSettingsOpen)
        val next = NavEntry(newTab, newArea, newSettings)
        if (cur == next) return
        if (newTab == fallbackTab && newArea == null && !newSettings) {
            stack.clear()
        } else {
            stack.add(cur)
            while (stack.size > maxHistorySize) stack.removeAt(0)
        }
        openArea = newArea
        onApplyState(newTab, newSettings, newSettings != currentSettingsOpen)
    }

    fun navigateBack(
        currentSettingsOpen: Boolean,
        currentSettingsCategory: String,
        allowedTabSet: Set<Tab>,
        fallbackTab: Tab,
        policy: UserAccessPolicy?,
        onCloseSettingsSubpage: () -> Unit,
        onApplyState: (nextTab: Tab, nextSettings: Boolean) -> Unit,
    ) {
        if (currentSettingsOpen && currentSettingsCategory != "hub") {
            onCloseSettingsSubpage()
            return
        }
        if (stack.isNotEmpty()) {
            val prev = stack.removeAt(stack.lastIndex)
            val resolvedTab = if (prev.tab in allowedTabSet) prev.tab else fallbackTab
            openArea = prev.area?.takeIf { UserAccessControl.isAreaAllowed(it, policy) }
            onApplyState(resolvedTab, prev.settings)
        } else {
            openArea = null
            onApplyState(fallbackTab, false)
        }
    }

    fun clearToHome(onApplyHome: () -> Unit) {
        openArea = null
        stack.clear()
        onApplyHome()
    }
}
