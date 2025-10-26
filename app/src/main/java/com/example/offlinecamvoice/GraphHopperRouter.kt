//package com.example.offlinecamvoice
//
//import android.annotation.SuppressLint
//import android.content.Context
//import android.util.Log
//import com.graphhopper.GHRequest
//import com.graphhopper.GHResponse
//import com.graphhopper.GraphHopper
//import com.graphhopper.config.Profile
//import com.graphhopper.routing.util.EncodingManager
//import com.graphhopper.util.Instruction
//import com.graphhopper.util.Parameters
//import com.graphhopper.util.Translation
//import com.graphhopper.util.shapes.GHPoint
//import java.io.File
//import java.lang.reflect.Parameter
//import java.security.Policy
//import java.util.Locale
//import kotlin.math.atan2
//import kotlin.math.cos
//import kotlin.math.max
//import kotlin.math.pow
//import kotlin.math.sin
//import kotlin.math.sqrt

//class GraphHopperRouter(private val context: Context) {
//
//    private val TAG = "GraphHopperRouter"
//    private var graphHopper: GraphHopper? = null
//    private var isReady = false
//
//    // --- Initialize GraphHopper ---
//    fun initialize(): Boolean {
//        return try {
//            if (!ensureGraphDataCopied()) {
//                return false
//            }
//            val graphDir = File(context.filesDir, "graph-cache")
//            if (!graphDir.exists()) {
//                Log.w(TAG, "⚠️ Graph directory not found at ${graphDir?.absolutePath}")
//                isReady = false
//                return false
//            }
//
//            Log.i(TAG, "Initializing GraphHopper from ${graphDir.absolutePath}")
//
//            graphHopper = GraphHopper().apply {
//                setGraphHopperLocation(graphDir.absolutePath)
//
//                // Use cleaner profile configuration
//                profiles = listOf(
//                    Profile("car")
//                )
//                importOrLoad()
//            }
//
//            isReady = true
//            Log.i(TAG, "✅ GraphHopper initialized successfully")
//            true
//        } catch (e: Exception) {
//            Log.e(TAG, "❌ GraphHopper initialization failed: ${e.message}", e)
//            isReady = false
//            false
//        }
//    }
//
//    private fun ensureGraphDataCopied(): Boolean {
//        val graphDir = File(context.filesDir, "graph-cache")
//        if (graphDir.exists() && File(graphDir, "edges").exists()) {
//            return true
//        }
//        // Copy from assets
//        return copyGraphFromAssets(graphDir)
//    }
//
//    private fun copyGraphFromAssets(targetDir: File): Boolean {
//        return try {
//            if (!targetDir.exists()) {
//                targetDir.mkdirs()
//            }
//
//            // List all files in assets/graph-cache
//            val assetFiles = context.assets.list("graph-cache")
//            if (assetFiles.isNullOrEmpty()) {
//                Log.e(TAG, "No graph files found in assets")
//                return false
//            }
//
//            // Copy each file
//            assetFiles.forEach { filename ->
//                context.assets.open("graph-cache/$filename").use { inputStream ->
//                    File(targetDir, filename).outputStream().use { outputStream ->
//                        inputStream.copyTo(outputStream)
//                    }
//                }
//                Log.d(TAG, "Copied: $filename")
//            }
//
//            true
//        } catch (e: Exception) {
//            Log.e(TAG, "Failed to copy graph data from assets", e)
//            false
//        }
//    }
//
//    data class RouteStep(val lat: Double, val lon: Double, val instruction: String)
//    data class Route(val steps: List<RouteStep>, val distanceMeters: Double)
//
//    fun getRoute(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Route {
//        if (!isReady || graphHopper == null) {
//            Log.w(TAG, "GraphHopper not ready, using fallback route")
//            return simpleFallbackRoute(fromLat, fromLon, toLat, toLon)
//        }
//
//        return try {
//            val request = GHRequest(
//                GHPoint(fromLat, fromLon),
//                GHPoint(toLat, toLon)
//            ).setProfile("car")
//                .setLocale(Locale.ENGLISH)
//
//            val response: GHResponse = graphHopper!!.route(request)
//
//            if (response.hasErrors()) {
//                Log.e(TAG, "Routing errors: ${response.errors}")
//                return simpleFallbackRoute(fromLat, fromLon, toLat, toLon)
//            }
//
//            val path = response.best
//            val points = path.points
//            val instructions = path.instructions
//
//            val steps = mutableListOf<RouteStep>()
//
//            // Add starting point
//            if (points.size() > 0) {
//                steps.add(RouteStep(
//                    lat = points.getLat(0),
//                    lon = points.getLon(0),
//                    instruction = "Start navigation"
//                ))
//            }
//
//            // Process instructions with proper turn description
//            for (instruction in instructions) {
//                if (instruction.points.size() > 0) {
//                    val point = instruction.points.get(0)
//                    val instructionText = getInstructionText(instruction)
//                    steps.add(RouteStep(
//                        lat = point.lat,
//                        lon = point.lon,
//                        instruction = instructionText
//                    ))
//                }
//            }
//
//            // Add destination point
//            if (points.size() > 1) {
//                steps.add(RouteStep(
//                    lat = points.getLat(points.size() - 1),
//                    lon = points.getLon(points.size() - 1),
//                    instruction = "You have arrived at your destination"
//                ))
//            }
//
//            Route(steps, path.distance)
//        } catch (e: Exception) {
//            Log.e(TAG, "getRoute() failed: ${e.message}", e)
//            simpleFallbackRoute(fromLat, fromLon, toLat, toLon)
//        }
//    }
//
//    // Helper method to get proper instruction text
//    @SuppressLint("DefaultLocale")
//    private fun getInstructionText(instruction: Instruction): String {
//        return when (instruction.sign) {
//            Instruction.LEAVE_ROUNDABOUT -> "Leave the roundabout"
//            Instruction.TURN_LEFT -> "Turn left"
//            Instruction.TURN_RIGHT -> "Turn right"
//            Instruction.TURN_SLIGHT_LEFT -> "Turn slight left"
//            Instruction.TURN_SLIGHT_RIGHT -> "Turn slight right"
//            Instruction.TURN_SHARP_LEFT -> "Turn sharp left"
//            Instruction.TURN_SHARP_RIGHT -> "Turn sharp right"
//            Instruction.KEEP_LEFT -> "Keep left"
//            Instruction.KEEP_RIGHT -> "Keep right"
//            Instruction.U_TURN_LEFT -> "U-turn left"
//            Instruction.U_TURN_RIGHT -> "U-turn right"
//            Instruction.FINISH -> "You have arrived at your destination"
//            Instruction.REACHED_VIA -> "Reached via point"
//            Instruction.USE_ROUNDABOUT -> "Use roundabout"
//            Instruction.IGNORE -> "Continue"
//            Instruction.UNKNOWN -> "Recalculating route"
//            else -> {
//                // For CONTINUE and other cases, provide distance-based instruction
//                if (instruction.distance > 0) {
//                    val distanceStr = if (instruction.distance < 1000) {
//                        "${instruction.distance.toInt()} m"
//                    } else {
//                        String.format("%.1f km", instruction.distance / 1000)
//                    }
//                    "Continue for $distanceStr"
//                } else {
//                    "Continue"
//                }
//            }
//        }
//    }
//
//    // Clean up resources
//    fun close() {
//        graphHopper?.close()
//        graphHopper = null
//        isReady = false
//    }
//
//    fun simpleFallbackRoute(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Route {
//        val dist = haversineDistanceMeters(fromLat, fromLon, toLat, toLon)
//        val stepCount = max(1, (dist / 40.0).toInt())
//        val steps = mutableListOf<RouteStep>()
//
//        for (i in 0..stepCount) {
//            val frac = i.toDouble() / stepCount
//            val lat = fromLat + (toLat - fromLat) * frac
//            val lon = fromLon + (toLon - fromLon) * frac
//            val instruction = when {
//                i == 0 -> "Start navigation"
//                i == stepCount -> "You have arrived at your destination"
//                else -> "Continue for about ${(dist / stepCount).toInt()} meters"
//            }
//            steps.add(RouteStep(lat, lon, instruction))
//        }
//        return Route(steps, dist)
//    }
//
//    private fun haversineDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
//        val R = 6371000.0
//        val dLat = Math.toRadians(lat2 - lat1)
//        val dLon = Math.toRadians(lon2 - lon1)
//        val a = sin(dLat / 2).pow(2.0) +
//                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2.0)
//        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
//        return R * c
//    }
//}
//

package com.example.offlinecamvoice

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.pow

class OSRMRouter(private val context: Context) {

    private val TAG = "OSRMRouter"
    private val client = OkHttpClient()

    // Route data models
    data class RouteStep(val lat: Double, val lon: Double, val instruction: String)
    data class Route(val steps: List<RouteStep>, val distanceMeters: Double, val durationSeconds: Double)

    // Initialize is always successful for OSRM
    fun initialize(): Boolean {
        Log.i(TAG, "✅ OSRM Router ready (online service)")
        return true
    }

    // Main routing function
    suspend fun getRoute(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Route {
        return try {
            Log.d(TAG, "Getting route from ($fromLat, $fromLon) to ($toLat, $toLon)")

            val osrmRoute = getRouteFromOSRM(fromLat, fromLon, toLat, toLon)
            if (osrmRoute != null) {
                Log.i(TAG, "✅ OSRM route found: ${osrmRoute.distanceMeters}m, ${osrmRoute.durationSeconds}s")
                osrmRoute
            } else {
                Log.w(TAG, "❌ OSRM route failed, using fallback")
                simpleFallbackRoute(fromLat, fromLon, toLat, toLon)
            }
        } catch (e: Exception) {
            Log.e(TAG, "❌ getRoute() failed: ${e.message}", e)
            simpleFallbackRoute(fromLat, fromLon, toLat, toLon)
        }
    }

    // OSRM API call
    private suspend fun getRouteFromOSRM(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Route? {
        return withContext(Dispatchers.IO) {
            try {
                val url = "https://router.project-osrm.org/route/v1/driving/" +
                        "$fromLon,$fromLat;$toLon,$toLat" +
                        "?overview=full&steps=true&geometries=geojson"

                Log.d(TAG, "Requesting OSRM: $url")

                val request = Request.Builder()
                    .url(url)
                    .get()
                    .build()

                val response = client.newCall(request).execute()

                if (!response.isSuccessful) {
                    Log.e(TAG, "OSRM HTTP error: ${response.code}")
                    return@withContext null
                }

                val responseBody = response.body?.string()
                if (responseBody.isNullOrEmpty()) {
                    Log.e(TAG, "OSRM empty response")
                    return@withContext null
                }

                parseOSRMResponse(responseBody)
            } catch (e: Exception) {
                Log.e(TAG, "OSRM API call failed: ${e.message}")
                null
            }
        }
    }

    // Parse OSRM JSON response
    private fun parseOSRMResponse(json: String): Route? {
        return try {
            val root = JSONObject(json)
            if (root.getString("code") != "Ok") {
                Log.e(TAG, "OSRM returned error: ${root.getString("code")}")
                return null
            }

            val routes = root.getJSONArray("routes")
            if (routes.length() == 0) {
                Log.e(TAG, "No routes found in OSRM response")
                return null
            }

            val bestRoute = routes.getJSONObject(0)
            val distance = bestRoute.getDouble("distance") // meters
            val duration = bestRoute.getDouble("duration") // seconds

            val geometry = bestRoute.getJSONObject("geometry")
            val coordinates = geometry.getJSONArray("coordinates")

            val steps = parseOSRMSteps(bestRoute.getJSONArray("legs"), coordinates)

            Route(steps, distance, duration)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse OSRM response: ${e.message}")
            null
        }
    }

    // Parse steps from OSRM response
    private fun parseOSRMSteps(legs: JSONArray, coordinates: JSONArray): List<RouteStep> {
        val steps = mutableListOf<RouteStep>()

        try {
            // Add start point
            val firstCoord = coordinates.getJSONArray(0)
            steps.add(RouteStep(
                lat = firstCoord.getDouble(1),
                lon = firstCoord.getDouble(0),
                instruction = "Start navigation"
            ))

            // Parse steps from legs
            val firstLeg = legs.getJSONObject(0)
            val legSteps = firstLeg.getJSONArray("steps")

            for (i in 0 until legSteps.length()) {
                val step = legSteps.getJSONObject(i)
                val maneuver = step.getJSONObject("maneuver")
                val location = maneuver.getJSONArray("location")

                val instruction = getOSRMInstruction(step, maneuver)
                steps.add(RouteStep(
                    lat = location.getDouble(1),
                    lon = location.getDouble(0),
                    instruction = instruction
                ))
            }

            // Add destination point
            val lastCoord = coordinates.getJSONArray(coordinates.length() - 1)
            steps.add(RouteStep(
                lat = lastCoord.getDouble(1),
                lon = lastCoord.getDouble(0),
                instruction = "You have arrived at your destination"
            )
            )

        } catch (e: Exception) {
            Log.e(TAG, "Error parsing OSRM steps: ${e.message}")
        }

        return steps
    }

    // Convert OSRM maneuver to human-readable instruction
    @SuppressLint("DefaultLocale")
    private fun getOSRMInstruction(step: JSONObject, maneuver: JSONObject): String {
        return try {
            val maneuverType = maneuver.getString("type")
            val modifier = maneuver.optString("modifier", "")
            val distance = step.getDouble("distance")

            val distanceStr = if (distance < 1000) {
                "${distance.toInt()} m"
            } else {
                String.format("%.1f km", distance / 1000)
            }

            when (maneuverType) {
                "depart", "continue" -> "Continue for $distanceStr"
                "arrive" -> "You have arrived"
                "turn" -> when (modifier) {
                    "left" -> "Turn left in $distanceStr"
                    "right" -> "Turn right in $distanceStr"
                    "slight left" -> "Turn slight left in $distanceStr"
                    "slight right" -> "Turn slight right in $distanceStr"
                    "sharp left" -> "Turn sharp left in $distanceStr"
                    "sharp right" -> "Turn sharp right in $distanceStr"
                    else -> "Turn in $distanceStr"
                }
                "new name" -> "Continue on new road for $distanceStr"
                "roundabout" -> "Take roundabout in $distanceStr"
                "rotary" -> "Take rotary in $distanceStr"
                "fork" -> when (modifier) {
                    "left" -> "Keep left at fork for $distanceStr"
                    "right" -> "Keep right at fork for $distanceStr"
                    else -> "At fork, continue for $distanceStr"
                }
                "merge" -> "Merge onto road for $distanceStr"
                "on ramp" -> "Take ramp for $distanceStr"
                "off ramp" -> "Take exit for $distanceStr"
                "end of road" -> "At end of road, turn for $distanceStr"
                else -> "Continue for $distanceStr"
            }
        } catch (e: Exception) {
            "Continue"
        }
    }

    // Fallback routing (same as before)
    fun simpleFallbackRoute(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Route {
        val dist = haversineDistanceMeters(fromLat, fromLon, toLat, toLon)
        val stepCount = max(1, (dist / 40.0).toInt())
        val steps = mutableListOf<RouteStep>()

        for (i in 0..stepCount) {
            val frac = i.toDouble() / stepCount
            val lat = fromLat + (toLat - fromLat) * frac
            val lon = fromLon + (toLon - fromLon) * frac
            val instruction = when {
                i == 0 -> "Start navigation"
                i == stepCount -> "You have arrived at your destination"
                else -> "Continue for about ${(dist / stepCount).toInt()} meters"
            }
            steps.add(RouteStep(lat, lon, instruction))
        }
        return Route(steps, dist, dist / 1.4) // Assume walking speed
    }

    private fun haversineDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val R = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2.0) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2.0)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return R * c
    }

    // Cleanup
    fun close() {
        client.dispatcher.executorService.shutdown()
    }
}