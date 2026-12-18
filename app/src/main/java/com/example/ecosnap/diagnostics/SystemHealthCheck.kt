package com.example.ecosnap.diagnostics

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.ecosnap.data.local.EcoSnapDatabase
import com.example.ecosnap.ml.ImageProcessor
import com.example.ecosnap.ml.TFLiteWasteClassifier
import com.example.ecosnap.ml.WasteRuleRegistry
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration

class SystemHealthCheck(
    private val context: Context,
    private val database: EcoSnapDatabase,
    private val ruleRegistry: WasteRuleRegistry,
    private val classifier: TFLiteWasteClassifier
) {
    data class ConnectivityStatus(
        val isOnline: Boolean,
        val transportLabel: String
    )

    data class HealthReport(
        val cameraHardwarePresent: Boolean,
        val cameraPermissionGranted: Boolean,
        val locationPermissionGranted: Boolean,
        val fusedLocationReady: Boolean,
        val fusedLocationDetail: String,
        val osmdroidInitialized: Boolean,
        val osmdroidDetail: String,
        val fileProviderReady: Boolean,
        val fileProviderDetail: String,
        val connectivityStatus: ConnectivityStatus,
        val jsonRulesCount: Int,
        val labelsCount: Int,
        val tfliteWarmupSuccess: Boolean,
        val tfliteDetail: String,
        val roomPersistenceOk: Boolean,
        val roomSessionCount: Int,
        val roomTicketCount: Int,
        val roomTruckCount: Int,
        val timestampMs: Long = System.currentTimeMillis()
    ) {
        fun toFormattedReport(): String = buildString {
            appendLine("EcoSnap System Health Check")
            appendLine("──────────────────────────")
            appendLine("1. Camera, Gallery & FileProvider:")
            appendLine("   • Camera hardware: ${if (cameraHardwarePresent) "Available" else "Not detected"}")
            appendLine("   • CAMERA permission: ${if (cameraPermissionGranted) "Granted" else "Not yet granted (requested on tap)"}")
            appendLine("   • FileProvider URI: ${if (fileProviderReady) "OK ($fileProviderDetail)" else "FAILED ($fileProviderDetail)"}")
            appendLine()
            appendLine("2. GPS Location & osmdroid Map:")
            appendLine("   • Location permission: ${if (locationPermissionGranted) "Granted" else "Not yet granted (requested on ticket)"}")
            appendLine("   • FusedLocationProvider: ${if (fusedLocationReady) "READY ($fusedLocationDetail)" else "WARNING ($fusedLocationDetail)"}")
            appendLine("   • osmdroid Config: ${if (osmdroidInitialized) "OK ($osmdroidDetail)" else "NOT INITIALIZED"}")
            appendLine()
            appendLine("3. Connectivity (Non-Blocking):")
            appendLine("   • Status: ${if (connectivityStatus.isOnline) "Online (${connectivityStatus.transportLabel})" else "Offline Mode"}")
            appendLine("   • Local ML & Room: 100% Operational Offline")
            appendLine()
            appendLine("4. ML & JSON Integrity:")
            appendLine("   • waste_rules.json: $jsonRulesCount categories loaded")
            appendLine("   • labels.txt: $labelsCount labels loaded")
            appendLine("   • TFLite 224x224 Warm-up: ${if (tfliteWarmupSuccess) "PASS" else "FALLBACK"} — $tfliteDetail")
            appendLine()
            appendLine("5. Room Database Persistence:")
            appendLine("   • DB Open & Query: ${if (roomPersistenceOk) "PASS" else "FAILED"}")
            appendLine("   • Saved Chat Sessions: $roomSessionCount")
            appendLine("   • Saved Collection Tickets: $roomTicketCount")
            appendLine("   • Registered Fleet Trucks: $roomTruckCount")
        }
    }

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _connectivityState = MutableStateFlow(readCurrentConnectivity())
    val connectivityState: StateFlow<ConnectivityStatus> = _connectivityState.asStateFlow()

    private val _latestReport = MutableStateFlow<HealthReport?>(null)
    val latestReport: StateFlow<HealthReport?> = _latestReport.asStateFlow()

    private var callbackRegistered = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _connectivityState.value = readCurrentConnectivity()
        }

        override fun onLost(network: Network) {
            _connectivityState.value = readCurrentConnectivity()
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            _connectivityState.value = readCurrentConnectivity()
        }
    }

    fun startConnectivityMonitor() {
        if (callbackRegistered) return
        try {
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
            callbackRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Unable to register network callback: ${e.message}")
        }
        _connectivityState.value = readCurrentConnectivity()
    }

    fun readCurrentConnectivity(): ConnectivityStatus {
        val activeNetwork = connectivityManager.activeNetwork ?: return ConnectivityStatus(
            isOnline = false,
            transportLabel = "Offline"
        )
        val caps = connectivityManager.getNetworkCapabilities(activeNetwork)
            ?: return ConnectivityStatus(isOnline = false, transportLabel = "Offline")

        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Network"
        }
        return ConnectivityStatus(
            isOnline = hasInternet,
            transportLabel = if (hasInternet) transport else "Offline"
        )
    }

    suspend fun runFullDiagnostics(): HealthReport = withContext(Dispatchers.IO) {
        // 1. Camera & FileProvider probe
        val cameraPresent = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        val cameraPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        var fileProviderOk = false
        var fileProviderDetail = ""
        try {
            val (probeFile, probeUri) = ImageProcessor.createCameraTempFile(context)
            fileProviderOk = probeUri.scheme == "content"
            fileProviderDetail = probeUri.authority ?: "content URI ready"
            probeFile.delete()
        } catch (e: Exception) {
            fileProviderDetail = e.message ?: "FileProvider error"
        }

        // 2. Location & osmdroid probe
        val fineGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val locationPermGranted = fineGranted || coarseGranted

        var fusedOk = false
        var fusedDetail = ""
        try {
            val client = LocationServices.getFusedLocationProviderClient(context)
            val gmsCode = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
            fusedOk = client != null && gmsCode == ConnectionResult.SUCCESS
            fusedDetail = if (gmsCode == ConnectionResult.SUCCESS) {
                "Play Services Location active"
            } else {
                "Client created (GMS code=$gmsCode)"
            }
        } catch (e: Exception) {
            fusedDetail = e.message ?: "FusedLocationProvider unavailable"
        }

        val osmConfig = Configuration.getInstance()
        val osmAgent = osmConfig.userAgentValue
        val osmInitialized = !osmAgent.isNullOrBlank()
        val osmDetail = if (osmInitialized) {
            "UA=$osmAgent, cache=${osmConfig.osmdroidTileCache?.name ?: "default"}"
        } else {
            "User-Agent missing"
        }

        // 3. Connectivity
        val connStatus = readCurrentConnectivity()
        _connectivityState.value = connStatus

        // 4. JSON & TFLite Warm-up
        val jsonCount = ruleRegistry.getAllRules().size
        val labelsCount = classifier.getLabelCount()
        val warmup = classifier.runWarmupInference()

        // 5. Room DB probe
        var roomOk = false
        var sessionCount = 0
        var ticketCount = 0
        var truckCount = 0
        try {
            sessionCount = database.chatSessionDao().getAllSessionsOnce().size
            ticketCount = database.collectionTicketDao().getAllTicketsOnce().size
            truckCount = database.truckDao().getAllTrucksOnce().size
            // Ensure singleton AdminConfig row exists
            if (database.adminConfigDao().getConfigOnce() == null) {
                database.adminConfigDao().upsertConfig(com.example.ecosnap.data.local.AdminConfigEntity())
            }
            roomOk = database.openHelper.readableDatabase.isOpen
        } catch (e: Exception) {
            Log.e(TAG, "Room check failed: ${e.message}", e)
        }

        val report = HealthReport(
            cameraHardwarePresent = cameraPresent,
            cameraPermissionGranted = cameraPerm,
            locationPermissionGranted = locationPermGranted,
            fusedLocationReady = fusedOk,
            fusedLocationDetail = fusedDetail,
            osmdroidInitialized = osmInitialized,
            osmdroidDetail = osmDetail,
            fileProviderReady = fileProviderOk,
            fileProviderDetail = fileProviderDetail,
            connectivityStatus = connStatus,
            jsonRulesCount = jsonCount,
            labelsCount = labelsCount,
            tfliteWarmupSuccess = warmup.success,
            tfliteDetail = warmup.message,
            roomPersistenceOk = roomOk,
            roomSessionCount = sessionCount,
            roomTicketCount = ticketCount,
            roomTruckCount = truckCount
        )
        _latestReport.value = report
        Log.i(TAG, report.toFormattedReport())
        report
    }

    companion object {
        private const val TAG = "EcoSnapHealthCheck"
    }
}
