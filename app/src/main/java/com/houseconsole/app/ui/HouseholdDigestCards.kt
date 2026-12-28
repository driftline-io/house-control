package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.BatteryWatchEntry
import com.houseconsole.app.core.FrontDoorVisit
import com.houseconsole.app.core.PowerBreakdownSummary
import com.houseconsole.app.core.SecurityReadinessReport
import com.houseconsole.app.core.SecuritySensorSnapshot
import com.houseconsole.app.core.UpkeepTask
import com.houseconsole.app.core.WasteBin

/**
 * #3.1 / #4.1 / #7.1 Unified "Home Today" Household Health surface combining Security Readiness,
 * Waste Collection, Low-Battery Watch, Maintenance Log, and Front Door Visits.
 */
@Composable
fun HouseholdReadyCheckSection(
    securityReport: SecurityReadinessReport,
    wasteBins: List<WasteBin>,
    lowBatteries: List<BatteryWatchEntry>,
    upkeepTasks: List<UpkeepTask>,
    visits: List<FrontDoorVisit>,
    onUpdateUpkeep: (List<UpkeepTask>) -> Unit,
    onActionSecurity: ((SecuritySensorSnapshot) -> Unit)? = null,
    onMapWasteSensors: (() -> Unit)? = null,
    onOpenVisit: ((FrontDoorVisit) -> Unit)? = null,
    energySummary: PowerBreakdownSummary? = null,
    energyRatePerKwh: Double = 0.30,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SecurityReadinessCard(report = securityReport, onActionItem = onActionSecurity)
        EmergencyRehearsalCard()
        if (energySummary != null) {
            RoomEnergyInsightsCard(energySummary, ratePerKwh = energyRatePerKwh)
        }
        if (wasteBins.isNotEmpty() || onMapWasteSensors != null) {
            WasteCollectionCard(bins = wasteBins, onMapSensors = onMapWasteSensors)
        }
        if (lowBatteries.isNotEmpty()) {
            LowBatteryWatchCard(entries = lowBatteries)
        }
        MaintenanceLogCard(tasks = upkeepTasks, onUpdateTasks = onUpdateUpkeep)
        if (visits.isNotEmpty()) {
            FrontDoorVisitsCard(visits = visits, onOpenVisit = onOpenVisit)
        }
    }
}
