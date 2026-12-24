package com.houseconsole.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bathtub
import androidx.compose.material.icons.filled.Bed
import androidx.compose.material.icons.filled.Chair
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Deck
import androidx.compose.material.icons.filled.Kitchen
import androidx.compose.material.icons.filled.LocalLaundryService
import androidx.compose.material.icons.filled.Pool
import androidx.compose.material.icons.filled.Shower
import androidx.compose.material.icons.filled.SingleBed
import androidx.compose.material.icons.filled.Stairs
import androidx.compose.material.icons.filled.Weekend
import androidx.compose.material.icons.filled.Yard
import androidx.compose.material.icons.outlined.Home
import androidx.compose.ui.graphics.vector.ImageVector

/** HA's mdi icon names (areas' icons) to the nearest Material icon. */
object Mdi {
    fun of(name: String?): ImageVector = if (MdiIcons.has(name)) MdiIcons.of(name) else when (name?.removePrefix("mdi:")) {
        "bed", "bed-king", "bed-queen", "bed-double", "bed-outline", "bed-king-outline" -> Icons.Filled.Bed
        "bed-single", "bed-single-outline", "bunk-bed" -> Icons.Filled.SingleBed
        "bathtub", "bathtub-outline", "bath" -> Icons.Filled.Bathtub
        "shower", "shower-head" -> Icons.Filled.Shower
        "fridge", "fridge-outline", "stove", "chef-hat", "silverware-fork-knife" -> Icons.Filled.Kitchen
        "washing-machine", "tumble-dryer" -> Icons.Filled.LocalLaundryService
        "pool", "swim" -> Icons.Filled.Pool
        "sofa", "sofa-outline", "television" -> Icons.Filled.Weekend
        "desk", "desktop-classic", "monitor", "laptop", "desktop-tower-monitor" -> Icons.Filled.Computer
        "stairs", "stairs-up", "stairs-down" -> Icons.Filled.Stairs
        "table-chair", "chair-rolling", "seat" -> Icons.Filled.Chair
        "flower", "tree", "grass", "flower-outline" -> Icons.Filled.Yard
        "deck", "balcony" -> Icons.Filled.Deck
        else -> Icons.Outlined.Home
    }
}
