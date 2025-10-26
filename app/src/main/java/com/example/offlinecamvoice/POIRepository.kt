package com.example.offlinecamvoice

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import kotlin.math.max
import kotlin.math.min

data class POI(val name: String, val type: String, val lat: Double, val lon: Double)

class POIRepository(private val context: Context) {
    private val cache = mutableListOf<POI>()
    private val TAG = "POIRepository"

    init {
        loadPois()
    }

    private fun loadPois() {

//        try {
//            val external = File(context.getExternalFilesDir(null), "pois.json")
//            if (external.exists()) {
//                val text = external.readText()
//                parsePoisJson(text)
//                Log.d(TAG, "Loaded ${cache.size} POIs from external pois.json at ${external.absolutePath}")
//                return
//            }
//        } catch (e: Exception) {
//            Log.w(TAG, "Failed to load external pois.json: ${e.message}")
//        }

        try {
            val input = context.assets.open("pois.json")
            val br = BufferedReader(InputStreamReader(input))
            val text = br.readText()
            br.close()
            parsePoisJson(text)
            Log.d(TAG, "Loaded ${cache.size} POIs from bundled assets/pois.json")
        } catch (e: Exception) {
            Log.w(TAG, "No bundled POIs found: pois.json")
        }
    }

    private fun parsePoisJson(text: String) {
        try {
            val arr = JSONArray(text)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val name = o.optString("name", "")
                val type = o.optString("type", "poi")
                val lat = o.optDouble("lat", Double.NaN)
                val lon = o.optDouble("lon", Double.NaN)
                if (name.isNotBlank() && !lat.isNaN() && !lon.isNaN()) {
                    cache.add(POI(name, type, lat, lon))
                }
            }
        } catch (e: Exception) {
            Log.e("POIRepository", "parsePoisJson error: ${e.message}", e)
        }
    }

    suspend fun findNearest(lat: Double, lon: Double, radiusMeters: Double): POI? = withContext(Dispatchers.Default) {
        var best: POI? = null
        var bestD = Double.MAX_VALUE
        for (p in cache) {
            val d = distanceMeters(lat, lon, p.lat, p.lon)
            if (d < bestD && d <= radiusMeters) {
                best = p
                bestD = d
            }
        }
        best
    }

    fun findByName(name: String): POI? {
        val lower = name.trim().lowercase()
        cache.firstOrNull { it.name.lowercase() == lower }?.let { return it }
        cache.firstOrNull { it.name.lowercase().contains(lower) }?.let { return it }
        var best: POI? = null
        var bestDist = Int.MAX_VALUE
        for (p in cache) {
            val d = levenshteinDistance(p.name.lowercase(), lower)
            if (d < bestDist) {
                bestDist = d
                best = p
            }
        }
        if (best != null && bestDist <= max(2, lower.length / 4)) return best
        return null
    }

    fun findBestMatch(name: String): POI? {
        return findByName(name)
    }

    private fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val results = FloatArray(1)
        android.location.Location.distanceBetween(lat1, lon1, lat2, lon2, results)
        return results[0].toDouble()
    }

    private fun levenshteinDistance(s: String, t: String): Int {
        val d = Array(s.length + 1) { IntArray(t.length + 1) }
        for (i in s.indices) d[i + 1][0] = i + 1
        for (j in t.indices) d[0][j + 1] = j + 1
        for (i in s.indices) for (j in t.indices)
            d[i + 1][j + 1] = min(min(d[i][j + 1] + 1, d[i + 1][j] + 1), d[i][j] + if (s[i] == t[j]) 0 else 1)
        return d[s.length][t.length]
    }
}