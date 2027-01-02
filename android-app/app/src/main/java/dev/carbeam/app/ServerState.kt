package dev.carbeam.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class ServerUiState(
    val isRunning: Boolean = false,
    val isStreaming: Boolean = false,
    val isPeerConnected: Boolean = false,
    val streamStartedAtMs: Long? = null,
    val pairingCode: String? = null,
    val pairingExpiresAtMs: Long = 0L,
    val isAccessibilityEnabled: Boolean = false,
    val hasOverlayPermission: Boolean = false,
    val isForceLandscapeEnabled: Boolean = false,
    val isRooted: Boolean = false,
    val audioToBrowser: Boolean = false,
    val streamWidth: Int = 0,
    val streamHeight: Int = 0,
    val connectedClientInfo: String? = null,
    val lastError: String? = null
)

object ServerStateHolder {
    private val _state = MutableStateFlow(ServerUiState())
    val state: StateFlow<ServerUiState> = _state.asStateFlow()

    fun update(transform: (ServerUiState) -> ServerUiState) {
        _state.update(transform)
    }
}
