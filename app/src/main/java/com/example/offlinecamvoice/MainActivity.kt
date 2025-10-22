package com.example.offlinecamvoice

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.offlinecamvoice.db.AppDatabase
import com.example.offlinecamvoice.db.Contact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var ttsHelper: TtsHelper
    private lateinit var voiceController: VoiceController
    private val contactDao by lazy { AppDatabase.getInstance(applicationContext).contactDao() }
    private var pendingLocationRecipient: String? = null
    private var pendingCallNumber: String? = null

    private val locationServiceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                LocationService.ACTION_LOCATION_SENT -> {
                    val recipientName = intent.getStringExtra(LocationService.EXTRA_RECIPIENT_NAME)
                    Log.d("MainActivity", "Location sent successfully to $recipientName")
                    recipientName?.let { ttsHelper.speak("Location sent to $it", true) }
                    restartVoiceListening()
                }
                LocationService.ACTION_LOCATION_FAILED -> {
                    Log.d("MainActivity", "Location sending failed")
                    ttsHelper.speak("Failed to send location", true)
                    restartVoiceListening()
                }
            }
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        ttsHelper = TtsHelper(this)
        voiceController = VoiceController(
            context = this,
            ttsHelper = ttsHelper,
            contactDao = contactDao,
            placeCall = { phone -> tryPlaceCall(phone) },
            startDetection = { /* no-op */ },
            stopDetection = { /* no-op */ },
            allowCalls = { true },
            sendLocation = { recipientName -> handleSendLocationCommand(recipientName) }
        )

        val filter = IntentFilter().apply {
            addAction(LocationService.ACTION_LOCATION_SENT)
            addAction(LocationService.ACTION_LOCATION_FAILED)
        }
        registerReceiver(locationServiceReceiver, filter)

        // request mic permission and start listening once allowed
        val audioPermissionRequest =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) {
                    lifecycleScope.launch {
                        delay(500)
                        voiceController.startListening()
                    }
                } else {
                    ttsHelper.speak("Microphone permission is required", true)
                }
            }
        audioPermissionRequest.launch(Manifest.permission.RECORD_AUDIO)

        setContent {
            val showAddContactDialog = remember { mutableStateOf(false) }
            val listening by voiceController.isListening.collectAsState(initial = false)
            val speaking by ttsHelper.isSpeaking.collectAsState(initial = false)

            Scaffold(
                floatingActionButton = {
                    FloatingActionButton(onClick = { showAddContactDialog.value = true }) {
                        Icon(imageVector = Icons.Default.Add, contentDescription = "Add Contact")
                    }
                }
            ) { paddingValues ->
                Column(
                    modifier = Modifier
                        .padding(paddingValues)
                        .fillMaxSize()
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Voice Assistant", style = MaterialTheme.typography.headlineSmall)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Say 'call name' or 'send my location to name'", style = MaterialTheme.typography.bodyMedium)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = if (listening) "Listening" else "Idle")
                        Text(text = if (speaking) "Speaking" else "Silent")
                    }
                }

                if (showAddContactDialog.value) {
                    AddContactDialog(
                        onDismiss = { showAddContactDialog.value = false },
                        onAddContact = { name, phone ->
                            lifecycleScope.launch(Dispatchers.IO) {
                                val contact = Contact(name = name, phone = phone)
                                contactDao.insert(contact)
                                withContext(Dispatchers.Main) {
                                    ttsHelper.speak("Contact $name added", true)
                                }
                            }
                        }
                    )
                }
            }
        }
    }
    private fun tryPlaceCall(phone: String) {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CALL_PHONE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingCallNumber = phone // Store phone number for permission result
            requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), 124)
        } else {
            placeCallImmediate(phone)
        }
    }

    private fun placeCallImmediate(phone: String) {
        try {
            val callIntent = Intent(Intent.ACTION_CALL, Uri.parse("tel:$phone"))
            startActivity(callIntent)
            Log.d("MainActivity", "Initiating call to $phone")
        } catch (e: Exception) {
            Log.e("MainActivity", "Failed to place call to $phone", e)
            ttsHelper.speak("Failed to place call", true)
            restartVoiceListening()
        }
    }

    private fun restartVoiceListening() {
        lifecycleScope.launch {
            // wait until Activity TTS finishes speaking
            while (ttsHelper.isSpeaking.value) {
                delay(100)
            }
            // Pause/resume sequence to ensure a clean restart
            voiceController.pauseListening()
            delay(200)
            voiceController.resumeListening()
            Log.d("MainActivity", "Voice listening restarted")
        }
    }

    private fun handleSendLocationCommand(recipientName: String) {
        lifecycleScope.launch {
            // Pause recognizer, then perform lookup & start service
            voiceController.pauseListening()

            val contact = withContext(Dispatchers.IO) {
                contactDao.findByName(recipientName)
            }

            if (contact == null) {
                ttsHelper.speak("Contact $recipientName not found", true)
                delay(2000)
                restartVoiceListening()
                return@launch
            }

            val hasLocation = ContextCompat.checkSelfPermission(
                this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            val hasSMS = ContextCompat.checkSelfPermission(
                this@MainActivity, Manifest.permission.SEND_SMS
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasLocation || !hasSMS) {
                pendingLocationRecipient = recipientName
                requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.SEND_SMS), 123)
                ttsHelper.speak("Requesting permissions to send location", true)
                return@launch
            }

            val intent = Intent(this@MainActivity, LocationService::class.java).apply {
                putExtra("recipient_name", recipientName)
                putExtra("phone_number", contact.phone)
            }
            startService(intent)
        }
    }

    override fun onPause() {
        super.onPause()
        // Pause listening but keep the TTS speaking-listener attached so we don't get flicker
        voiceController.pauseListening()
        Log.d("MainActivity", "onPause: Paused voice listening (preserved TTS listener)")
    }

    override fun onResume() {
        super.onResume()
        // Ensure we resume listening after a small delay (and permission check)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            lifecycleScope.launch {
                delay(300)
                voiceController.resumeListening()
                Log.d("MainActivity", "onResume: Resumed voice listening")
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(locationServiceReceiver)
        } catch (e: Exception) {
            Log.e("MainActivity", "Error unregistering receiver", e)
        }
        // Full stop and cleanup on destroy
        voiceController.stopListening()
        ttsHelper.shutdown()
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