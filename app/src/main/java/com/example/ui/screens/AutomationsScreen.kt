package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AutomationConfig
import com.example.data.AutomationMode
import com.example.data.AutomationPreset
import com.example.data.AutomationStepItem
import com.example.data.CtaBucketType
import com.example.stealth.DevicePoolFilter
import com.example.ui.components.AutoPilotCard
import com.example.ui.components.GradientBannerButton
import com.example.ui.components.StatusBadge
import com.example.ui.theme.Amber
import com.example.ui.theme.Crimson
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.Emerald
import com.example.ui.theme.JetBrainsMono
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomationsScreen(
    config: AutomationConfig,
    presets: List<AutomationPreset>,
    uniqueDeviceCounter: Long,
    onUpdateConfig: ((AutomationConfig) -> AutomationConfig) -> Unit,
    onSyncRefreshFloor: () -> Unit,
    onApplyPreset: (AutomationPreset) -> Unit,
    onAddStep: (String, String, String, Boolean) -> Unit,
    onUpdateStep: (AutomationStepItem) -> Unit,
    onMoveStep: (Int, Int) -> Unit,
    onDeleteStep: (String) -> Unit,
    onToggleBucket: (CtaBucketType, Boolean) -> Unit,
    onAddBucketKeyword: (CtaBucketType, String) -> Boolean,
    onRemoveBucketKeyword: (CtaBucketType, String) -> Unit,
    onStartAutomation: () -> Unit,
) {
    var expandSteps by remember { mutableStateOf(true) }
    var expandCtaBuckets by remember { mutableStateOf(true) }
    var expandAdvanced by remember { mutableStateOf(false) }
    var showAddStepDialog by remember { mutableStateOf(false) }
    var editingStep by remember { mutableStateOf<AutomationStepItem?>(null) }
    var kwInputs by remember { mutableStateOf(mapOf<CtaBucketType, String>()) }

    val estCycleSec = remember(config) { config.estimateCycleSeconds() }
    val scrollPlusDwellSec = remember(config) { config.scrollPlusDwellSeconds() }
    val effScrollSec = remember(config) { config.effectiveScrollSeconds() }
    val effDwellSec = remember(config) { config.effectiveDwellSeconds() }
    val hasTimingConflict = config.refreshSeconds < scrollPlusDwellSec

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("automations_screen_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "New Automation",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                StatusBadge(text = "∞ $uniqueDeviceCounter Devices", color = CyanAccent)
            }
        }

        // Target URLs
        item {
            AutoPilotCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Link, contentDescription = null, tint = CyanAccent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Target URLs", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = config.targetUrlsRaw,
                    onValueChange = { raw -> onUpdateConfig { it.copy(targetUrlsRaw = raw) } },
                    placeholder = { Text("https://example.com\nhttps://site2.com") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("automation_urls_input"),
                    minLines = 3,
                    maxLines = 6,
                    supportingText = { Text("Comma or newline separated") },
                )
            }
        }

        // Quick Presets (5 editable presets)
        item {
            Column {
                Text("Quick Presets", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = config.mode == preset.mode,
                            onClick = { onApplyPreset(preset) },
                            label = { Text(preset.name, maxLines = 1) },
                        )
                    }
                }
            }
        }

        // 6 Modes incl. multiline Custom JS
        item {
            AutoPilotCard {
                Text("Mode (6 Engines)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AutomationMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.mode == mode,
                            onClick = { onUpdateConfig { it.copy(mode = mode) } },
                            label = { Text(mode.label) },
                        )
                    }
                }
                AnimatedVisibility(visible = config.mode == AutomationMode.CUSTOM_JS) {
                    Column {
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = config.customJs,
                            onValueChange = { js -> onUpdateConfig { it.copy(customJs = js) } },
                            label = { Text("Custom JavaScript (runs after document_start)") },
                            minLines = 4,
                            maxLines = 8,
                            textStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        // CTA Buckets Guaranteed Auto-Click (EN + বাংলা + Custom Keywords!)
        item {
            AutoPilotCard(borderColor = Emerald.copy(alpha = 0.55f)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clickable { expandCtaBuckets = !expandCtaBuckets }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.TouchApp, contentDescription = null, tint = Emerald)
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("CTA Buckets Auto-Click (EN + বাংলা)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Scans Light DOM, Shadow DOM, iframes & SPA updates",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        if (expandCtaBuckets) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = "Toggle CTA Buckets",
                    )
                }

                AnimatedVisibility(visible = expandCtaBuckets) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
                        config.ctaBuckets.forEach { bucket ->
                            key(bucket.type) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(modifier = Modifier.padding(12.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    bucket.type.title,
                                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                                                )
                                                Text(
                                                    "${bucket.allActiveKeywords().size} active phrases",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (bucket.enabled) Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Switch(
                                                checked = bucket.enabled,
                                                onCheckedChange = { onToggleBucket(bucket.type, it) },
                                                modifier = Modifier.testTag("cta_bucket_switch_${bucket.type.name.lowercase()}"),
                                            )
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            bucket.type.defaultKeywords.joinToString(", "),
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        if (bucket.customKeywords.isNotEmpty()) {
                                            Spacer(Modifier.height(6.dp))
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                bucket.customKeywords.forEach { kw ->
                                                    Surface(
                                                        shape = RoundedCornerShape(50),
                                                        color = ElectricBlue.copy(alpha = 0.18f),
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            modifier = Modifier
                                                                .minimumInteractiveComponentSize()
                                                                .clickable { onRemoveBucketKeyword(bucket.type, kw) }
                                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                                        ) {
                                                            Text(kw, style = MaterialTheme.typography.labelSmall, color = CyanAccent)
                                                            Spacer(Modifier.width(4.dp))
                                                            Icon(Icons.Filled.Close, contentDescription = "Remove keyword", tint = CyanAccent, modifier = Modifier.size(14.dp))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        Spacer(Modifier.height(8.dp))
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            val inputVal = kwInputs[bucket.type].orEmpty()
                                            OutlinedTextField(
                                                value = inputVal,
                                                onValueChange = { v -> kwInputs = kwInputs + (bucket.type to v) },
                                                placeholder = { Text("Add custom button text...") },
                                                singleLine = true,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("cta_input_${bucket.type.name.lowercase()}"),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            IconButton(
                                                onClick = {
                                                    val added = onAddBucketKeyword(bucket.type, inputVal)
                                                    if (added) {
                                                        kwInputs = kwInputs + (bucket.type to "")
                                                    }
                                                },
                                                modifier = Modifier.testTag("cta_add_btn_${bucket.type.name.lowercase()}"),
                                            ) {
                                                Icon(Icons.Filled.Add, contentDescription = "Add keyword", tint = Emerald)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        ToggleRow("Checkout Safety Guard (blocks pay/delete/logout)", config.checkoutSafetyGuard) { v ->
                            onUpdateConfig { it.copy(checkoutSafetyGuard = v) }
                        }
                    }
                }
            }
        }

        // Customize Steps Builder (Tappable to edit + enable/disable + reorder + delete)
        item {
            AutoPilotCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clickable { expandSteps = !expandSteps },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Customize Steps (${config.steps.count { it.enabled }}/${config.steps.size})",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = { showAddStepDialog = true },
                        modifier = Modifier.testTag("add_step_btn"),
                    ) { Text("+ Add Step", color = CyanAccent) }
                    Icon(if (expandSteps) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
                }
                AnimatedVisibility(visible = expandSteps) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        Text(
                            "Tap any step to customize wait/dwell duration, keywords, or toggle active state.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        config.steps.forEachIndexed { idx, step ->
                            key(step.id) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        1.dp,
                                        if (step.enabled) ElectricBlue.copy(alpha = 0.28f)
                                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .alpha(if (step.enabled) 1f else 0.55f)
                                        .testTag("step_card_${step.id}")
                                        .clickable { editingStep = step },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        StatusBadge("${idx + 1}", if (step.enabled) ElectricBlue else Amber)
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(step.label, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold))
                                            Text(
                                                "${step.action}${if (step.param.isNotEmpty()) " • ${step.param}" else ""}${if (!step.enabled) " • Disabled" else if (step.optional) " (opt)" else ""}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        IconButton(onClick = { editingStep = step }) {
                                            Icon(Icons.Filled.Edit, contentDescription = "Edit step", tint = CyanAccent, modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onMoveStep(idx, -1) }) {
                                            Icon(Icons.Filled.ArrowUpward, contentDescription = "Move up", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onMoveStep(idx, 1) }) {
                                            Icon(Icons.Filled.ArrowDownward, contentDescription = "Move down", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onDeleteStep(step.id) }) {
                                            Icon(Icons.Filled.Delete, contentDescription = "Delete step", tint = Crimson, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Tabs 1-100, Concurrent Pool 1-100, Refresh, Scroll & Dwell (Two-Way Synced!)
        item {
            AutoPilotCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Tabs, Pool & Timing", style = MaterialTheme.typography.titleMedium)
                    StatusBadge(text = "Cycle ~${estCycleSec}s", color = if (hasTimingConflict) Amber else Emerald)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Estimated Cycle Time: ~${estCycleSec}s (Scroll ${effScrollSec}s + Dwell ${effDwellSec}s + step overhead)",
                    style = MaterialTheme.typography.labelSmall,
                    color = CyanAccent,
                )

                if (hasTimingConflict) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Amber.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Amber.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Warning, contentDescription = null, tint = Amber, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Refresh (${config.refreshSeconds}s) < Scroll + Dwell (${scrollPlusDwellSec}s). Refresh pauses safely until steps finish.",
                                style = MaterialTheme.typography.labelSmall,
                                color = Amber,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(6.dp))
                            OutlinedButton(onClick = onSyncRefreshFloor) {
                                Text("Sync ${estCycleSec}s", maxLines = 1)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                SliderRow("Total Tabs (1–100)", config.tabCount, 1f..100f) { v ->
                    onUpdateConfig {
                        val clampedTabs = v.coerceIn(1, 100)
                        it.copy(
                            tabCount = clampedTabs,
                            concurrentPool = minOf(it.concurrentPool, clampedTabs).coerceIn(1, 100),
                        )
                    }
                }
                SliderRow("Concurrent Pool (1–100)", config.concurrentPool, 1f..100f) { v ->
                    onUpdateConfig {
                        val clampedPool = v.coerceIn(1, 100)
                        it.copy(
                            concurrentPool = clampedPool,
                            tabCount = maxOf(it.tabCount, clampedPool).coerceIn(1, 100),
                        )
                    }
                }
                AnimatedVisibility(visible = config.concurrentPool > 12) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Amber.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Amber.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 6.dp)
                            .testTag("high_pool_ram_hint"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.Warning,
                                contentDescription = "High RAM usage warning",
                                tint = Amber,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "High RAM usage (>12 tabs may slow down or reload background WebViews)",
                                style = MaterialTheme.typography.labelSmall,
                                color = Amber,
                            )
                        }
                    }
                }
                SliderRow("Refresh Interval (s)", config.refreshSeconds, 10f..420f) { v ->
                    onUpdateConfig { it.copy(refreshSeconds = v) }
                }
                SliderRow("Scroll Duration (s)", config.scrollSeconds, 3f..60f) { v ->
                    onUpdateConfig { it.copy(scrollSeconds = v) }
                }
                SliderRow("Dwell Time (s)", config.dwellSeconds, 5f..300f) { v ->
                    onUpdateConfig { it.copy(dwellSeconds = v) }
                }
                ToggleRow("Auto-sync Refresh >= Cycle floor", config.autoSyncRefreshFloor) { v ->
                    onUpdateConfig { it.copy(autoSyncRefreshFloor = v) }
                }
                SliderRow("Rounds Limit (0 = Unlimited)", config.roundsLimit, 0f..50f) { v ->
                    onUpdateConfig { it.copy(roundsLimit = v) }
                }
                SliderRow("Time Limit Min (0 = Unlimited)", config.timeLimitMinutes, 0f..120f) { v ->
                    onUpdateConfig { it.copy(timeLimitMinutes = v) }
                }
            }
        }

        // Unlimited 2026 Device Pool Chips
        item {
            AutoPilotCard {
                Text("Unlimited 2026 Device Pool (Dec 2026)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Win 10/11/8.1 (Chrome/Edge 154–159, FF 158–162) • macOS 15/26/27 • iOS 26/27 frozen 18_7 Safari • Non-consecutive Android",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DevicePoolFilter.entries.forEach { pool ->
                        FilterChip(
                            selected = config.devicePoolFilter == pool,
                            onClick = { onUpdateConfig { it.copy(devicePoolFilter = pool) } },
                            label = { Text(pool.label) },
                        )
                    }
                }
            }
        }

        // Privacy & Isolation Switches
        item {
            AutoPilotCard {
                Text("20-Layer Isolation Controls", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                ToggleRow("Keep Page Visible (visibilityState='visible')", config.keepPageVisible) { v ->
                    onUpdateConfig { it.copy(keepPageVisible = v) }
                }
                ToggleRow("Canvas / Audio Hash Isolation (per-round seed)", config.canvasAudioNoiseEnabled) { v ->
                    onUpdateConfig { it.copy(canvasAudioNoiseEnabled = v) }
                }
                ToggleRow("Block Widevine DRM Probe", config.blockWidevineDrm) { v ->
                    onUpdateConfig { it.copy(blockWidevineDrm = v) }
                }
                ToggleRow("Strict Full-Round Barrier Wipe", config.strictFullRoundBarrierWipe) { v ->
                    onUpdateConfig { it.copy(strictFullRoundBarrierWipe = v) }
                }
                ToggleRow("Auto-Rotate Proxy IP per Round", config.autoRotateOnRound) { v ->
                    onUpdateConfig { it.copy(autoRotateOnRound = v) }
                }
            }
        }

        // Collapsible Advanced Settings
        item {
            AutoPilotCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clickable { expandAdvanced = !expandAdvanced }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Advanced Security & Root", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Icon(if (expandAdvanced) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
                }
                AnimatedVisibility(visible = expandAdvanced) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 6.dp)) {
                        ToggleRow("Strict Kill Switch (fail-closed)", config.strictKillSwitch) { v ->
                            onUpdateConfig { it.copy(strictKillSwitch = v) }
                        }
                        ToggleRow("Block Home Country IP (BD)", config.blockHomeCountry) { v ->
                            onUpdateConfig { it.copy(blockHomeCountry = v) }
                        }
                        ToggleRow("Pause on Captcha / Turnstile", config.pauseOnCaptcha) { v ->
                            onUpdateConfig { it.copy(pauseOnCaptcha = v) }
                        }
                        ToggleRow("Block Mixed Content (HTTP in HTTPS)", config.mixedContentBlock) { v ->
                            onUpdateConfig { it.copy(mixedContentBlock = v) }
                        }
                        ToggleRow("Low-Memory Auto-Pause", config.lowMemoryPause) { v ->
                            onUpdateConfig { it.copy(lowMemoryPause = v) }
                        }
                        ToggleRow("Root System Timezone Sync (UID 0)", config.rootSystemTzSync) { v ->
                            onUpdateConfig { it.copy(rootSystemTzSync = v) }
                        }
                        ToggleRow("Root iptables Firewall Kill Switch (UID 0)", config.rootFirewallKillSwitch) { v ->
                            onUpdateConfig { it.copy(rootFirewallKillSwitch = v) }
                        }
                    }
                }
            }
        }

        // Start CTA Button
        item {
            GradientBannerButton(
                text = "▶ Start Automation (${config.tabCount} Tabs)",
                onClick = onStartAutomation,
                modifier = Modifier.testTag("start_automation_btn"),
            )
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showAddStepDialog) {
        StepEditorDialog(
            title = "Add Automation Step",
            confirmText = "Add",
            initialStep = AutomationStepItem(
                id = "",
                action = "Wait",
                label = "Custom Dwell Wait",
                param = "60s",
                optional = false,
                enabled = true,
            ),
            onDismiss = { showAddStepDialog = false },
            onSave = { step ->
                onAddStep(step.action, step.label, step.param, step.optional)
                showAddStepDialog = false
            },
        )
    }

    editingStep?.let { targetStep ->
        StepEditorDialog(
            title = "Edit Automation Step",
            confirmText = "Save",
            initialStep = targetStep,
            onDismiss = { editingStep = null },
            onSave = { updated ->
                onUpdateStep(updated)
                editingStep = null
            },
        )
    }
}

@Composable
private fun SliderRow(label: String, value: Int, range: ClosedFloatingPointRange<Float>, onChange: (Int) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(value.toString(), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = CyanAccent)
        }
        Slider(
            value = value.toFloat().coerceIn(range.start, range.endInclusive),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = range,
        )
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onToggle)
    }
}

@Composable
private fun StepEditorDialog(
    title: String,
    confirmText: String,
    initialStep: AutomationStepItem,
    onDismiss: () -> Unit,
    onSave: (AutomationStepItem) -> Unit,
) {
    var action by remember(initialStep.id) { mutableStateOf(initialStep.action) }
    var label by remember(initialStep.id) { mutableStateOf(initialStep.label) }
    var param by remember(initialStep.id) { mutableStateOf(initialStep.param) }
    var optional by remember(initialStep.id) { mutableStateOf(initialStep.optional) }
    var enabled by remember(initialStep.id) { mutableStateOf(initialStep.enabled) }

    val actions = listOf("Open URL", "Scroll", "Click CTA", "Wait", "Extract Data", "Custom JS")
    val durationPresets = listOf("5s", "30s", "60s", "120s", "180s")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    actions.forEach { a ->
                        FilterChip(
                            selected = action == a,
                            onClick = { action = a },
                            label = { Text(a) },
                        )
                    }
                }
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Step Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (action == "Wait" || action == "Scroll") {
                    Text("Quick Duration Presets", style = MaterialTheme.typography.labelSmall, color = CyanAccent)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        durationPresets.forEach { preset ->
                            FilterChip(
                                selected = param.trim().equals(preset, ignoreCase = true),
                                onClick = { param = preset },
                                label = { Text(preset) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = param,
                    onValueChange = { param = it },
                    label = {
                        Text(
                            when (action) {
                                "Wait", "Scroll" -> "Duration (e.g. 60s)"
                                "Open URL" -> "Override URL (blank = Target URLs)"
                                "Click CTA" -> "Extra Keywords (comma-separated)"
                                "Custom JS" -> "JS Snippet (blank = Mode JS)"
                                else -> "Target Fields / Param"
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                ToggleRow("Step enabled", enabled) { enabled = it }
                ToggleRow("Optional step", optional) { optional = it }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        initialStep.copy(
                            action = action,
                            label = label,
                            param = param,
                            optional = optional,
                            enabled = enabled,
                        ),
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
            ) { Text(confirmText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
