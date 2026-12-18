package com.example.ecosnap

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.example.ecosnap.auth.GoogleAuthManager
import com.example.ecosnap.auth.SessionRoleManager
import com.example.ecosnap.data.local.ChatMessageEntity
import com.example.ecosnap.databinding.ActivityMainBinding
import com.example.ecosnap.databinding.BottomSheetAttachmentBinding
import com.example.ecosnap.databinding.DialogHealthCheckBinding
import com.example.ecosnap.databinding.DialogLoginPlaceholderBinding
import com.example.ecosnap.databinding.DialogRaiseTicketBinding
import com.example.ecosnap.ml.ImageProcessor
import com.example.ecosnap.ui.ChatAdapter
import com.example.ecosnap.ui.HistoryAdapter
import com.example.ecosnap.ui.MainViewModel
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val viewModel: MainViewModel by viewModels {
        val app = application as EcoSnapApplication
        MainViewModel.Factory(
            app.repository,
            app.wasteAnalyzer,
            app.healthCheck,
            app.sessionRoleManager
        )
    }

    private lateinit var chatAdapter: ChatAdapter
    private lateinit var historyAdapter: HistoryAdapter
    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private var pendingImageUri: Uri? = null
    private var activeCameraTempFile: File? = null
    private var activeCameraTempUri: Uri? = null

    private var activeGpsPermissionCallback: ((Boolean) -> Unit)? = null

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCameraCapture()
        } else {
            Snackbar.make(
                binding.root,
                "Camera permission denied. You can still pick from Gallery or type waste keywords.",
                Snackbar.LENGTH_LONG
            ).show()
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        activeGpsPermissionCallback?.invoke(granted)
    }

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val capturedUri = activeCameraTempUri
        if (success && capturedUri != null) {
            attachPendingImage(capturedUri)
        } else {
            activeCameraTempFile?.delete()
            activeCameraTempFile = null
            activeCameraTempUri = null
        }
    }

    private val pickGalleryLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            attachPendingImage(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        applySystemBarInsets()
        setupRecyclerViews()
        setupTopBarAndDrawer()
        setupEmptyStateQuickHints()
        setupBottomInputBar()
        observeViewModel()

        // Always start on a fresh, blank "New Chat" screen on launch
        if (savedInstanceState == null) {
            viewModel.startNewChat()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    binding.drawerLayout.closeDrawer(GravityCompat.START)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun applySystemBarInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainRoot) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.drawerContent.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                view.paddingLeft,
                bars.top + 16,
                view.paddingRight,
                bars.bottom + 12
            )
            insets
        }
    }

    private fun setupRecyclerViews() {
        chatAdapter = ChatAdapter(
            allRules = viewModel.allWasteRules,
            onRaiseTicketClick = { message -> showRaiseTicketDialog(message) },
            onManualCategoryClick = { rule -> viewModel.selectManualCategory(rule) }
        )
        binding.rvChatMessages.apply {
            layoutManager = LinearLayoutManager(this@MainActivity).apply {
                stackFromEnd = false
            }
            adapter = chatAdapter
        }

        historyAdapter = HistoryAdapter(
            onSessionClick = { session ->
                viewModel.openSession(session)
                binding.drawerLayout.closeDrawer(GravityCompat.START)
            },
            onDeleteClick = { session ->
                viewModel.deleteSession(session)
            }
        )
        binding.drawerContent.rvChatHistory.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = historyAdapter
        }
    }

    private fun setupTopBarAndDrawer() {
        binding.btnMenu.setOnClickListener {
            binding.drawerLayout.openDrawer(GravityCompat.START)
        }

        binding.btnNewChatTop.setOnClickListener {
            clearPendingAttachment()
            viewModel.startNewChat()
        }

        binding.btnLoginTop.setOnClickListener {
            showGoogleSignInDialog()
        }

        binding.pillConnectivity.setOnClickListener {
            showHealthCheckDialog()
        }

        binding.drawerContent.btnNewChat.setOnClickListener {
            clearPendingAttachment()
            viewModel.startNewChat()
            binding.drawerLayout.closeDrawer(GravityCompat.START)
        }

        binding.drawerContent.btnAdminDashboard.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            if ((application as EcoSnapApplication).sessionRoleManager.isAdmin()) {
                startActivity(Intent(this, AdminDashboardActivity::class.java))
            }
        }

        binding.drawerContent.btnAdminWasteMap.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            if ((application as EcoSnapApplication).sessionRoleManager.isAdmin()) {
                startActivity(Intent(this, AdminMapActivity::class.java))
            }
        }

        binding.drawerContent.btnMyTickets.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            startActivity(Intent(this, TicketsActivity::class.java))
        }

        binding.drawerContent.btnHealthCheck.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            showHealthCheckDialog()
        }

        binding.drawerContent.btnDrawerLogin.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            showGoogleSignInDialog()
        }

        binding.drawerContent.btnDrawerSignOut.setOnClickListener {
            binding.drawerLayout.closeDrawer(GravityCompat.START)
            performSignOut()
        }
    }

    private fun setupEmptyStateQuickHints() {
        val hintChips = listOf(
            binding.chipHintPlastic,
            binding.chipHintBattery,
            binding.chipHintCardboard,
            binding.chipHintEwaste,
            binding.chipHintMetal,
            binding.chipHintMedical
        )
        for (chip in hintChips) {
            chip.setOnClickListener {
                viewModel.sendWasteQuery(userText = chip.text.toString(), imageUri = null)
            }
        }
    }

    private fun setupBottomInputBar() {
        binding.btnAttachPlus.setOnClickListener {
            showAttachmentBottomSheet()
        }

        binding.btnRemoveAttachment.setOnClickListener {
            clearPendingAttachment()
        }

        binding.btnSend.setOnClickListener {
            submitCurrentQuery()
        }

        binding.etMessageInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitCurrentQuery()
                true
            } else {
                false
            }
        }
    }

    private fun submitCurrentQuery() {
        val text = binding.etMessageInput.text?.toString()?.trim().orEmpty()
        val imageUri = pendingImageUri
        if (text.isEmpty() && imageUri == null) {
            Toast.makeText(this, "Attach a photo or enter a waste item", Toast.LENGTH_SHORT).show()
            return
        }
        binding.etMessageInput.text?.clear()
        clearPendingAttachment()
        viewModel.sendWasteQuery(userText = text.ifEmpty { null }, imageUri = imageUri)
    }

    private fun attachPendingImage(uri: Uri) {
        pendingImageUri = uri
        binding.layoutAttachmentPreview.visibility = View.VISIBLE
        Glide.with(this)
            .load(uri)
            .centerCrop()
            .into(binding.ivAttachedPreview)
    }

    private fun clearPendingAttachment() {
        pendingImageUri = null
        binding.layoutAttachmentPreview.visibility = View.GONE
        binding.ivAttachedPreview.setImageDrawable(null)
    }

    private fun showAttachmentBottomSheet() {
        val dialog = BottomSheetDialog(this)
        val sheetBinding = BottomSheetAttachmentBinding.inflate(layoutInflater)
        dialog.setContentView(sheetBinding.root)

        sheetBinding.optionCamera.setOnClickListener {
            dialog.dismiss()
            checkCameraPermissionAndLaunch()
        }

        sheetBinding.optionGallery.setOnClickListener {
            dialog.dismiss()
            try {
                pickGalleryLauncher.launch("image/*")
            } catch (e: Exception) {
                Toast.makeText(this, "Unable to open gallery: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        dialog.show()
    }

    private fun checkCameraPermissionAndLaunch() {
        when {
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED -> {
                launchCameraCapture()
            }
            shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) -> {
                MaterialAlertDialogBuilder(this)
                    .setTitle("Camera Access")
                    .setMessage("EcoSnap needs camera access to capture waste photos for on-device classification.")
                    .setPositiveButton("Allow") { _, _ ->
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                    .setNegativeButton("Not Now", null)
                    .show()
            }
            else -> {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }

    private fun launchCameraCapture() {
        try {
            val (tempFile, tempUri) = ImageProcessor.createCameraTempFile(this)
            activeCameraTempFile = tempFile
            activeCameraTempUri = tempUri
            takePictureLauncher.launch(tempUri)
        } catch (e: Exception) {
            Toast.makeText(this, "Camera unavailable: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    private fun fetchCurrentGpsCoordinates(
        onResult: (lat: Double?, lon: Double?, statusText: String, isLoading: Boolean) -> Unit
    ) {
        if (!hasLocationPermission()) {
            onResult(null, null, "Location permission required. Tap Refresh GPS.", false)
            return
        }

        onResult(null, null, "Acquiring GPS coordinates...", true)
        val tokenSource = CancellationTokenSource()

        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, tokenSource.token)
            .addOnSuccessListener { location ->
                if (location != null) {
                    val text = String.format(
                        Locale.US,
                        "GPS Locked: %.4f, %.4f",
                        location.latitude,
                        location.longitude
                    )
                    onResult(location.latitude, location.longitude, text, false)
                } else {
                    fusedLocationClient.lastLocation
                        .addOnSuccessListener { last ->
                            if (last != null) {
                                val text = String.format(
                                    Locale.US,
                                    "GPS Locked: %.4f, %.4f",
                                    last.latitude,
                                    last.longitude
                                )
                                onResult(last.latitude, last.longitude, text, false)
                            } else {
                                onResult(
                                    null,
                                    null,
                                    "Unable to get GPS fix. Enable device Location & tap Refresh GPS.",
                                    false
                                )
                            }
                        }
                        .addOnFailureListener { err ->
                            onResult(null, null, "GPS error: ${err.message}", false)
                        }
                }
            }
            .addOnFailureListener { err ->
                onResult(null, null, "GPS unavailable: ${err.message}", false)
            }
    }

    private fun showRaiseTicketDialog(aiMessage: ChatMessageEntity) {
        val dialogBinding = DialogRaiseTicketBinding.inflate(layoutInflater)
        val category = aiMessage.detectedCategory ?: "Recyclable Waste"
        var liveMinWeight = viewModel.getLiveMinWeightKg(category, aiMessage.minWeightKg ?: 1.0f)

        fun formatKg(value: Float): String =
            if (value % 1.0f == 0f) value.toInt().toString() else value.toString()

        dialogBinding.tvTicketCategorySummary.text = category
        dialogBinding.tvTicketMinWeightHint.text = "Minimum required weight: ${formatKg(liveMinWeight)} kg"

        val currentSession = viewModel.sessionState.value
        if (currentSession.isSignedIn && currentSession.userName.isNotBlank()) {
            dialogBinding.etUserName.setText(currentSession.userName)
        }

        lifecycleScope.launch {
            liveMinWeight = viewModel.fetchLiveMinWeightKg(category, aiMessage.minWeightKg ?: 1.0f)
            dialogBinding.tvTicketMinWeightHint.text = "Minimum required weight: ${formatKg(liveMinWeight)} kg"
        }

        val activeList = viewModel.activeMessages.value
        val aiIndex = activeList.indexOfFirst { it.messageId == aiMessage.messageId }
        val associatedUserMsg = if (aiIndex > 0) {
            activeList.subList(0, aiIndex).lastOrNull { it.sender == "USER" }
        } else {
            activeList.lastOrNull { it.sender == "USER" }
        }
        val associatedImagePath = associatedUserMsg?.imagePath
            ?: activeList.lastOrNull { it.sender == "USER" && !it.imagePath.isNullOrBlank() }?.imagePath

        viewModel.extractWeightFromText(associatedUserMsg?.textContent)?.let { detectedWeight ->
            dialogBinding.etWeightKg.setText(formatKg(detectedWeight))
        }

        var capturedLat: Double? = null
        var capturedLon: Double? = null

        fun updateGpsUi(lat: Double?, lon: Double?, message: String, isLoading: Boolean) {
            capturedLat = lat
            capturedLon = lon
            dialogBinding.tvGpsStatus.text = message
            dialogBinding.progressGps.visibility = if (isLoading) View.VISIBLE else View.GONE
            val colorRes = when {
                lat != null && lon != null -> R.color.status_online
                isLoading -> R.color.text_slate
                else -> R.color.danger_crimson
            }
            dialogBinding.tvGpsStatus.setTextColor(ContextCompat.getColor(this, colorRes))
        }

        fun requestOrFetchGps() {
            if (hasLocationPermission()) {
                fetchCurrentGpsCoordinates(::updateGpsUi)
            } else {
                updateGpsUi(null, null, "Requesting GPS permission...", true)
                locationPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }
        }

        activeGpsPermissionCallback = { granted ->
            if (granted) {
                fetchCurrentGpsCoordinates(::updateGpsUi)
            } else {
                updateGpsUi(
                    null,
                    null,
                    "Location permission denied. Allow GPS & tap Refresh GPS.",
                    false
                )
            }
        }

        dialogBinding.btnRefreshGps.setOnClickListener {
            requestOrFetchGps()
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Raise Collection Ticket")
            .setView(dialogBinding.root)
            .setPositiveButton("Submit Ticket", null)
            .setNegativeButton("Cancel", null)
            .create()

        dialog.setOnDismissListener {
            activeGpsPermissionCallback = null
        }

        dialog.setOnShowListener {
            requestOrFetchGps()

            val submitButton = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            submitButton.setOnClickListener {
                dialogBinding.tilUserName.error = null
                dialogBinding.tilPhoneNumber.error = null
                dialogBinding.tilWeightKg.error = null
                dialogBinding.tilPickupAddress.error = null

                val userNameInput = dialogBinding.etUserName.text?.toString()?.trim().orEmpty()
                    .ifEmpty { "EcoSnap User" }
                val phoneInput = dialogBinding.etPhoneNumber.text?.toString()?.trim().orEmpty()
                val weightInput = dialogBinding.etWeightKg.text?.toString()?.trim()?.toFloatOrNull()
                val addressInput = dialogBinding.etPickupAddress.text?.toString()?.trim().orEmpty()

                var hasError = false
                if (phoneInput.filter { it.isDigit() }.length < 7) {
                    dialogBinding.tilPhoneNumber.error = "Enter a valid phone number"
                    hasError = true
                }

                val minFormatted = formatKg(liveMinWeight)
                if (weightInput == null || weightInput <= 0f) {
                    dialogBinding.tilWeightKg.error = "Enter a valid weight in kg"
                    hasError = true
                } else if (weightInput < liveMinWeight) {
                    dialogBinding.tilWeightKg.error =
                        "Minimum $minFormatted kg required for $category pickup"
                    hasError = true
                }

                if (addressInput.length < 5) {
                    dialogBinding.tilPickupAddress.error = "Enter a valid pickup address"
                    hasError = true
                }

                val lat = capturedLat
                val lon = capturedLon
                if (lat == null || lon == null) {
                    updateGpsUi(
                        null,
                        null,
                        "Valid GPS lock required before submitting. Tap Refresh GPS.",
                        false
                    )
                    Toast.makeText(
                        this,
                        "GPS coordinates are required to submit a ticket.",
                        Toast.LENGTH_SHORT
                    ).show()
                    hasError = true
                }

                if (!hasError && weightInput != null && lat != null && lon != null) {
                    viewModel.raiseCollectionTicket(
                        sourceMessage = aiMessage,
                        userName = userNameInput,
                        phoneNumber = phoneInput,
                        weightKg = weightInput,
                        address = addressInput,
                        latitude = lat,
                        longitude = lon,
                        imagePath = associatedImagePath
                    ) { ticket ->
                        dialog.dismiss()
                        Snackbar.make(
                            binding.root,
                            "Ticket ${ticket.ticketId} saved with GPS lock!",
                            Snackbar.LENGTH_LONG
                        ).setAction("View Tickets") {
                            startActivity(Intent(this, TicketsActivity::class.java))
                        }.show()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showGoogleSignInDialog() {
        val dialogBinding = DialogLoginPlaceholderBinding.inflate(layoutInflater)
        val session = viewModel.sessionState.value
        val isAdmin = session.role == SessionRoleManager.Role.ADMIN

        if (session.isSignedIn) {
            dialogBinding.cardSignedInAccount.visibility = View.VISIBLE
            dialogBinding.btnDialogSignOut.visibility = View.VISIBLE
            dialogBinding.btnContinueWithGoogle.text = "Switch Google Account"
            dialogBinding.tvAuthSubtitle.text = if (isAdmin) {
                "Signed in with Admin allowlist access. Admin Dashboard & osmdroid Map are unlocked."
            } else {
                "Signed in as standard EcoSnap User."
            }
            dialogBinding.tvDialogUserName.text = session.userName
            dialogBinding.tvDialogUserEmail.text = session.userEmail
            dialogBinding.tvDialogRoleBadge.text = session.role.key
            Glide.with(this)
                .load(session.photoUrl)
                .placeholder(R.drawable.ic_login)
                .error(R.drawable.ic_login)
                .circleCrop()
                .into(dialogBinding.ivDialogProfilePhoto)
        } else {
            dialogBinding.cardSignedInAccount.visibility = View.GONE
            dialogBinding.btnDialogSignOut.visibility = View.GONE
            dialogBinding.btnContinueWithGoogle.text = "Continue with Google"
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dialogBinding.root)
            .create()

        dialogBinding.btnContinueWithGoogle.setOnClickListener {
            dialogBinding.btnContinueWithGoogle.isEnabled = false
            dialogBinding.btnDialogSignOut.isEnabled = false
            dialogBinding.progressGoogleSignIn.visibility = View.VISIBLE

            val googleAuthManager = (application as EcoSnapApplication).googleAuthManager
            lifecycleScope.launch {
                val result = googleAuthManager.signInWithGoogle(this@MainActivity)
                dialogBinding.progressGoogleSignIn.visibility = View.GONE
                dialogBinding.btnContinueWithGoogle.isEnabled = true
                dialogBinding.btnDialogSignOut.isEnabled = true

                when (result) {
                    is GoogleAuthManager.AuthResult.Success -> {
                        dialog.dismiss()
                        val roleLabel = result.session.role.key
                        Snackbar.make(
                            binding.root,
                            "Signed in as ${result.session.userName} ($roleLabel)",
                            Snackbar.LENGTH_LONG
                        ).show()
                    }
                    is GoogleAuthManager.AuthResult.Cancelled -> {
                        Snackbar.make(
                            binding.root,
                            "Google Sign-In cancelled.",
                            Snackbar.LENGTH_SHORT
                        ).show()
                    }
                    is GoogleAuthManager.AuthResult.Error -> {
                        dialog.dismiss()
                        Snackbar.make(
                            binding.root,
                            result.message,
                            Snackbar.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }

        dialogBinding.btnDialogSignOut.setOnClickListener {
            dialog.dismiss()
            performSignOut()
        }

        dialog.show()
    }

    private fun performSignOut() {
        viewModel.signOut(this) {
            Snackbar.make(
                binding.root,
                "Signed out. Active role reset to USER.",
                Snackbar.LENGTH_SHORT
            ).show()
        }
    }

    private fun showHealthCheckDialog() {
        val dialogBinding = DialogHealthCheckBinding.inflate(layoutInflater)
        val currentReport = viewModel.healthReport.value
        dialogBinding.tvHealthReportBody.text =
            currentReport?.toFormattedReport() ?: "Running system diagnostics..."

        viewModel.runHealthDiagnostics()

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("EcoSnap Diagnostics")
            .setView(dialogBinding.root)
            .setPositiveButton("Close", null)
            .setNeutralButton("Re-Verify") { _, _ ->
                viewModel.runHealthDiagnostics()
                Toast.makeText(
                    this,
                    "Diagnostics refreshed (see Logcat EcoSnapHealthCheck)",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .create()
        dialog.show()
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.sessionState.collect { session ->
                        val isAdmin = session.role == SessionRoleManager.Role.ADMIN
                        binding.tvAdminModeBadge.visibility = if (isAdmin) View.VISIBLE else View.GONE
                        binding.drawerContent.tvDrawerAdminBadge.visibility =
                            if (isAdmin) View.VISIBLE else View.GONE
                        binding.drawerContent.layoutAdminDrawerSection.visibility =
                            if (isAdmin) View.VISIBLE else View.GONE

                        if (session.isSignedIn) {
                            binding.btnLoginTop.text = if (isAdmin) {
                                "Admin"
                            } else {
                                session.userName.substringBefore(" ").take(10).ifEmpty { "Account" }
                            }
                            binding.drawerContent.cardDrawerProfile.visibility = View.VISIBLE
                            binding.drawerContent.tvDrawerUserName.text = session.userName
                            binding.drawerContent.tvDrawerUserEmail.text = session.userEmail
                            binding.drawerContent.tvDrawerRoleBadge.text = session.role.key
                            binding.drawerContent.tvDrawerLoginLabel.text = "Google Account (${session.role.key})"
                            Glide.with(this@MainActivity)
                                .load(session.photoUrl)
                                .placeholder(R.drawable.ic_login)
                                .error(R.drawable.ic_login)
                                .circleCrop()
                                .into(binding.drawerContent.ivDrawerProfilePhoto)
                        } else {
                            binding.btnLoginTop.text = getString(R.string.login)
                            binding.drawerContent.cardDrawerProfile.visibility = View.GONE
                            binding.drawerContent.tvDrawerLoginLabel.text = "Sign in with Google"
                        }
                    }
                }

                launch {
                    viewModel.activeSessionTitle.collect { title ->
                        binding.tvToolbarTitle.text = title
                    }
                }

                launch {
                    viewModel.activeSessionId.collect { sessionId ->
                        historyAdapter.activeSessionId = sessionId
                    }
                }

                launch {
                    viewModel.activeMessages.collect { messages ->
                        val isEmpty = messages.isEmpty()
                        binding.layoutEmptyState.visibility = if (isEmpty) View.VISIBLE else View.GONE
                        binding.rvChatMessages.visibility = if (isEmpty) View.GONE else View.VISIBLE
                        chatAdapter.submitList(messages) {
                            if (messages.isNotEmpty()) {
                                binding.rvChatMessages.scrollToPosition(messages.size - 1)
                            }
                        }
                    }
                }

                launch {
                    viewModel.sessions.collect { sessions ->
                        historyAdapter.submitList(sessions)
                        binding.drawerContent.tvEmptyHistory.visibility =
                            if (sessions.isEmpty()) View.VISIBLE else View.GONE
                    }
                }

                launch {
                    viewModel.tickets.collect { tickets ->
                        binding.drawerContent.tvTicketCountBadge.text = tickets.size.toString()
                    }
                }

                launch {
                    viewModel.isAnalyzing.collect { analyzing ->
                        binding.layoutAnalyzingBar.visibility = if (analyzing) View.VISIBLE else View.GONE
                        binding.btnSend.isEnabled = !analyzing
                    }
                }

                launch {
                    viewModel.connectivityState.collect { status ->
                        if (status.isOnline) {
                            binding.dotConnectivity.backgroundTintList =
                                ColorStateList.valueOf(ContextCompat.getColor(this@MainActivity, R.color.status_online))
                            binding.tvConnectivityStatus.text = "${status.transportLabel} • Local AI Ready"
                            binding.bannerOffline.visibility = View.GONE
                        } else {
                            binding.dotConnectivity.backgroundTintList =
                                ColorStateList.valueOf(ContextCompat.getColor(this@MainActivity, R.color.status_offline))
                            binding.tvConnectivityStatus.text = "Offline • 100% Local AI"
                            binding.bannerOffline.visibility = View.VISIBLE
                        }
                    }
                }

                launch {
                    viewModel.errorEvent.collect { err ->
                        if (err != null) {
                            Snackbar.make(binding.root, err, Snackbar.LENGTH_LONG).show()
                            viewModel.clearErrorEvent()
                        }
                    }
                }
            }
        }
    }
}
