package com.example.offlinecamvoice

import android.content.Context
import android.view.ViewGroup
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.compass.CompassOverlay
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay

@Composable
fun MapScreen(
    modifier: Modifier = Modifier,
    currentLocation: GeoPoint? = null,
    routePoints: List<GeoPoint> = emptyList(),
    destination: GeoPoint? = null
) {
    val context = LocalContext.current
    var mapView by remember { mutableStateOf<MapView?>(null) }

    AndroidView(
        factory = { ctx ->
            Configuration.getInstance().load(ctx, ctx.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))

            MapView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(true)

                val mapController = controller
                mapController.setZoom(15.0)

                // Setup location overlay
                val myLocationOverlay = MyLocationNewOverlay(GpsMyLocationProvider(ctx), this)
                myLocationOverlay.enableMyLocation()
                myLocationOverlay.enableFollowLocation()

                myLocationOverlay.runOnFirstFix {
                    post {
                        val loc = myLocationOverlay.myLocation
                        if (loc != null) {
                            mapController.animateTo(loc)
                        }
                    }
                }

                overlays.add(myLocationOverlay)
                mapView = this
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .height(600.dp),
        update = { map ->
            // Draw routes and destination as before
            map.overlays.removeAll { it is Polyline || it is Marker }

            if (routePoints.size >= 2) {
                val routeOverlay = Polyline().apply {
                    setPoints(routePoints)
                    color = 0xFF0000FF.toInt()
                    width = 12.0f
                }
                map.overlays.add(routeOverlay)

                val boundingBox = BoundingBox.fromGeoPoints(routePoints)
                map.zoomToBoundingBox(boundingBox, true)
            }
            destination?.let { dest ->
                val marker = Marker(map).apply {
                    position = dest
                    title = "Destination"
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                }
                map.overlays.add(marker)
            }
            map.invalidate()
            }
        )
}


