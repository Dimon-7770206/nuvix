package com.nuvix.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nuvix.app.ble.BleStatus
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
    val history: List<SavedTextEntry> = emptyList()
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

    fun sendCurrentText() {
        val text = _uiState.value.editorText
        if (text.isEmpty()) {
            _messages.tryEmit("Спочатку введіть текст.")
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
        _uiState.value = _uiState.value.copy(previewScroll = 0)
    }

    fun deleteHistoryEntry(id: Long) {
        _uiState.value = _uiState.value.copy(history = historyStore.deleteEntry(id))
    }

    fun clearHistory() {
        _uiState.value = _uiState.value.copy(history = historyStore.clearAll())
        _messages.tryEmit("Історію очищено.")
    }

    fun clearOledScreen() {
        viewModelScope.launch {
            val result = bleManager.clearScreen()
            result.onSuccess {
                _messages.tryEmit("Екран NUVIX очищено.")
            }.onFailure { error ->
                _messages.tryEmit(error.message ?: "Не вдалося очистити екран.")
            }
        }
    }

    private fun sendTextInternal(text: String) {
        val byteSize = text.toByteArray(Charsets.UTF_8).size
        if (byteSize > NuvixProtocol.MAX_TEXT_BYTES) {
            _messages.tryEmit(
                "Текст завеликий: $byteSize / ${NuvixProtocol.MAX_TEXT_BYTES} байт."
            )
            return
        }

        viewModelScope.launch {
            val result = bleManager.sendText(text)
            result.onSuccess { sentBytes ->
                val updatedHistory = historyStore.addEntry(text)
                _uiState.value = _uiState.value.copy(history = updatedHistory)
                _messages.tryEmit("Надіслано $sentBytes байт на NUVIX.")
            }.onFailure { error ->
                _messages.tryEmit(error.message ?: "Помилка відправки.")
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        bleManager.release()
    }
}
