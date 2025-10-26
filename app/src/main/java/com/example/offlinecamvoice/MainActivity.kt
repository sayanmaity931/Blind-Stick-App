package com.example.offlinecamvoice

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.location.Location
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.example.offlinecamvoice.db.AppDatabase
import com.example.offlinecamvoice.db.Contact
import com.example.offlinecamvoice.db.ContactDao
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.osmdroid.util.GeoPoint

@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : ComponentActivity() {

    private lateinit var ttsHelper: TtsHelper
    private lateinit var voiceController: VoiceController
    private lateinit var contactDao: ContactDao
    private lateinit var fusedClient: FusedLocationProviderClient

    // Navigation state
    private var currentLocation by mutableStateOf<GeoPoint?>(null)
    private var routePoints by mutableStateOf<List<GeoPoint>>(emptyList())
    private var destination by mutableStateOf<GeoPoint?>(null)
    private var isNavigating by mutableStateOf(false)
    private var currentStep by mutableStateOf("")
    private var navigationService: NavigationService? = null

    private var pendingLocationRecipient: String? = null

    private val navigationConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as NavigationService.LocalBinder
            navigationService = binder.getService()

            // Listen for navigation updates
            navigationService?.setNavigationListener(object : NavigationService.NavigationListener {
                override fun onStepUpdate(instruction: String, stepLocation: GeoPoint) {
                    currentStep = instruction
                    Log.d("MainActivity", "Step update: $instruction")
                }

                override fun onNavigationStarted(route: List<GeoPoint>) {
                    isNavigating = true
                    routePoints = route
                    Log.d("MainActivity", "Navigation started with ${route.size} points")
                }

                override fun onNavigationEnded() {
                    isNavigating = false
                    routePoints = emptyList()
                    destination = null
                    currentStep = ""
                    Log.d("MainActivity", "Navigation ended")
                }

                override fun onLocationUpdate(location: GeoPoint) {
                    currentLocation = location
                }

                override fun onRouteCalculated(steps: List<OSRMRouter.RouteStep>) {
                    routePoints = steps.map { GeoPoint(it.lat, it.lon) }
                    Log.d("MainActivity", "Route calculated with ${steps.size} steps")
                }
            })
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            navigationService = null
        }
    }

    @SuppressLint("MissingPermission", "DefaultLocale")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        ttsHelper = TtsHelper(this)
        contactDao = AppDatabase.getInstance(applicationContext).contactDao()

        voiceController = VoiceController(
            context = this,
            ttsHelper = ttsHelper,
            contactDao = contactDao,
            placeCall = { phone -> placeCall(phone) },
            startDetection = { },
            stopDetection = { },
            allowCalls = { true },
            sendLocation = { name -> sendLocationCommand(name) },
            startNavigation = { dest -> startNavigation(dest) },
            stopNavigation = { stopNavigation() },
            requestWhereAmI = { announceCurrentLocation() },
            triggerSos = { triggerSOS() }
        )

        // Start location updates for map
        startLocationUpdatesForMap()

        // Bind to NavigationService
        val intent = Intent(this, NavigationService::class.java)
        bindService(intent, navigationConnection, Context.BIND_AUTO_CREATE)

        // Request permissions
        val permissionReq =
            registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms ->
                val micOk = perms[Manifest.permission.RECORD_AUDIO] == true
                val locOk = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true
                if (micOk) {
                    voiceController.startListening()
                } else {
                    ttsHelper.speak("Microphone permission required", true)
                }
                if (!locOk) ttsHelper.speak("Location permission required for navigation", true)
            }

        permissionReq.launch(
            arrayOf(
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.SEND_SMS,
                Manifest.permission.CALL_PHONE
            )
        )

        setContent {
            val listening by voiceController.isListening.collectAsState(initial = false)
            val speaking by ttsHelper.isSpeaking.collectAsState(initial = false)
            var showAddContactDialog by remember { mutableStateOf(false) }
            var mapDownload by remember { mutableStateOf(false) }

            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                if (isNavigating) "🚗 Navigating" else "Accessible Offline Navigation"
                            )
                        },
                        actions = {
                            if (isNavigating) {
                                IconButton(onClick = { stopNavigation() }) {
                                    Icon(
                                        Icons.Default.Clear,
                                        contentDescription = "Stop Navigation",
                                        tint = Color.Red
                                    )
                                }
                            }
                        }
                    )
                },
                floatingActionButton = {
                    FloatingActionButton(onClick = { showAddContactDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Add Contact")
                    }
                }
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Status display
                    Text(
                        text = when {
                            listening -> "🎤 Listening..."
                            isNavigating -> "🚗 Navigating..."
                            else -> "✅ Ready"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        color = when {
                            listening -> Color.Blue
                            isNavigating -> Color(0xFF2E7D32)
                            else -> Color.Gray
                        }
                    )

                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Voice: ${if (speaking) "Speaking" else "Silent"}",
                        style = MaterialTheme.typography.bodyMedium
                    )

                    // Navigation status display
                    if (isNavigating) {
                        Spacer(Modifier.height(12.dp))
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E8))
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    "🚗 Navigation Active",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color(0xFF2E7D32)
                                )
                                Spacer(Modifier.height(8.dp))

                                if (currentStep.isNotEmpty()) {
                                    Text(
                                        "Next: $currentStep",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color(0xFF1B5E20)
                                    )
                                    Spacer(Modifier.height(4.dp))
                                }

                                destination?.let { dest ->
                                    Text(
                                        "Destination: ${
                                            String.format(
                                                "%.4f, %.4f",
                                                dest.latitude,
                                                dest.longitude
                                            )
                                        }",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.Gray
                                    )
                                }

                                if (routePoints.isNotEmpty()) {
                                    Text(
                                        "Route points: ${routePoints.size}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.Gray
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    // Map display
                    Box(modifier = Modifier.fillMaxWidth().height(600.dp).clipToBounds()) {
                        MapScreen(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(8.dp),
                            currentLocation = currentLocation,
                            routePoints = routePoints,
                            destination = destination
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    // Download map button
//                    Button(
//                        onClick = { mapDownload = true },
//                        modifier = Modifier.fillMaxWidth(),
//                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2196F3))
//                    ) {
//                        Text("Download City Map (Offline)")
//                    }

                    // Quick navigation buttons for testing
                    if (!isNavigating) {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            "Quick Navigation Test:",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center
                        )
                    }
                }

                // Add Contact Dialog
                if (showAddContactDialog) {
                    AddContactDialog(
                        onDismiss = { showAddContactDialog = false },
                        onAddContact = { name, phone ->
                            lifecycleScope.launch(Dispatchers.IO) {
                                val contact = Contact(name = name, phone = phone)
                                contactDao.insert(contact)
                                ttsHelper.speak("Contact $name added successfully", true)
                            }
                        }
                    )
                }

                // Map Download Dialog
                if (mapDownload) {
                    AlertDialog(
                        onDismissRequest = { mapDownload = false },
                        text = {
                            DownloadMapScreen(
                                context = this@MainActivity,
                                modifier = Modifier.fillMaxSize()
                            )
                        },
                        confirmButton = {
                            Button(onClick = { mapDownload = false }) {
                                Text("Close")
                            }
                        }
                    )
                }
            }
        }
    }

    // Start location updates for map display
    @SuppressLint("MissingPermission")
    private fun startLocationUpdatesForMap() {
        if (ActivityCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val locationRequest =
            LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 5000L)
                .setMinUpdateIntervalMillis(3000L)
                .build()

        val locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { location ->
                    currentLocation = GeoPoint(location.latitude, location.longitude)
                }
            }
        }

        fusedClient.requestLocationUpdates(locationRequest, locationCallback, null)
    }

    private fun placeCall(phone: String) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE)
            == PackageManager.PERMISSION_GRANTED
        ) {
            val intent = Intent(Intent.ACTION_CALL).apply {
                data = "tel:$phone".toUri()
            }
            startActivity(intent)
        } else {
            ttsHelper.speak("Call permission not granted", true)
        }
    }

    private fun sendLocationCommand(recipientName: String) {
        ttsHelper.speak("Sending location to $recipientName", true)

        lifecycleScope.launch {
            val contact = withContext(Dispatchers.IO) {
                contactDao.findByName(recipientName)
            }

            val hasLocation = ContextCompat.checkSelfPermission(
                this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            val hasSMS = ContextCompat.checkSelfPermission(
                this@MainActivity, Manifest.permission.SEND_SMS
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasLocation || !hasSMS) {
                pendingLocationRecipient = recipientName
                requestPermissions(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.SEND_SMS
                    ), 123
                )
                ttsHelper.speak("Requesting permissions to send location", true)
                return@launch
            }

            val intent = Intent(this@MainActivity, LocationFetchService::class.java).apply {
                putExtra("recipient_name", recipientName)
                putExtra("phone_number", contact?.phone)
            }
            startService(intent)
        }
    }

    private fun parseCoordinates(text: String): Pair<Double, Double>? {
        val trimmed = text.trim()
        val coordRegex = Regex("""(-?\d+(\.\d+)?)[,\s]+(-?\d+(\.\d+)?)""")
        val m = coordRegex.find(trimmed)
        if (m != null) {
            val lat = m.groupValues[1].toDoubleOrNull()
            val lon = m.groupValues[3].toDoubleOrNull()
            if (lat != null && lon != null) return lat to lon
        }
        val regex2 = Regex(
            """lat[:\s]*(-?\d+(\.\d+)?)\D+lon[:\s]*(-?\d+(\.\d+)?)""",
            RegexOption.IGNORE_CASE
        )
        val m2 = regex2.find(trimmed)
        if (m2 != null) {
            val lat = m2.groupValues[1].toDoubleOrNull()
            val lon = m2.groupValues[3].toDoubleOrNull()
            if (lat != null && lon != null) return lat to lon
        }
        return null
    }

    private fun startNavigation(destinationInput: String) {
        // Try coordinate parse first
        val coords = parseCoordinates(destinationInput)
        if (coords != null) {
            val (lat, lon) = coords
            ttsHelper.speak("Starting navigation to coordinates", true)
            destination = GeoPoint(lat, lon)

            val intent = Intent(this, NavigationService::class.java).apply {
                putExtra("dest_lat", lat)
                putExtra("dest_lon", lon)
                putExtra("destination_name", "Coordinates $lat, $lon")
            }
            ContextCompat.startForegroundService(this, intent)
            return
        }

        // POI lookup
        lifecycleScope.launch(Dispatchers.IO) {
            val poiRepo = POIRepository(this@MainActivity)
            val poi = poiRepo.findBestMatch(destinationInput)
            withContext(Dispatchers.Main) {
                if (poi != null) {
                    ttsHelper.speak("Starting navigation to ${poi.name}", true)
                    destination = GeoPoint(poi.lat, poi.lon)

                    val intent = Intent(this@MainActivity, NavigationService::class.java).apply {
                        putExtra("dest_lat", poi.lat)
                        putExtra("dest_lon", poi.lon)
                        putExtra("destination_name", poi.name)
                    }
                    ContextCompat.startForegroundService(this@MainActivity, intent)
                } else {
                    ttsHelper.speak(
                        "Destination '$destinationInput' not found. Try coordinates like '22.5858, 88.3436'",
                        true
                    )
                }
            }
        }
    }

    private fun stopNavigation() {
        ttsHelper.speak("Stopping navigation", true)
        stopService(Intent(this, NavigationService::class.java))
        isNavigating = false
        destination = null
        routePoints = emptyList()
        currentStep = ""
    }

    private fun announceCurrentLocation() {
        ttsHelper.speak("Fetching your current location", true)
        lifecycleScope.launch {
            val location = getCurrentLocation()
            if (location != null) {
                ttsHelper.speak(
                    "Your current location is ${location.latitude}, ${location.longitude}",
                    true
                )
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun getCurrentLocation(): Location? = withContext(Dispatchers.Main) {
        if (ActivityCompat.checkSelfPermission(
                this@MainActivity,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return@withContext null
        }
        suspendCancellableCoroutine<Location?> { cont ->
            fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { loc -> cont.resume(loc, null) }
                .addOnFailureListener { e -> cont.resume(null, null) }
        }
    }

    private fun triggerSOS() {
        ttsHelper.speak("Sending SOS location to your emergency contact", true)
        val intent = Intent(this, LocationFetchService::class.java).apply {
            putExtra("sos", true)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        voiceController.stopListening()
        ttsHelper.shutdown()
        unbindService(navigationConnection)
        stopNavigation()
    }
}

@Composable
fun AddContactDialog(
    onDismiss: () -> Unit,
    onAddContact: (String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add New Contact") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("Phone Number") },
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank() && phone.isNotBlank()) {
                        onAddContact(name, phone)
                        onDismiss()
                    }
                },
                enabled = name.isNotBlank() && phone.isNotBlank()
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            Button(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}