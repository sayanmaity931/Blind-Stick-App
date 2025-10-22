package com.example.offlinecamvoice

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.telephony.SmsManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

class LocationService : Service() {
    private var isProcessing = false

    companion object {
        const val ACTION_LOCATION_SENT = "com.example.offlinecamvoice.LOCATION_SENT"
        const val ACTION_LOCATION_FAILED = "com.example.offlinecamvoice.LOCATION_FAILED"
        const val EXTRA_RECIPIENT_NAME = "recipient_name"
    }

    override fun onCreate() {
        super.onCreate()
        // IMPORTANT: Do NOT create or use a separate TtsHelper here.
        // Keep TTS centralized in the Activity to avoid audio focus and recognizer interference.
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val recipientName = intent?.getStringExtra("recipient_name")
        val phoneNumber = intent?.getStringExtra("phone_number")

        if (recipientName != null && phoneNumber != null && !isProcessing) {
            isProcessing = true
            processLocationRequest(recipientName, phoneNumber)
        } else {
            Log.e("LocationService", "Missing recipient or phone number")
            sendFailureBroadcast()
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun processLocationRequest(recipientName: String, phoneNumber: String) {
        CoroutineScope(Dispatchers.Main).launch {
            try {
                Log.d("LocationService", "Fetching location for $recipientName")
                val location = fetchLocationWithTimeout(10000L)
                if (location != null) {
                    sendLocationSMS(recipientName, phoneNumber, location)
                } else {
                    Log.w("LocationService", "Unable to get location")
                    sendFailureBroadcast()
                }
            } catch (e: Exception) {
                Log.e("LocationService", "Error processing location request", e)
                sendFailureBroadcast()
            } finally {
                isProcessing = false
                stopSelf()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun fetchLocationWithTimeout(timeoutMillis: Long): Location? =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val lm = getSystemService(LOCATION_SERVICE) as LocationManager

                val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                    .filter { provider ->
                        try {
                            lm.isProviderEnabled(provider)
                        } catch (_: Exception) {
                            false
                        }
                    }

                var bestLocation: Location? = null
                for (provider in providers) {
                    try {
                        val loc = lm.getLastKnownLocation(provider)
                        if (loc != null && (bestLocation == null || loc.accuracy < bestLocation.accuracy)) {
                            bestLocation = loc
                        }
                    } catch (_: Exception) {
                    }
                }

                if (bestLocation != null && System.currentTimeMillis() - bestLocation.time < 30000) {
                    cont.resume(bestLocation)
                    return@suspendCancellableCoroutine
                }

                if (providers.isEmpty()) {
                    cont.resume(bestLocation)
                    return@suspendCancellableCoroutine
                }

                val locationCallback = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (cont.isActive) {
                            cont.resume(location)
                            try {
                                lm.removeUpdates(this)
                            } catch (_: Exception) { }
                        }
                    }
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                }

                val chosen = providers.first()
                try {
                    lm.requestLocationUpdates(chosen, 0L, 0f, locationCallback, Looper.getMainLooper())
                    Handler(Looper.getMainLooper()).postDelayed({
                        if (cont.isActive) {
                            try { lm.removeUpdates(locationCallback) } catch (_: Exception) {}
                            cont.resume(bestLocation)
                        }
                    }, timeoutMillis)

                    cont.invokeOnCancellation {
                        try { lm.removeUpdates(locationCallback) } catch (_: Exception) {}
                    }
                } catch (e: Exception) {
                    cont.resume(bestLocation)
                }
            }
        }

    private suspend fun sendLocationSMS(recipientName: String, phoneNumber: String, location: Location) {
        withContext(Dispatchers.IO) {
            try {
                val lat = location.latitude
                val lng = location.longitude
                val mapsLink = "https://maps.google.com/?q=$lat,$lng"
                val message = "My location: $mapsLink"

                val smsManager = SmsManager.getDefault()
                smsManager.sendTextMessage(phoneNumber, null, message, null, null)

                Log.d("LocationService", "SMS sent to $recipientName")
                sendSuccessBroadcast(recipientName)
            } catch (e: Exception) {
                Log.e("LocationService", "Failed to send SMS", e)
                sendFailureBroadcast()
            }
        }
    }

    private fun sendSuccessBroadcast(recipientName: String) {
        val intent = Intent(ACTION_LOCATION_SENT).apply {
            putExtra(EXTRA_RECIPIENT_NAME, recipientName)
        }
        sendBroadcast(intent)
        Log.d("LocationService", "Success broadcast sent for $recipientName")
    }

    private fun sendFailureBroadcast() {
        val intent = Intent(ACTION_LOCATION_FAILED)
        sendBroadcast(intent)
        Log.d("LocationService", "Failure broadcast sent")
    }

    override fun onBind(intent: Intent?): IBinder? = null
}