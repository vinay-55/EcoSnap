package com.example.ecosnap

import android.app.Application
import androidx.preference.PreferenceManager
import com.example.ecosnap.auth.GoogleAuthManager
import com.example.ecosnap.auth.SessionRoleManager
import com.example.ecosnap.data.local.EcoSnapDatabase
import com.example.ecosnap.data.repository.EcoSnapRepository
import com.example.ecosnap.diagnostics.SystemHealthCheck
import com.example.ecosnap.ml.MlKitWasteDetector
import com.example.ecosnap.ml.TFLiteWasteClassifier
import com.example.ecosnap.ml.WasteAnalyzer
import com.example.ecosnap.ml.WasteRuleRegistry
import org.osmdroid.config.Configuration
import java.io.File

class EcoSnapApplication : Application() {

    val database: EcoSnapDatabase by lazy {
        EcoSnapDatabase.getInstance(this)
    }

    val repository: EcoSnapRepository by lazy {
        EcoSnapRepository(
            sessionDao = database.chatSessionDao(),
            messageDao = database.chatMessageDao(),
            ticketDao = database.collectionTicketDao(),
            truckDao = database.truckDao(),
            adminConfigDao = database.adminConfigDao()
        )
    }

    val sessionRoleManager: SessionRoleManager by lazy {
        SessionRoleManager(this)
    }

    val googleAuthManager: GoogleAuthManager by lazy {
        GoogleAuthManager(sessionRoleManager)
    }

    val ruleRegistry: WasteRuleRegistry by lazy {
        WasteRuleRegistry(this)
    }

    val tfliteClassifier: TFLiteWasteClassifier by lazy {
        TFLiteWasteClassifier(this)
    }

    val mlKitWasteDetector: MlKitWasteDetector by lazy {
        MlKitWasteDetector(ruleRegistry)
    }

    val wasteAnalyzer: WasteAnalyzer by lazy {
        WasteAnalyzer(
            context = this,
            ruleRegistry = ruleRegistry,
            mlKitDetector = mlKitWasteDetector,
            classifier = tfliteClassifier
        )
    }

    val healthCheck: SystemHealthCheck by lazy {
        SystemHealthCheck(
            context = this,
            database = database,
            ruleRegistry = ruleRegistry,
            classifier = tfliteClassifier
        )
    }

    override fun onCreate() {
        super.onCreate()
        // Initialize osmdroid configuration before any MapView is inflated
        val osmConfig = Configuration.getInstance()
        osmConfig.load(
            applicationContext,
            PreferenceManager.getDefaultSharedPreferences(applicationContext)
        )
        osmConfig.userAgentValue =
            "EcoSnapHackathonApp/1.0 (${applicationContext.packageName}; contact: toexploreall@gmail.com)"
        osmConfig.osmdroidBasePath = File(cacheDir, "osmdroid").apply { mkdirs() }
        osmConfig.osmdroidTileCache = File(osmConfig.osmdroidBasePath, "tiles").apply { mkdirs() }

        healthCheck.startConnectivityMonitor()
    }
}
