package com.example.streamingengine.monitor

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import com.example.domain.model.NetworkStability
import com.example.domain.model.ThermalLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class DeviceTelemetrySnapshot(
    val cpuUsagePercent: Float = 0f,
    val memoryUsedMb: Int = 0,
    val memoryTotalMb: Int = 0,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val thermalLevel: ThermalLevel = ThermalLevel.NOMINAL,
    val measuredUploadCapacityKbps: Int = 0,
    val actualAppTxKbps: Int = 0,
    val networkStability: NetworkStability = NetworkStability.UNKNOWN
)

class SystemTelemetryMonitor(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val activityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val powerManager =
        context.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val _telemetry = MutableStateFlow(DeviceTelemetrySnapshot())
    val telemetry: StateFlow<DeviceTelemetrySnapshot> = _telemetry.asStateFlow()

    @Volatile
    private var networkAvailable = true

    init {
        registerNetworkCallback()
        startPolling()
    }

    private fun registerNetworkCallback() {
        runCatching {
            connectivityManager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    networkAvailable = true
                    sampleOnce()
                }

                override fun onLost(network: Network) {
                    networkAvailable = false
                    _telemetry.value = _telemetry.value.copy(
                        networkStability = NetworkStability.OFFLINE,
                        measuredUploadCapacityKbps = 0
                    )
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    networkAvailable = true
                    sampleOnce()
                }
            })
        }
    }

    private fun startPolling() {
        scope.launch {
            var lastWallMs = System.currentTimeMillis()
            var lastCpuMs = Process.getElapsedCpuTime()
            var lastTxBytes = TrafficStats.getUidTxBytes(Process.myUid()).coerceAtLeast(0L)

            while (isActive) {
                delay(2_000L)
                val nowWallMs = System.currentTimeMillis()
                val nowCpuMs = Process.getElapsedCpuTime()
                val nowTxBytes = TrafficStats.getUidTxBytes(Process.myUid()).coerceAtLeast(0L)

                val wallDelta = (nowWallMs - lastWallMs).coerceAtLeast(1L)
                val cpuDelta = (nowCpuMs - lastCpuMs).coerceAtLeast(0L)
                val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
                val cpuPct = ((cpuDelta.toFloat() / (wallDelta.toFloat() * cores)) * 100f).coerceIn(0f, 100f)

                val txDelta = (nowTxBytes - lastTxBytes).coerceAtLeast(0L)
                val txKbps = ((txDelta * 8L) / wallDelta).toInt()

                lastWallMs = nowWallMs
                lastCpuMs = nowCpuMs
                lastTxBytes = nowTxBytes

                sampleOnce(cpuPct, txKbps)
            }
        }
    }

    private fun sampleOnce(cpuPct: Float = _telemetry.value.cpuUsagePercent, txKbps: Int = _telemetry.value.actualAppTxKbps) {
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        val totalMb = (memInfo.totalMem / (1024L * 1024L)).toInt()
        val availMb = (memInfo.availMem / (1024L * 1024L)).toInt()
        val usedMb = (totalMb - availMb).coerceAtLeast(0)

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (powerManager.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE,
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalLevel.NOMINAL
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
                PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.SEVERE
                else -> ThermalLevel.CRITICAL
            }
        } else {
            ThermalLevel.NOMINAL
        }

        val activeNetwork = connectivityManager.activeNetwork
        val caps = activeNetwork?.let { connectivityManager.getNetworkCapabilities(it) }
        val upKbps = caps?.linkUpstreamBandwidthKbps?.takeIf { it > 0 } ?: 0
        val hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true && networkAvailable

        val stability = when {
            !hasInternet -> NetworkStability.OFFLINE
            upKbps >= 15_000 -> NetworkStability.EXCELLENT
            upKbps >= 6_000 -> NetworkStability.GOOD
            upKbps > 0 -> NetworkStability.CONGESTED
            else -> NetworkStability.UNKNOWN
        }

        _telemetry.value = DeviceTelemetrySnapshot(
            cpuUsagePercent = cpuPct,
            memoryUsedMb = usedMb,
            memoryTotalMb = totalMb,
            batteryPercent = batteryPct,
            isCharging = isCharging,
            thermalLevel = thermal,
            measuredUploadCapacityKbps = upKbps,
            actualAppTxKbps = txKbps,
            networkStability = stability
        )
    }
}
