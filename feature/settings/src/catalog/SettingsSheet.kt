package com.masfana.fanacumik.catalog

import com.masfana.fanacumik.app.rememberNotice
import kotlinx.coroutines.flow.Flow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.masfana.fanacumik.app.AppIcons
import com.masfana.fanacumik.data.DnsProvider
import com.masfana.fanacumik.data.MAX_DNS_ENDPOINTS
import com.masfana.fanacumik.data.parseDnsEndpoints
import com.masfana.fanacumik.design.FanaBottomSheet
import com.masfana.fanacumik.design.FanaConfirmDialog
import com.masfana.fanacumik.design.SettingChipRow
import com.masfana.fanacumik.design.SettingStepperRow
import com.masfana.fanacumik.design.SettingToggleRow
import com.masfana.fanacumik.design.SettingsSection
import com.masfana.fanacumik.reader.ImageScaleType
import com.masfana.fanacumik.reader.ReaderMode
import com.masfana.fanacumik.reader.ReaderSettings
import com.masfana.fanacumik.vm.SettingsSheetUiState

@Composable
fun SettingsSheet(
    sheetState: SettingsSheetUiState,
    notices: Flow<String>,
    settings: ReaderSettings,
    readerMode: ReaderMode,
    isAndroid: Boolean,
    supportsCustomDns: Boolean,
    onDismiss: () -> Unit,
    onAutoNextChange: (Boolean) -> Unit,
    onPrefetchChange: (Boolean) -> Unit,
    onAutoScrollSecondsChange: (Int) -> Unit,
    onAutoHideChange: (Boolean) -> Unit,
    onReduceMotionChange: (Boolean) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
    onFullscreenChange: (Boolean) -> Unit,
    onReaderModeChange: (ReaderMode) -> Unit,
    onImageScaleTypeChange: (ImageScaleType) -> Unit = {},
    onClearCaches: () -> Unit,
    onCacheEnabledChange: (Boolean) -> Unit = {},
    onMaxCacheSizeMbChange: (Int) -> Unit = {},
    onDataSaverChange: (Boolean) -> Unit = {},
    onClearCacheOnCloseChange: (Boolean) -> Unit = {},
    onOpenCacheManager: () -> Unit = {},
    onDnsEnabledChange: (Boolean) -> Unit = {},
    onDnsProviderChange: (DnsProvider) -> Unit = {},
    onDnsCustomEndpointsChange: (List<String>) -> Unit = {},
) {
    if (!sheetState.open) return
    val cacheFeedback = rememberNotice(notices)
    var confirmClearCache by remember { mutableStateOf(false) }

    val speedUnitLabel = when {
        !sheetState.showPerMangaMode -> "Seconds per page or screen"
        readerMode == ReaderMode.WEBTOON -> "Seconds per screen"
        else -> "Seconds per page"
    }
    val focusManager = LocalFocusManager.current
    var speedInput by remember { mutableStateOf(settings.autoScrollSeconds.toString()) }
    var speedFieldFocused by remember { mutableStateOf(false) }
    LaunchedEffect(settings.autoScrollSeconds) {
        if (speedInput.toIntOrNull() != settings.autoScrollSeconds) {
            speedInput = settings.autoScrollSeconds.toString()
        }
    }
    fun commitSpeedInput() {
        val parsed = speedInput.toIntOrNull()
        if (parsed != null) {
            val clamped = parsed.coerceIn(
                ReaderSettings.AUTO_SCROLL_MIN_SECONDS,
                ReaderSettings.AUTO_SCROLL_MAX_SECONDS,
            )
            speedInput = clamped.toString()
            if (clamped != settings.autoScrollSeconds) onAutoScrollSecondsChange(clamped)
        } else {
            speedInput = settings.autoScrollSeconds.toString()
        }
    }
    var cacheSizeInput by remember { mutableStateOf(settings.maxCacheSizeMb.toString()) }
    var cacheSizeFocused by remember { mutableStateOf(false) }
    LaunchedEffect(settings.maxCacheSizeMb) {
        if (cacheSizeInput.toIntOrNull() != settings.maxCacheSizeMb) {
            cacheSizeInput = settings.maxCacheSizeMb.toString()
        }
    }
    fun commitCacheSizeInput() {
        val parsed = cacheSizeInput.toIntOrNull()
        if (parsed != null) {
            val clamped = parsed.coerceIn(
                ReaderSettings.MAX_CACHE_SIZE_MIN_MB,
                ReaderSettings.MAX_CACHE_SIZE_MAX_MB,
            )
            cacheSizeInput = clamped.toString()
            if (clamped != settings.maxCacheSizeMb) onMaxCacheSizeMbChange(clamped)
        } else {
            cacheSizeInput = settings.maxCacheSizeMb.toString()
        }
    }
    var dnsEndpointsInput by remember { mutableStateOf(settings.dnsCustomEndpoints.joinToString("\n")) }
    var dnsEndpointsFocused by remember { mutableStateOf(false) }
    LaunchedEffect(settings.dnsCustomEndpoints) {
        if (parseDnsEndpoints(dnsEndpointsInput) != settings.dnsCustomEndpoints) {
            dnsEndpointsInput = settings.dnsCustomEndpoints.joinToString("\n")
        }
    }
    fun commitDnsEndpointsInput() {
        val parsed = parseDnsEndpoints(dnsEndpointsInput)
        dnsEndpointsInput = parsed.joinToString("\n")
        if (parsed != settings.dnsCustomEndpoints) {
            onDnsCustomEndpointsChange(parsed)
        }
    }

    FanaBottomSheet(onDismiss = onDismiss, expand = true) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().widthIn(max = 600.dp),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header", contentType = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Settings", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                        Text("Done")
                    }
                }
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outlineVariant)
            }

            if (sheetState.showPerMangaMode) {
                item(key = "reading_mode", contentType = "reading_mode") {
                    SettingsSection("Reading mode (this manga)") {
                        SettingChipRow(
                            choices = ReaderMode.entries,
                            selected = readerMode,
                            label = { it.label },
                            onSelect = { onReaderModeChange(it) },
                        )
                    }
                }
            }

            item(key = "reading", contentType = "reading") {
                SettingsSection("Reading") {
                    SettingToggleRow(
                        "Auto-next chapter",
                        "Advance automatically when a chapter ends",
                        settings.autoNext,
                        onAutoNextChange
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("Auto-scroll speed", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = speedUnitLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    SettingChipRow(
                        choices = ReaderSettings.AUTO_SCROLL_CHOICES,
                        selected = settings.autoScrollSeconds,
                        label = { "${it}s" },
                        onSelect = { onAutoScrollSecondsChange(it) },
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SettingStepperRow(
                            value = settings.autoScrollSeconds,
                            valueRange = ReaderSettings.AUTO_SCROLL_MIN_SECONDS..ReaderSettings.AUTO_SCROLL_MAX_SECONDS,
                            step = 1,
                            onValueChange = onAutoScrollSecondsChange,
                            decreaseDescription = "Decrease auto-scroll seconds",
                            increaseDescription = "Increase auto-scroll seconds",
                        )
                        OutlinedTextField(
                            value = speedInput,
                            onValueChange = { raw ->
                                val digits = raw.filter { it.isDigit() }
                                speedInput = digits
                                val parsed = digits.toIntOrNull()
                                if (parsed != null &&
                                    parsed in ReaderSettings.AUTO_SCROLL_MIN_SECONDS..ReaderSettings.AUTO_SCROLL_MAX_SECONDS &&
                                    parsed != settings.autoScrollSeconds
                                ) {
                                    onAutoScrollSecondsChange(parsed)
                                }
                            },
                            singleLine = true,
                            suffix = { Text("s") },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    commitSpeedInput()
                                    focusManager.clearFocus()
                                },
                            ),
                            modifier = Modifier
                                .width(96.dp)
                                .onFocusChanged { focusState ->
                                    if (speedFieldFocused && !focusState.isFocused) commitSpeedInput()
                                    speedFieldFocused = focusState.isFocused
                                }
                                .semantics { contentDescription = "Auto-scroll seconds" },
                        )
                    }
                }
            }

            item(key = "display_motion", contentType = "display_motion") {
                SettingsSection("Display & Motion") {
                    SettingToggleRow(
                        "Auto-hide controls",
                        "Hide reader bars during reading",
                        settings.autoHideControls,
                        onAutoHideChange
                    )
                    SettingToggleRow(
                        "Fullscreen",
                        "Hide system bars or window chrome while reading",
                        settings.fullscreen,
                        onFullscreenChange
                    )
                    SettingToggleRow(
                        "Reduce motion",
                        "Disable transition and chrome animations",
                        settings.reduceMotion,
                        onReduceMotionChange
                    )
                    if (isAndroid) {
                        SettingToggleRow(
                            "Keep screen on",
                            "Keep display awake while reading",
                            settings.keepScreenOn,
                            onKeepScreenOnChange
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    val pageFitApplies = readerMode != ReaderMode.WEBTOON
                    Text("Page fit", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = if (pageFitApplies) "How paged pages fill the screen" else "Paged modes only",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    SettingChipRow(
                        choices = ImageScaleType.entries,
                        selected = settings.imageScaleType,
                        label = { it.label },
                        onSelect = { onImageScaleTypeChange(it) },
                        enabled = pageFitApplies,
                    )
                }
            }

            item(key = "storage_network", contentType = "storage_network") {
                SettingsSection("Storage & Network") {
                    Text("Load ahead", style = MaterialTheme.typography.bodyLarge)
                    val loadAhead = when {
                        !settings.prefetch -> 0
                        settings.dataSaver -> 1
                        else -> 2
                    }
                    Spacer(Modifier.height(6.dp))
                    SettingChipRow(
                        choices = listOf(0, 1, 2),
                        selected = loadAhead,
                        label = { choice ->
                            when (choice) {
                                0 -> "Off"
                                1 -> "1 screen"
                                else -> "Full"
                            }
                        },
                        onSelect = { choice ->
                            when (choice) {
                                0 -> onPrefetchChange(false)
                                1 -> {
                                    onPrefetchChange(true)
                                    onDataSaverChange(true)
                                }
                                else -> {
                                    onPrefetchChange(true)
                                    onDataSaverChange(false)
                                }
                            }
                        },
                    )
                    Text(
                        text = when (loadAhead) {
                            0 -> "Loads only the pages on screen."
                            1 -> "Loads one screen above and below; nothing else is downloaded."
                            else -> "Loads two screens below and downloads the rest of the chapter; with Auto-next chapter it does the same for the next one."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SettingToggleRow(
                        "Auto-cache",
                        "Automatically cache read pages, covers, and API data on disk",
                        settings.cacheEnabled,
                        onCacheEnabledChange
                    )
                    SettingToggleRow(
                        "Clear auto-cache on close",
                        "Clear temporary pages, covers, and API cache on exit; keep saved chapters",
                        settings.clearCacheOnClose,
                        onClearCacheOnCloseChange,
                        enabled = settings.cacheEnabled,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("Max auto-cache size", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = "Temporary cache limit; saved chapters are not counted",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    SettingChipRow(
                        choices = ReaderSettings.MAX_CACHE_SIZE_CHOICES,
                        selected = settings.maxCacheSizeMb,
                        label = { "$it MB" },
                        onSelect = { onMaxCacheSizeMbChange(it) },
                        enabled = settings.cacheEnabled,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SettingStepperRow(
                            value = settings.maxCacheSizeMb,
                            valueRange = ReaderSettings.MAX_CACHE_SIZE_MIN_MB..ReaderSettings.MAX_CACHE_SIZE_MAX_MB,
                            step = 32,
                            onValueChange = onMaxCacheSizeMbChange,
                            decreaseDescription = "Decrease max cache size",
                            increaseDescription = "Increase max cache size",
                            enabled = settings.cacheEnabled,
                        )
                        OutlinedTextField(
                            value = cacheSizeInput,
                            onValueChange = { raw ->
                                val digits = raw.filter { it.isDigit() }
                                cacheSizeInput = digits
                                val parsed = digits.toIntOrNull()
                                if (parsed != null &&
                                    parsed in ReaderSettings.MAX_CACHE_SIZE_MIN_MB..ReaderSettings.MAX_CACHE_SIZE_MAX_MB &&
                                    parsed != settings.maxCacheSizeMb
                                ) {
                                    onMaxCacheSizeMbChange(parsed)
                                }
                            },
                            singleLine = true,
                            enabled = settings.cacheEnabled,
                            suffix = { Text("MB") },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    commitCacheSizeInput()
                                    focusManager.clearFocus()
                                },
                            ),
                            modifier = Modifier
                                .width(96.dp)
                                .onFocusChanged { focusState ->
                                    if (cacheSizeFocused && !focusState.isFocused) commitCacheSizeInput()
                                    cacheSizeFocused = focusState.isFocused
                                }
                                .semantics { contentDescription = "Max auto-cache size in MB" },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .clickable(onClick = onOpenCacheManager)
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Manage storage & cache", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = sheetState.cacheSizeBytes?.let { formatBytes(it) }
                                    ?: "Inspect saved chapters, auto-cached pages, covers, and API cache",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = onOpenCacheManager,
                            modifier = Modifier.height(48.dp),
                        ) {
                            Icon(
                                imageVector = AppIcons.Storage,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Manage")
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("Clear auto-cache", style = MaterialTheme.typography.bodyLarge)
                            val sizeText = if (sheetState.cacheSizeBytes != null) {
                                "Removes cached pages, covers, and API data; keeps saved chapters"
                            } else {
                                "Calculating cache size…"
                            }
                            Text(
                                text = sizeText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = { confirmClearCache = true },
                            enabled = !sheetState.clearingCache,
                            modifier = Modifier.height(48.dp),
                        ) {
                            Text(if (sheetState.clearingCache) "Clearing…" else "Clear")
                        }
                    }
                    cacheFeedback?.let { feedback ->
                        Text(
                            text = feedback,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }

            if (supportsCustomDns) {
                item(key = "dns", contentType = "dns") {
                    SettingsSection("DNS") {
                        SettingToggleRow(
                            "Custom DNS (DoH)",
                            "Resolve the API and image hosts over HTTPS DNS instead of the device resolver",
                            settings.dnsEnabled,
                            onDnsEnabledChange,
                        )
                        if (settings.dnsEnabled) {
                            Spacer(Modifier.height(4.dp))
                            Text("Provider", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = "Cloudflare endpoints are IP literals, so they work even when the device resolver is broken; every provider falls back to the device resolver when unreachable",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(6.dp))
                            SettingChipRow(
                                choices = DnsProvider.entries,
                                selected = settings.dnsProvider,
                                label = { it.label },
                                onSelect = { onDnsProviderChange(it) },
                            )
                            Spacer(Modifier.height(8.dp))
                            if (settings.dnsProvider == DnsProvider.CUSTOM) {
                                val currentInput = rememberUpdatedState(dnsEndpointsInput)
                                val savedEndpoints = rememberUpdatedState(settings.dnsCustomEndpoints)
                                val saveEndpoints = rememberUpdatedState(onDnsCustomEndpointsChange)
                                // Closing the sheet, switching provider, or toggling DNS off while the
                                // field is focused must still keep what the user typed.
                                DisposableEffect(Unit) {
                                    onDispose {
                                        val parsed = parseDnsEndpoints(currentInput.value)
                                        if (parsed != savedEndpoints.value) saveEndpoints.value(parsed)
                                    }
                                }
                                OutlinedTextField(
                                    value = dnsEndpointsInput,
                                    onValueChange = { dnsEndpointsInput = it },
                                    label = { Text("DoH endpoints") },
                                    placeholder = { Text("https://dns.example/dns-query") },
                                    minLines = 2,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Uri,
                                        imeAction = ImeAction.Done,
                                    ),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            commitDnsEndpointsInput()
                                            focusManager.clearFocus()
                                        },
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { focusState ->
                                            if (dnsEndpointsFocused && !focusState.isFocused) {
                                                commitDnsEndpointsInput()
                                            }
                                            dnsEndpointsFocused = focusState.isFocused
                                        }
                                        .semantics { contentDescription = "Custom DoH endpoints" },
                                )
                                Text(
                                    text = "One URL per line, https only, up to $MAX_DNS_ENDPOINTS. Must answer Google/Cloudflare-style JSON DNS.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            } else {
                                Text(
                                    text = settings.dnsProvider.endpoints.joinToString(" · ") {
                                        it.removePrefix("https://").substringBefore("/")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClearCache) {
        FanaConfirmDialog(
            title = "Clear auto-cache?",
            message = "Removes auto-cached chapter pages, covers, and API responses. Saved offline chapters, reading history, and settings stay intact.",
            confirmLabel = "Clear",
            onDismiss = { confirmClearCache = false },
            onConfirm = onClearCaches,
        )
    }
}
