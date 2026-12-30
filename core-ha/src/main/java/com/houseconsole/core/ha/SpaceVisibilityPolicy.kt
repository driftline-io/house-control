package com.houseconsole.core.ha

/**
 * Auto-tucks empty `Vehicles` / `Energy` Spaces on first run for renters or car-free homes
 * so unused tabs stay out of primary navigation while remaining re-enableable in Customize Menu.
 * Never overrides a user who has explicitly saved a custom tab order or hidden set.
 */
object SpaceVisibilityPolicy {
    fun computeAutoHiddenSpaceNames(
        hasVehiclesOrGarage: Boolean,
        hasEnergyTelemetry: Boolean,
        userCustomizedMenu: Boolean,
    ): Set<String> {
        if (userCustomizedMenu) return emptySet()
        return buildSet {
            if (!hasVehiclesOrGarage) add("Cars")
            if (!hasEnergyTelemetry) add("Energy")
        }
    }
}
