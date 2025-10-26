package com.example.offlinecamvoice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.telephony.SmsManager
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.example.offlinecamvoice.POIRepository
import com.example.offlinecamvoice.TtsHelper
import com.google.android.gms.location.*
import kotlinx.coroutines.*
import kotlin.math.max

/**
 * NavigationService updated to use FusedLocationProviderClient for current location and location updates.
 * It also demonstrates integration with a GraphHopperRouter (see GraphHopperRouter.kt).
 *
 * Important:
 * - This implementation asks for location updates in a battery-friendly way for walking.
 * - On Android 11+ you must ensure you have foreground location permission when running this service.
 */
//class NavigationService : Service() {
//    private val TAG = "NavigationService"
//    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
//    private lateinit var tts: TtsHelper
//    private lateinit var poiRepo: POIRepository
//    private var vibrator: Vibrator? = null
//
//    private lateinit var fusedClient: FusedLocationProviderClient
//    private lateinit var locationRequest: LocationRequest
//    private var locationCallback: LocationCallback? = null
//
//    private var destinationLat: Double? = null
//    private var destinationLon: Double? = null
//
//    private var isNavigating = false
//    private var routeSteps: List<OSRMRouter.RouteStep> = emptyList()
//    private var currentStepIndex = 0
//    private var router: OSRMRouter? = null
//
//    private var lastRerouteMs: Long = 0
//    private val rerouteCooldownMs = 10_000L // 10 seconds
//
//
//    override fun onCreate() {
//        super.onCreate()
//        tts = TtsHelper(this)
//        poiRepo = POIRepository(this)
//        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
//        fusedClient = LocationServices.getFusedLocationProviderClient(this)
//
//        locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
//            .setMinUpdateDistanceMeters(2f)
//            .setMinUpdateIntervalMillis(800L)
//            .setMaxUpdateDelayMillis(3000L)
//            .build()
//
//        startForeground(201, createNotification("Navigation ready"))
//    }
//
//    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
//        // Accept either destination coordinates or a destination name. Prefer explicit coordinates if provided.
//        val latExtra = intent?.getDoubleExtra("dest_lat", Double.NaN)
//        val lonExtra = intent?.getDoubleExtra("dest_lon", Double.NaN)
//
//        if (latExtra != null && !latExtra.isNaN() && lonExtra != null && !lonExtra.isNaN()) {
//            destinationLat = latExtra
//            destinationLon = lonExtra
//            // proceed with navigation using coordinates
//            initRouterAndStart()
//            return START_NOT_STICKY
//        }
//
//        val destinationName = intent?.getStringExtra("destination_name")
//        if (!destinationName.isNullOrEmpty()) {
//            // Try to resolve via POI repo (service can use its own POIRepository)
//            scope.launch {
//                val poi = poiRepo.findByName(destinationName)
//                if (poi != null) {
//                    destinationLat = poi.lat
//                    destinationLon = poi.lon
//                    initRouterAndStart()
//                } else {
//                    tts.speak("Destination $destinationName not found", true)
//                    stopSelf()
//                }
//            }
//        } else {
//            tts.speak("No destination provided", true)
//            stopSelf()
//        }
//        return START_NOT_STICKY
//    }
//
//    private fun initRouterAndStart() {
//        router = OSRMRouter(this)
//        val ready = router?.initialize() ?: false
//        if (ready) {
//            Log.i(TAG, "OSRM router ready")
//        } else {
//            Log.w(TAG, "OSRM router initialization failed")
//            tts.speak("Online routing not available", true)
//        }
//        // Start navigation flow
//        startNavigationInternal()
//    }
//
//    private fun startNavigationInternal() {
//        isNavigating = true
//        tts.speak("Starting navigation", true)
//
//        // Request current location and start navigation
//        scope.launch {
//            val currentLocation = getCurrentLocation()
//            if (currentLocation == null) {
//                tts.speak("Cannot get current location", true)
//                return@launch
//            }
//
//            // Get route from current location to destination
//            val route = router?.getRoute(
//                currentLocation.latitude,
//                currentLocation.longitude,
//                destinationLat!!,
//                destinationLon!!
//            )
//
//            if (route != null) {
//                routeSteps = route.steps
//                currentStepIndex = 0
//
//                // Log all steps for debugging
//                routeSteps.forEachIndexed { index, step ->
//                    Log.d(TAG, "Step $index: ${step.instruction} at (${step.lat}, ${step.lon})")
//                }
//
//                tts.speak("Route found with ${routeSteps.size} steps. Starting navigation.", true)
//
//                // 🔥 CRITICAL: Start tracking location updates
//                startLocationUpdates()
//
//            } else {
//                tts.speak("Could not find route, using simple navigation", true)
//                val fallback = OSRMRouter(this@NavigationService).simpleFallbackRoute(
//                    currentLocation.latitude, currentLocation.longitude,
//                    destinationLat!!, destinationLon!!
//                )
//                routeSteps = fallback.steps
//                currentStepIndex = 0
//                startLocationUpdates()
//            }
//        }
//    }
//
//    @RequiresPermission(Manifest.permission.VIBRATE)
//    private fun vibrateShort() {
//        try {
//            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
//                vibrator?.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
//            else vibrator?.vibrate(180)
//        } catch (_: Exception) {}
//    }
//
//    @OptIn(ExperimentalCoroutinesApi::class)
//    private suspend fun getCurrentLocation(): Location? = withContext(Dispatchers.Main) {
//        if (ActivityCompat.checkSelfPermission(this@NavigationService, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
//            ActivityCompat.checkSelfPermission(this@NavigationService, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
//            return@withContext null
//        }
//        suspendCancellableCoroutine<Location?> { cont ->
//            fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
//                .addOnSuccessListener { loc -> cont.resume(loc, null) }
//                .addOnFailureListener { e -> cont.resume(null, null) }
//        }
//    }
//
//    private fun startLocationUpdates() {
//        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
//            ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
//            tts.speak("Location permission missing", true)
//            return
//        }
//        locationCallback = object : LocationCallback() {
//            @RequiresPermission(Manifest.permission.VIBRATE)
//            override fun onLocationResult(result: LocationResult) {
//                val loc = result.lastLocation ?: return
//                checkProgress(loc)
//            }
//        }
//        fusedClient.requestLocationUpdates(locationRequest, locationCallback!!, mainLooper)
//    }
//
//    private fun stopLocationUpdates() {
//        locationCallback?.let { fusedClient.removeLocationUpdates(it) }
//        locationCallback = null
//    }
//
//    @RequiresPermission(Manifest.permission.VIBRATE)
//    private fun checkProgress(location: Location) {
//        if (!isNavigating || routeSteps.isEmpty()) {
//            Log.d(TAG, "❌ Not navigating or no route steps")
//            return
//        }
//
//        val step = routeSteps.getOrNull(currentStepIndex) ?: routeSteps.last()
//        val dist = distanceBetween(location.latitude, location.longitude, step.lat, step.lon)
//
//        Log.d(TAG, "📍 Location: (${location.latitude}, ${location.longitude})")
//        Log.d(TAG, "🎯 Step $currentStepIndex: ${step.instruction} at (${step.lat}, ${step.lon})")
//        Log.d(TAG, "📏 Distance to step: ${dist}m")
//
//        if (dist < 10.0) {
//            tts.speak(step.instruction, true)
//            vibrateShort()
//            currentStepIndex = max(0, currentStepIndex + 1).coerceAtMost(routeSteps.size - 1)
//        } else {
//            // off-route detection
//            val nearest = routeSteps.minByOrNull { s -> distanceBetween(location.latitude, location.longitude, s.lat, s.lon) }
//            val dNearest = nearest?.let { distanceBetween(location.latitude, location.longitude, it.lat, it.lon) } ?: Double.MAX_VALUE
//            if (dNearest > 30.0) {
//                val now = System.currentTimeMillis()
//                if (now - lastRerouteMs < rerouteCooldownMs) {
//                    Log.d(TAG, "Skipping reroute - cooldown")
//                    return
//                }
//                lastRerouteMs = now
//                tts.speak("You are off route. Recalculating", true)
//                vibrateShort()
//
//                // attempt reroute, but fall back to simple fallback route if GraphHopper unavailable
//                scope.launch {
//                    val newRoute = try {
//                        router?.getRoute(location.latitude, location.longitude, destinationLat!!, destinationLon!!)
//                    } catch (e: Exception) {
//                        Log.w(TAG, "Router getRoute failed: ${e.message}")
//                        null
//                    }
//
//                    if (newRoute != null) {
//                        routeSteps = newRoute.steps
//                        currentStepIndex = 0
////                        tts.speak("Route updated", true)
//                        Log.d(TAG, "Reroute successful with ${routeSteps.size} steps")
//                    } else {
//                        // fallback
//                        val fallback = OSRMRouter(context = this@NavigationService).simpleFallbackRoute(location.latitude, location.longitude, destinationLat!!, destinationLon!!)
//                        routeSteps = fallback.steps
//                        currentStepIndex = 0
//                        tts.speak("Unable to recalculate route, using simplified route", true)
//                        Log.d(TAG, "Reroute fallback used with ${routeSteps.size} steps")
//                    }
//                }
//            }
//        }
//
//        // POI alert
//        scope.launch {
//            val poi = poiRepo.findNearest(location.latitude, location.longitude, 50.0)
//            if (poi != null) {
//                tts.speak("Nearby ${poi.type}: ${poi.name}", false)
//            }
//        }
//    }
//
//    private fun distanceBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
//        val r = FloatArray(1)
//        android.location.Location.distanceBetween(lat1, lon1, lat2, lon2, r)
//        return r[0].toDouble()
//    }
//
//    private fun createNotification(text: String): Notification {
//        val channelId = "navigation_channel"
//        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
//            val nm = getSystemService(NotificationManager::class.java)
//            nm.createNotificationChannel(NotificationChannel(channelId, "Navigation", NotificationManager.IMPORTANCE_LOW))
//        }
//        return NotificationCompat.Builder(this, channelId)
//            .setContentTitle("Navigation")
//            .setContentText(text)
//            .setSmallIcon(android.R.drawable.ic_dialog_map)
//            .build()
//    }
//
//    override fun onDestroy() {
//        super.onDestroy()
//        stopLocationUpdates()
//        scope.cancel()
//    }
//
//    override fun onBind(intent: Intent?): IBinder? = null
//}

import org.osmdroid.util.GeoPoint

class NavigationService : Service() {
    private val TAG = "NavigationService"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var tts: TtsHelper
    private lateinit var poiRepo: POIRepository
    private var vibrator: Vibrator? = null

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var locationRequest: LocationRequest
    private var locationCallback: LocationCallback? = null

    private var destinationLat: Double? = null
    private var destinationLon: Double? = null

    private var isNavigating = false
    private var routeSteps: List<OSRMRouter.RouteStep> = emptyList()
    private var currentStepIndex = 0
    private var router: OSRMRouter? = null

    private var lastRerouteMs: Long = 0
    private val rerouteCooldownMs = 10_000L // 10 seconds

    // Navigation listener for UI updates
    private var navigationListener: NavigationListener? = null

    // Binder for activity-service communication
    inner class LocalBinder : Binder() {
        fun getService(): NavigationService = this@NavigationService
    }

    interface NavigationListener {
        fun onStepUpdate(instruction: String, stepLocation: GeoPoint)
        fun onNavigationStarted(route: List<GeoPoint>)
        fun onNavigationEnded()
        fun onLocationUpdate(location: GeoPoint)
        fun onRouteCalculated(steps: List<OSRMRouter.RouteStep>)
    }

    fun setNavigationListener(listener: NavigationListener) {
        navigationListener = listener
    }

    fun getCurrentRoute(): OSRMRouter.Route? {
        return if (routeSteps.isNotEmpty()) {
            val distance = routeSteps.sumOf {
                if (it != routeSteps.first()) {
                    distanceBetween(
                        routeSteps[routeSteps.indexOf(it) - 1].lat,
                        routeSteps[routeSteps.indexOf(it) - 1].lon,
                        it.lat,
                        it.lon
                    )
                } else 0.0
            }
            OSRMRouter.Route(routeSteps, distance, distance / 1.4)
        } else {
            null
        }
    }

    fun isNavigationActive(): Boolean = isNavigating

    override fun onCreate() {
        super.onCreate()
        tts = TtsHelper(this)
        poiRepo = POIRepository(this)
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        fusedClient = LocationServices.getFusedLocationProviderClient(this)

        locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
            .setMinUpdateDistanceMeters(2f)
            .setMinUpdateIntervalMillis(800L)
            .setMaxUpdateDelayMillis(3000L)
            .build()

        startForeground(201, createNotification("Navigation ready"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val latExtra = intent?.getDoubleExtra("dest_lat", Double.NaN)
        val lonExtra = intent?.getDoubleExtra("dest_lon", Double.NaN)

        if (latExtra != null && !latExtra.isNaN() && lonExtra != null && !lonExtra.isNaN()) {
            destinationLat = latExtra
            destinationLon = lonExtra
            initRouterAndStart()
            return START_NOT_STICKY
        }

        val destinationName = intent?.getStringExtra("destination_name")
        if (!destinationName.isNullOrEmpty()) {
            scope.launch {
                val poi = poiRepo.findByName(destinationName)
                if (poi != null) {
                    destinationLat = poi.lat
                    destinationLon = poi.lon
                    initRouterAndStart()
                } else {
                    tts.speak("Destination $destinationName not found", true)
                    stopSelf()
                }
            }
        } else {
            tts.speak("No destination provided", true)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun initRouterAndStart() {
        router = OSRMRouter(this)
        val ready = router?.initialize() ?: false
        if (ready) {
            Log.i(TAG, "OSRM router ready")
        } else {
            Log.w(TAG, "OSRM router initialization failed")
            tts.speak("Online routing not available", true)
        }
        startNavigationInternal()
    }

    private fun startNavigationInternal() {
        isNavigating = true
        tts.speak("Starting navigation", true)

        scope.launch {
            val currentLocation = getCurrentLocation()
            if (currentLocation == null) {
                tts.speak("Cannot get current location", true)
                return@launch
            }

            val route = router?.getRoute(
                currentLocation.latitude,
                currentLocation.longitude,
                destinationLat!!,
                destinationLon!!
            )

            if (route != null) {
                routeSteps = route.steps
                currentStepIndex = 0

                // Notify UI about route calculation
                navigationListener?.onRouteCalculated(routeSteps)
                navigationListener?.onNavigationStarted(
                    routeSteps.map { GeoPoint(it.lat, it.lon) }
                )

                // Log all steps for debugging
                routeSteps.forEachIndexed { index, step ->
                    Log.d(TAG, "Step $index: ${step.instruction} at (${step.lat}, ${step.lon})")
                }

                tts.speak("Route found with ${routeSteps.size} steps. Starting navigation.", true)

                // Start tracking location updates
                startLocationUpdates()

            } else {
                tts.speak("Could not find route, using simple navigation", true)
                val fallback = OSRMRouter(this@NavigationService).simpleFallbackRoute(
                    currentLocation.latitude, currentLocation.longitude,
                    destinationLat!!, destinationLon!!
                )
                routeSteps = fallback.steps
                currentStepIndex = 0
                navigationListener?.onNavigationStarted(
                    routeSteps.map { GeoPoint(it.lat, it.lon) }
                )
                startLocationUpdates()
            }
        }
    }

    @RequiresPermission(Manifest.permission.VIBRATE)
    private fun vibrateShort() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                vibrator?.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
            else vibrator?.vibrate(180)
        } catch (_: Exception) {}
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun getCurrentLocation(): Location? = withContext(Dispatchers.Main) {
        if (ActivityCompat.checkSelfPermission(this@NavigationService, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ActivityCompat.checkSelfPermission(this@NavigationService, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return@withContext null
        }
        suspendCancellableCoroutine<Location?> { cont ->
            fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                .addOnSuccessListener { loc ->
                    // Notify UI about location update
                    navigationListener?.onLocationUpdate(GeoPoint(loc.latitude, loc.longitude))
                    cont.resume(loc, null)
                }
                .addOnFailureListener { e -> cont.resume(null, null) }
        }
    }

    private fun startLocationUpdates() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            tts.speak("Location permission missing", true)
            return
        }
        locationCallback = object : LocationCallback() {
            @RequiresPermission(Manifest.permission.VIBRATE)
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                // Notify UI about location update
                navigationListener?.onLocationUpdate(GeoPoint(loc.latitude, loc.longitude))
                checkProgress(loc)
            }
        }
        fusedClient.requestLocationUpdates(locationRequest, locationCallback!!, mainLooper)
    }

    private fun stopLocationUpdates() {
        locationCallback?.let { fusedClient.removeLocationUpdates(it) }
        locationCallback = null
    }

    @RequiresPermission(Manifest.permission.VIBRATE)
    private fun checkProgress(location: Location) {
        if (!isNavigating || routeSteps.isEmpty()) return

        val step = routeSteps.getOrNull(currentStepIndex) ?: routeSteps.last()
        val dist = distanceBetween(location.latitude, location.longitude, step.lat, step.lon)

        Log.d(TAG, "📍 Location: (${location.latitude}, ${location.longitude})")
        Log.d(TAG, "🎯 Step $currentStepIndex: ${step.instruction} at (${step.lat}, ${step.lon})")
        Log.d(TAG, "📏 Distance to step: ${dist}m")

        if (dist < 50.0) {
            Log.d(TAG, "✅ REACHED STEP: ${step.instruction}")
            tts.speak(step.instruction, true)
            vibrateShort()

            // Notify UI about step update
            navigationListener?.onStepUpdate(step.instruction, GeoPoint(step.lat, step.lon))

            currentStepIndex = max(0, currentStepIndex + 1).coerceAtMost(routeSteps.size - 1)
        } else {
            // off-route detection
            val nearest = routeSteps.minByOrNull { s -> distanceBetween(location.latitude, location.longitude, s.lat, s.lon) }
            val dNearest = nearest?.let { distanceBetween(location.latitude, location.longitude, it.lat, it.lon) } ?: Double.MAX_VALUE
            if (dNearest > 30.0) {
                val now = System.currentTimeMillis()
                if (now - lastRerouteMs < rerouteCooldownMs) {
                    Log.d(TAG, "Skipping reroute - cooldown")
                    return
                }
                lastRerouteMs = now
                tts.speak("You are off route. Recalculating", true)
                vibrateShort()

                scope.launch {
                    val newRoute = try {
                        router?.getRoute(location.latitude, location.longitude, destinationLat!!, destinationLon!!)
                    } catch (e: Exception) {
                        Log.w(TAG, "Router getRoute failed: ${e.message}")
                        null
                    }

                    if (newRoute != null) {
                        routeSteps = newRoute.steps
                        currentStepIndex = 0
                        navigationListener?.onRouteCalculated(routeSteps)
                        tts.speak("Route updated", true)
                        Log.d(TAG, "Reroute successful with ${routeSteps.size} steps")
                    } else {
                        val fallback = OSRMRouter(context = this@NavigationService).simpleFallbackRoute(
                            location.latitude, location.longitude, destinationLat!!, destinationLon!!
                        )
                        routeSteps = fallback.steps
                        currentStepIndex = 0
                        navigationListener?.onRouteCalculated(routeSteps)
                        tts.speak("Using simplified route", true)
                        Log.d(TAG, "Reroute fallback used with ${routeSteps.size} steps")
                    }
                }
            }
        }

        // POI alert
        scope.launch {
            val poi = poiRepo.findNearest(location.latitude, location.longitude, 50.0)
            if (poi != null) {
                tts.speak("Nearby ${poi.type}: ${poi.name}", false)
            }
        }
    }

    private fun distanceBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = FloatArray(1)
        android.location.Location.distanceBetween(lat1, lon1, lat2, lon2, r)
        return r[0].toDouble()
    }

    private fun createNotification(text: String): Notification {
        val channelId = "navigation_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(channelId, "Navigation", NotificationManager.IMPORTANCE_LOW))
        }
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Navigation")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopLocationUpdates()
        scope.cancel()
        navigationListener?.onNavigationEnded()
        isNavigating = false
    }

    override fun onBind(intent: Intent): IBinder {
        return LocalBinder()
    }
}