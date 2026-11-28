package com.example.streamingengine.router

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.domain.model.DestinationRuntime
import com.example.domain.model.DestinationState
import com.example.domain.model.EncodingProfile
import com.example.domain.model.LoopMode
import com.example.domain.model.StreamDestination
import com.example.domain.model.VideoSource
import com.example.domain.repository.DestinationRepository
import com.example.domain.repository.SettingsRepository
import com.example.domain.repository.StreamingHistoryRepository
import com.example.mediaengine.loop.InfiniteLoopPipeline
import com.example.mediaengine.loop.LoopPipelineStatus
import com.example.streamingengine.destination.DestinationOutputWorker
import com.example.streamingengine.destination.RtmpClient
import com.example.streamingengine.packet.EncodedPacket
import com.example.streamingengine.packet.PacketKind
import com.example.streamingengine.service.LoopCastForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Central multi-platform StreamRouter.
 * Fans out encoded A/V packets from the shared InfiniteLoopPipeline to independent
 * DestinationOutputWorkers. Stopping or failing one destination never disrupts others.
 */
class StreamRouter(
    private val context: Context,
    private val destinationRepository: DestinationRepository,
    private val historyRepository: StreamingHistoryRepository,
    private val settingsRepository: SettingsRepository,
    private val rtmpClientFactory: () -> RtmpClient = { RtmpClient() }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val workers = ConcurrentHashMap<String, DestinationOutputWorker>()

    @Volatile
    private var cachedVideoConfig: EncodedPacket? = null

    @Volatile
    private var cachedAudioConfig: EncodedPacket? = null

    private val _runtimes = MutableStateFlow<List<DestinationRuntime>>(emptyList())
    val runtimes: StateFlow<List<DestinationRuntime>> = _runtimes.asStateFlow()

    @Volatile
    private var activeQueueSources: List<VideoSource> = emptyList()

    @Volatile
    private var activeLoopMode: LoopMode = LoopMode.SINGLE_VIDEO

    @Volatile
    private var activeEncodingProfile: EncodingProfile = EncodingProfile()

    val loopPipeline: InfiniteLoopPipeline = InfiniteLoopPipeline(context) { packet ->
        onEncodedPacket(packet)
    }

    val pipelineStatus: StateFlow<LoopPipelineStatus> = loopPipeline.status

    init {
        scope.launch {
            destinationRepository.destinations.collect { list ->
                syncWorkersWithDestinations(list)
            }
        }
    }

    fun updateMediaSelection(
        sources: List<VideoSource>,
        loopMode: LoopMode,
        encodingProfile: EncodingProfile
    ) {
        activeQueueSources = sources
        activeLoopMode = loopMode
        activeEncodingProfile = encodingProfile
        loopPipeline.configureQueue(sources, loopMode, encodingProfile)
    }

    fun startDestination(destinationId: String) {
        scope.launch {
            val worker = workers[destinationId] ?: return@launch
            val prefs = settingsRepository.preferences.first()
            val sources = activeQueueSources
            if (sources.isEmpty()) {
                return@launch
            }
            val profile = activeEncodingProfile
            loopPipeline.startIfNeeded(sources, activeLoopMode, profile)
            worker.start(autoReconnect = prefs.autoReconnectEnabled)
            ensureForegroundServiceRunning()
            refreshRuntimes()
        }
    }

    fun startAllEnabledDestinations() {
        scope.launch {
            val prefs = settingsRepository.preferences.first()
            val sources = activeQueueSources
            if (sources.isEmpty()) return@launch
            val enabledIds = _runtimes.value
                .filter { it.destination.enabled && !it.state.isActive }
                .map { it.destination.id }
            if (enabledIds.isEmpty()) return@launch

            loopPipeline.startIfNeeded(sources, activeLoopMode, activeEncodingProfile)
            enabledIds.forEach { id ->
                workers[id]?.start(autoReconnect = prefs.autoReconnectEnabled)
            }
            ensureForegroundServiceRunning()
            refreshRuntimes()
        }
    }

    fun stopDestination(destinationId: String) {
        workers[destinationId]?.stop()
        refreshRuntimes()
        stopPipelineAndServiceIfIdle()
    }

    fun reconnectDestination(destinationId: String) {
        scope.launch {
            val prefs = settingsRepository.preferences.first()
            if (activeQueueSources.isNotEmpty()) {
                loopPipeline.startIfNeeded(activeQueueSources, activeLoopMode, activeEncodingProfile)
            }
            workers[destinationId]?.reconnect(autoReconnect = prefs.autoReconnectEnabled)
            ensureForegroundServiceRunning()
            refreshRuntimes()
        }
    }

    fun stopAll() {
        workers.values.forEach { it.stop() }
        cachedVideoConfig = null
        cachedAudioConfig = null
        loopPipeline.stop()
        stopForegroundService()
        refreshRuntimes()
    }

    fun activeDestinationCount(): Int = _runtimes.value.count { it.state.isActive }

    fun totalActualBitrateKbps(): Int = _runtimes.value
        .filter { it.state == DestinationState.STREAMING }
        .sumOf { it.stats.actualBitrateKbps }

    fun estimatedRequiredUploadKbps(): Int = _runtimes.value
        .filter { it.state.isActive || it.destination.enabled }
        .sumOf { it.destination.encodingProfile.totalTargetKbps }

    private fun onEncodedPacket(packet: EncodedPacket) {
        when (packet.kind) {
            PacketKind.VIDEO_CONFIG -> cachedVideoConfig = packet
            PacketKind.AUDIO_CONFIG -> cachedAudioConfig = packet
            else -> Unit
        }
        workers.values.forEach { worker ->
            worker.offerPacket(packet)
        }
    }

    private fun syncWorkersWithDestinations(destinations: List<StreamDestination>) {
        val validIds = destinations.map { it.id }.toSet()
        // Stop and remove deleted destinations without affecting others
        val removedIds = workers.keys.filter { it !in validIds }
        removedIds.forEach { id ->
            workers.remove(id)?.stop()
        }

        destinations.forEach { dest ->
            val existing = workers[dest.id]
            if (existing != null) {
                existing.updateDestinationMetadata(dest)
            } else {
                val worker = DestinationOutputWorker(
                    initialDestination = dest,
                    decryptKey = { id -> destinationRepository.decryptStreamKey(id) },
                    getCachedConfigs = { cachedVideoConfig to cachedAudioConfig },
                    requestKeyFrame = { loopPipeline.requestKeyFrame() },
                    onSessionFinished = { record ->
                        historyRepository.recordSession(record)
                        stopPipelineAndServiceIfIdle()
                    },
                    rtmpClientFactory = rtmpClientFactory
                )
                workers[dest.id] = worker
                scope.launch {
                    worker.runtime.collect {
                        refreshRuntimes()
                    }
                }
            }
        }
        refreshRuntimes()
    }

    private fun refreshRuntimes() {
        _runtimes.value = workers.values
            .map { it.runtime.value }
            .sortedBy { it.destination.createdAtMs }
    }

    private fun stopPipelineAndServiceIfIdle() {
        val anyActive = workers.values.any { it.runtime.value.state.isActive }
        if (!anyActive) {
            cachedVideoConfig = null
            cachedAudioConfig = null
            loopPipeline.stop()
            stopForegroundService()
        }
    }

    private fun ensureForegroundServiceRunning() {
        runCatching {
            val intent = Intent(context, LoopCastForegroundService::class.java).apply {
                action = LoopCastForegroundService.ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }

    private fun stopForegroundService() {
        runCatching {
            val intent = Intent(context, LoopCastForegroundService::class.java).apply {
                action = LoopCastForegroundService.ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
