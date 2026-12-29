package com.nuvix.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvix.app.ble.BleStatus
import com.nuvix.app.ble.ConnectionState
import com.nuvix.app.ble.EyeMode
import com.nuvix.app.ble.NuvixProtocol
import com.nuvix.app.data.SavedTextEntry
import com.nuvix.app.ui.theme.NuvixAccent
import com.nuvix.app.ui.theme.NuvixBackground
import com.nuvix.app.ui.theme.NuvixError
import com.nuvix.app.ui.theme.NuvixOutline
import com.nuvix.app.ui.theme.NuvixSuccess
import com.nuvix.app.ui.theme.NuvixSurface
import com.nuvix.app.ui.theme.NuvixSurfaceVariant
import com.nuvix.app.ui.theme.NuvixTextPrimary
import com.nuvix.app.ui.theme.NuvixTextSecondary
import com.nuvix.app.ui.theme.NuvixWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NuvixApp(
    viewModel: MainViewModel,
    onRequestConnect: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val bleStatus by viewModel.bleStatus.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    Scaffold(
        containerColor = NuvixBackground,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = NuvixBackground,
                    titleContentColor = NuvixTextPrimary
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(connectionColor(bleStatus.connectionState))
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "NUVIX",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleLarge
                        )
                    }
                },
                actions = {
                    if (bleStatus.connectionState == ConnectionState.CONNECTED) {
                        Box(
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(NuvixSurfaceVariant)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "MTU ${bleStatus.negotiatedMtu}",
                                style = MaterialTheme.typography.labelSmall,
                                color = NuvixAccent
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                ConnectionCard(
                    bleStatus = bleStatus,
                    onConnectClick = onRequestConnect,
                    onDisconnectClick = { viewModel.disconnect() },
                    onAutoReconnectChange = { viewModel.toggleAutoReconnect(it) }
                )
            }

            if (!bleStatus.lastError.isNullOrBlank()) {
                item {
                    ErrorBanner(
                        message = bleStatus.lastError ?: "",
                        onDismiss = { viewModel.dismissError() }
                    )
                }
            }

            item {
                OledPreviewCard(
                    lines = uiState.previewLines,
                    scrollPosition = uiState.previewScroll,
                    isEyesMode = uiState.isEyesMode,
                    eyeMode = uiState.selectedEyeMode,
                    onScrollUp = { viewModel.scrollPreviewUp() },
                    onScrollDown = { viewModel.scrollPreviewDown() }
                )
            }

            item {
                RobotEyesCard(
                    isEyesMode = uiState.isEyesMode,
                    selectedMode = uiState.selectedEyeMode,
                    isConnected = bleStatus.connectionState == ConnectionState.CONNECTED,
                    isSending = bleStatus.isSending,
                    onToggleEyes = {
                        if (uiState.isEyesMode) {
                            viewModel.exitRobotEyesMode()
                        } else {
                            viewModel.activateRobotEyes(uiState.selectedEyeMode)
                        }
                    },
                    onSelectMode = { mode ->
                        viewModel.activateRobotEyes(mode)
                    }
                )
            }

            item {
                TextComposerCard(
                    uiState = uiState,
                    bleStatus = bleStatus,
                    onTextChanged = { viewModel.onEditorTextChanged(it) },
                    onClearEditor = { viewModel.clearEditor() },
                    onSendClick = { viewModel.sendCurrentText() },
                    onClearOledClick = { viewModel.clearOledScreen() }
                )
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = NuvixTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Text History (${uiState.history.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    if (uiState.history.isNotEmpty()) {
                        TextButton(onClick = { viewModel.clearHistory() }) {
                            Text("Clear all", color = NuvixTextSecondary)
                        }
                    }
                }
            }

            if (uiState.history.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = NuvixSurface),
                        border = BorderStroke(1.dp, NuvixOutline)
                    ) {
                        Text(
                            text = "Texts you send to NUVIX will appear here.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NuvixTextSecondary,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(items = uiState.history, key = { it.id }) { entry ->
                    HistoryItemCard(
                        entry = entry,
                        canSend = bleStatus.connectionState == ConnectionState.CONNECTED && !bleStatus.isSending,
                        onLoad = { viewModel.loadHistoryEntry(entry) },
                        onSend = { viewModel.sendHistoryEntry(entry) },
                        onDelete = { viewModel.deleteHistoryEntry(entry.id) }
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    bleStatus: BleStatus,
    onConnectClick: () -> Unit,
    onDisconnectClick: () -> Unit,
    onAutoReconnectChange: (Boolean) -> Unit
) {
    val state = bleStatus.connectionState
    val statusColor = connectionColor(state)
    val statusLabel = when (state) {
        ConnectionState.DISCONNECTED -> "Disconnected"
        ConnectionState.SCANNING -> "Scanning for NUVIX..."
        ConnectionState.CONNECTING -> "Connecting..."
        ConnectionState.CONNECTED -> "Connected to ${bleStatus.deviceName ?: "NUVIX"}"
    }
    val statusIcon = when (state) {
        ConnectionState.DISCONNECTED -> Icons.Rounded.BluetoothDisabled
        ConnectionState.SCANNING -> Icons.Rounded.BluetoothSearching
        ConnectionState.CONNECTING -> Icons.Rounded.Bluetooth
        ConnectionState.CONNECTED -> Icons.Rounded.BluetoothConnected
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NuvixSurface),
        border = BorderStroke(1.dp, NuvixOutline)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(statusColor.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (state == ConnectionState.SCANNING || state == ConnectionState.CONNECTING) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = statusColor
                            )
                        } else {
                            Icon(
                                imageVector = statusIcon,
                                contentDescription = null,
                                tint = statusColor
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = NuvixTextPrimary
                        )
                        val subtitle = when {
                            state == ConnectionState.CONNECTED && !bleStatus.lastAck.isNullOrBlank() ->
                                "ACK: ${bleStatus.lastAck} · up to ${NuvixProtocol.maxPayloadBytesForMtu(bleStatus.negotiatedMtu)} B/pkt"
                            state == ConnectionState.CONNECTED ->
                                "Up to ${NuvixProtocol.maxPayloadBytesForMtu(bleStatus.negotiatedMtu)} bytes per packet"
                            !bleStatus.deviceAddress.isNullOrBlank() -> bleStatus.deviceAddress
                            else -> "Nordic UART Service (BLE)"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = NuvixTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                when (state) {
                    ConnectionState.DISCONNECTED -> {
                        Button(
                            onClick = onConnectClick,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Connect")
                        }
                    }

                    ConnectionState.SCANNING, ConnectionState.CONNECTING -> {
                        OutlinedButton(
                            onClick = onDisconnectClick,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Stop")
                        }
                    }

                    ConnectionState.CONNECTED -> {
                        OutlinedButton(
                            onClick = onDisconnectClick,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, NuvixOutline)
                        ) {
                            Text("Disconnect")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Auto-reconnect",
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvixTextSecondary
                )
                Switch(
                    checked = bleStatus.autoReconnectEnabled,
                    onCheckedChange = onAutoReconnectChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = NuvixAccent
                    )
                )
            }
        }
    }
}

@Composable
private fun RobotEyesCard(
    isEyesMode: Boolean,
    selectedMode: EyeMode,
    isConnected: Boolean,
    isSending: Boolean,
    onToggleEyes: () -> Unit,
    onSelectMode: (EyeMode) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NuvixSurface),
        border = BorderStroke(
            width = 1.dp,
            color = if (isEyesMode) NuvixAccent.copy(alpha = 0.7f) else NuvixOutline
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(NuvixAccent.copy(alpha = if (isEyesMode) 0.24f else 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Visibility,
                            contentDescription = null,
                            tint = NuvixAccent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Robot Eyes",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = NuvixTextPrimary
                        )
                        Text(
                            text = when {
                                isEyesMode && isConnected -> "Active on OLED (${selectedMode.label})"
                                isEyesMode -> "Preview active (connect to send)"
                                else -> "Animated blinking & expressions"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = NuvixTextSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                if (isEyesMode) {
                    OutlinedButton(
                        onClick = onToggleEyes,
                        enabled = !isSending,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, NuvixOutline)
                    ) {
                        Text("Exit")
                    }
                } else {
                    Button(
                        onClick = onToggleEyes,
                        enabled = !isSending,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Show Eyes")
                    }
                }
            }

            if (isEyesMode) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    EyeMode.entries.forEach { mode ->
                        val selected = mode == selectedMode
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectMode(mode) },
                            label = {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = NuvixAccent.copy(alpha = 0.22f),
                                selectedLabelColor = NuvixAccent,
                                containerColor = NuvixSurfaceVariant,
                                labelColor = NuvixTextSecondary
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorBanner(
    message: String,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Dismiss",
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun TextComposerCard(
    uiState: MainUiState,
    bleStatus: BleStatus,
    onTextChanged: (String) -> Unit,
    onClearEditor: () -> Unit,
    onSendClick: () -> Unit,
    onClearOledClick: () -> Unit
) {
    val isConnected = bleStatus.connectionState == ConnectionState.CONNECTED
    val isOverLimit = uiState.utf8ByteCount > NuvixProtocol.MAX_TEXT_BYTES
    val chunkPayload = NuvixProtocol.maxPayloadBytesForMtu(bleStatus.negotiatedMtu)
    val packetEstimate = if (uiState.utf8ByteCount == 0) {
        0
    } else {
        ((uiState.utf8ByteCount + chunkPayload - 1) / chunkPayload) + 1
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = NuvixSurface),
        border = BorderStroke(1.dp, NuvixOutline)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Text for OLED",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                if (uiState.editorText.isNotEmpty()) {
                    IconButton(
                        onClick = onClearEditor,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Clear,
                            contentDescription = "Clear text field",
                            tint = NuvixTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = uiState.editorText,
                onValueChange = onTextChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 240.dp),
                placeholder = {
                    Text(
                        "Type or paste text of any length (English, Cyrillic, UTF-8)...",
                        color = NuvixTextSecondary
                    )
                },
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NuvixAccent,
                    unfocusedBorderColor = NuvixOutline,
                    focusedContainerColor = NuvixBackground,
                    unfocusedContainerColor = NuvixBackground,
                    cursorColor = NuvixAccent
                )
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${uiState.utf8ByteCount} / ${NuvixProtocol.MAX_TEXT_BYTES} bytes",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isOverLimit) NuvixError else NuvixTextSecondary
                )
                Text(
                    text = if (packetEstimate > 0) "Packets: $packetEstimate" else "Lines: ${uiState.previewLines.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = NuvixTextSecondary
                )
            }

            if (bleStatus.isSending) {
                Spacer(modifier = Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { bleStatus.sendProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = NuvixAccent,
                    trackColor = NuvixSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Sending: ${bleStatus.sentBytes} / ${bleStatus.totalBytes} bytes (${(bleStatus.sendProgress * 100).toInt()}%)",
                    style = MaterialTheme.typography.labelSmall,
                    color = NuvixAccent
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onSendClick,
                    enabled = isConnected && !bleStatus.isSending && uiState.editorText.isNotEmpty() && !isOverLimit,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Send")
                }

                OutlinedButton(
                    onClick = onClearOledClick,
                    enabled = isConnected && !bleStatus.isSending,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, NuvixOutline),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = NuvixTextPrimary)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = "Clear screen",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Clear")
                }
            }
        }
    }
}

@Composable
private fun HistoryItemCard(
    entry: SavedTextEntry,
    canSend: Boolean,
    onLoad: () -> Unit,
    onSend: () -> Unit,
    onDelete: () -> Unit
) {
    val formatter = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.US) }
    val dateLabel = remember(entry.timestampMs) {
        if (entry.timestampMs > 0L) formatter.format(Date(entry.timestampMs)) else ""
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onLoad() },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = NuvixSurface),
        border = BorderStroke(1.dp, NuvixOutline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.text.replace('\n', ' '),
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvixTextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = buildString {
                        if (dateLabel.isNotEmpty()) append("$dateLabel · ")
                        append("${entry.text.toByteArray(Charsets.UTF_8).size} bytes")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = NuvixTextSecondary
                )
            }

            IconButton(onClick = onSend, enabled = canSend) {
                Icon(
                    imageVector = Icons.Rounded.Send,
                    contentDescription = "Send again",
                    tint = if (canSend) NuvixAccent else NuvixTextSecondary.copy(alpha = 0.4f),
                    modifier = Modifier.size(19.dp)
                )
            }

            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete from history",
                    tint = NuvixTextSecondary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

private fun connectionColor(state: ConnectionState): Color = when (state) {
    ConnectionState.DISCONNECTED -> NuvixError
    ConnectionState.SCANNING -> NuvixWarning
    ConnectionState.CONNECTING -> NuvixAccent
    ConnectionState.CONNECTED -> NuvixSuccess
}
