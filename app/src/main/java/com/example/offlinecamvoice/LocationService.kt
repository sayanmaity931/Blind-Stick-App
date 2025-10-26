package com.example.offlinecamvoice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.telephony.SmsManager
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.example.offlinecamvoice.TtsHelper
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

class LocationFetchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var fused: FusedLocationProviderClient
    private lateinit var tts: TtsHelper

    override fun onCreate() {
        super.onCreate()
        fused = LocationServices.getFusedLocationProviderClient(this)
        tts = TtsHelper(this)
        startForeground(301, createNotification("Fetching location"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val sos = intent?.getBooleanExtra("sos", false) == true
        val recipientNumber = intent?.getStringExtra("phone_number") ?: "+919051330192" // replace with trusted contact management
        val recipientName = intent?.getStringExtra("recipient_name") ?: "M"
        
        scope.launch {
            val loc = getCurrentLocationOrNull()
            if (loc != null) {
                val maps = "https://maps.google.com/?q=${loc.latitude},${loc.longitude}"
                val message = if (sos) "SOS! My location: $maps" else "My location: $maps"
                try {
                    val sms = SmsManager.getDefault()
                    sms.sendTextMessage(recipientNumber, null, message, null, null)
                    if(!sos) tts.speak("Location sent to $recipientName", true)
                    else tts.speak("Location sent", true)
                } catch (e: Exception) {
                    tts.speak("Failed to send SMS", true)
                }
            } else {
                tts.speak("Unable to get current location", true)
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun getCurrentLocationOrNull(): Location? = withContext(Dispatchers.Main) {
        if (ActivityCompat.checkSelfPermission(this@LocationFetchService, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ActivityCompat.checkSelfPermission(this@LocationFetchService, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return@withContext null
        }

        suspendCoroutine { cont ->
            fused.getCurrentLocation(com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { loc -> cont.resume(loc) }
                .addOnFailureListener { e -> cont.resume(null) }
        }
    }

    private fun createNotification(text: String): Notification {
        val channelId = "location_fetch_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(channelId, "Location Fetch", NotificationManager.IMPORTANCE_LOW))
        }
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Location Fetch")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() { super.onDestroy(); scope.cancel() }
}