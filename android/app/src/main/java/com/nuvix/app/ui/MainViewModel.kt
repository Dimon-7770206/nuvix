package com.nuvix.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nuvix.app.ble.BleStatus
import com.nuvix.app.ble.ConnectionState
import com.nuvix.app.ble.EyeMode
import com.nuvix.app.ble.NuvixBleManager
import com.nuvix.app.ble.NuvixProtocol
import com.nuvix.app.data.SavedTextEntry
import com.nuvix.app.data.TextHistoryStore
import com.nuvix.app.oled.OledPreviewFormatter
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class MainUiState(
    val editorText: String = "",
    val previewLines: List<String> = listOf(" "),
    val previewScroll: Int = 0,
    val utf8ByteCount: Int = 0,
    val history: List<SavedTextEntry> = emptyList(),
    val isEyesMode: Boolean = false,
    val selectedEyeMode: EyeMode = EyeMode.AUTO
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val bleManager = NuvixBleManager(application.applicationContext)
    private val historyStore = TextHistoryStore(application.applicationContext)

    val bleStatus: StateFlow<BleStatus> = bleManager.status

    private val _uiState = MutableStateFlow(
        MainUiState(history = historyStore.loadEntries())
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun isBluetoothAvailable(): Boolean = bleManager.isBluetoothAvailable()

    fun isBluetoothEnabled(): Boolean = bleManager.isBluetoothEnabled()

    fun onEditorTextChanged(newText: String) {
        val lines = OledPreviewFormatter.wrapText(newText)
        val maxScroll = (lines.size - OledPreviewFormatter.VISIBLE_LINES).coerceAtLeast(0)
        val currentScroll = _uiState.value.previewScroll.coerceIn(0, maxScroll)

        _uiState.value = _uiState.value.copy(
            editorText = newText,
            previewLines = lines,
            previewScroll = currentScroll,
            utf8ByteCount = newText.toByteArray(Charsets.UTF_8).size
        )
    }

    fun clearEditor() {
        onEditorTextChanged("")
    }

    fun scrollPreviewUp() {
        val current = _uiState.value.previewScroll
        if (current > 0) {
            _uiState.value = _uiState.value.copy(previewScroll = current - 1)
        }
    }

    fun scrollPreviewDown() {
        val maxScroll = (_uiState.value.previewLines.size - OledPreviewFormatter.VISIBLE_LINES)
            .coerceAtLeast(0)
        val current = _uiState.value.previewScroll
        if (current < maxScroll) {
            _uiState.value = _uiState.value.copy(previewScroll = current + 1)
        }
    }

    fun startScanAndConnect() {
        bleManager.startScanAndConnect()
    }

    fun disconnect() {
        bleManager.disconnect()
    }

    fun toggleAutoReconnect(enabled: Boolean) {
        bleManager.setAutoReconnect(enabled)
    }

    fun dismissError() {
        bleManager.clearError()
    }

    fun activateRobotEyes(mode: EyeMode = _uiState.value.selectedEyeMode) {
        _uiState.value = _uiState.value.copy(
            isEyesMode = true,
            selectedEyeMode = mode
        )

        if (bleStatus.value.connectionState != ConnectionState.CONNECTED) {
            _messages.tryEmit("Showing ${mode.label} robot eyes preview. Connect to NUVIX to display on OLED.")
            return
        }

        viewModelScope.launch {
            val result = bleManager.sendRobotEyes(mode)
            result.onSuccess {
                _messages.tryEmit("Robot eyes (${mode.label}) active on NUVIX.")
            }.onFailure { error ->
                _messages.tryEmit(error.message ?: "Failed to activate robot eyes.")
            }
        }
    }

    fun exitRobotEyesMode() {
        _uiState.value = _uiState.value.copy(isEyesMode = false)
        if (bleStatus.value.connectionState == ConnectionState.CONNECTED) {
            val text = _uiState.value.editorText
            if (text.isNotEmpty()) {
                sendTextInternal(text)
            } else {
                clearOledScreen()
            }
        }
    }

    fun sendCurrentText() {
        val text = _uiState.value.editorText
        if (text.isEmpty()) {
            _messages.tryEmit("Enter some text first.")
            return
        }
        sendTextInternal(text)
    }

    fun sendHistoryEntry(entry: SavedTextEntry) {
        onEditorTextChanged(entry.text)
        sendTextInternal(entry.text)
    }

    fun loadHistoryEntry(entry: SavedTextEntry) {
        onEditorTextChanged(entry.text)
        _uiState.value = _uiState.value.copy(previewScroll = 0, isEyesMode = false)
    }

    fun deleteHistoryEntry(id: Long) {
        _uiState.value = _uiState.value.copy(history = historyStore.deleteEntry(id))
    }

    fun clearHistory() {
        _uiState.value = _uiState.value.copy(history = historyStore.clearAll())
        _messages.tryEmit("History cleared.")
    }

    fun clearOledScreen() {
        viewModelScope.launch {
            val result = bleManager.clearScreen()
            result.onSuccess {
                _uiState.value = _uiState.value.copy(isEyesMode = false)
                _messages.tryEmit("NUVIX screen cleared.")
            }.onFailure { error ->
                _messages.tryEmit(error.message ?: "Failed to clear screen.")
            }
        }
    }

    private fun sendTextInternal(text: String) {
        val byteSize = text.toByteArray(Charsets.UTF_8).size
        if (byteSize > NuvixProtocol.MAX_TEXT_BYTES) {
            _messages.tryEmit(
                "Text is too large: $byteSize / ${NuvixProtocol.MAX_TEXT_BYTES} bytes."
            )
            return
        }

        viewModelScope.launch {
            val result = bleManager.sendText(text)
            result.onSuccess { sentBytes ->
                val updatedHistory = historyStore.addEntry(text)
                _uiState.value = _uiState.value.copy(
                    history = updatedHistory,
                    isEyesMode = false
                )
                _messages.tryEmit("Sent $sentBytes bytes to NUVIX.")
            }.onFailure { error ->
                _messages.tryEmit(error.message ?: "Send error.")
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        bleManager.release()
    }
}
