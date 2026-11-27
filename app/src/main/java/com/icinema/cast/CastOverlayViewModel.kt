package com.icinema.cast

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.icinema.pages.player.core.hls.HlsPlaybackGateway
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class CastOverlayViewModel @Inject constructor(
    private val castController: CastController,
    private val hlsPlaybackGateway: HlsPlaybackGateway
) : ViewModel() {

    private val _state = MutableStateFlow(CastState())
    val state: StateFlow<CastState> = _state.asStateFlow()
    private var lastAdSnapTargetMs: Long? = null

    init {
        viewModelScope.launch {
            castController.state.collect { castState ->
                _state.value = castState
                if (!castState.isCasting) {
                    lastAdSnapTargetMs = null
                }
            }
        }
        viewModelScope.launch {
            hlsPlaybackGateway.hlsAdDetectedEvents.collect {
                snapOutOfAd()
            }
        }
    }

    fun togglePlayPause() {
        viewModelScope.launch {
            if (castController.state.value.isPlaying) {
                castController.pause()
            } else {
                castController.play()
            }
        }
    }

    fun stopCasting() {
        viewModelScope.launch {
            castController.stopCasting()
        }
    }

    fun refreshPlaybackPosition() {
        viewModelScope.launch {
            if (castController.state.value.isCasting) {
                castController.refreshPlaybackPosition()
                snapOutOfAd()
            }
        }
    }

    private suspend fun snapOutOfAd() {
        if (!castController.state.value.isCasting) return
        val originUrl = hlsPlaybackGateway.activeOriginUrl() ?: return
        val positionMs = castController.state.value.currentPositionMs
        val snapped = hlsPlaybackGateway.snapOutOfAd(originUrl, positionMs)
        if (snapped == positionMs) {
            lastAdSnapTargetMs = null
            return
        }
        if (lastAdSnapTargetMs == snapped) return
        lastAdSnapTargetMs = snapped
        castController.seekTo(snapped)
    }
}
