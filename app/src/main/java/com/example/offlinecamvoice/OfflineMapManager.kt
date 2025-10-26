package com.example.offlinecamvoice

import android.content.Context
import android.util.Log
import org.osmdroid.tileprovider.modules.MBTilesFileArchive
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.tileprovider.tilesource.ITileSource
import org.osmdroid.tileprovider.modules.MapTileFileArchiveProvider
import org.osmdroid.tileprovider.MapTileProviderArray
import org.osmdroid.config.IConfigurationProvider
import org.osmdroid.config.Configuration
import java.io.File


class OfflineMapManager(private val context: Context) {
    private val TAG = "OfflineMapManager"

    init {
        val conf: IConfigurationProvider = Configuration.getInstance()
        conf.load(context, context.getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
    }

    fun registerMbtiles(mbtilesFile: File) {
        try {
            if (!mbtilesFile.exists()) {
                Log.w(TAG, "MBTiles file not found: ${mbtilesFile.absolutePath}")
                return
            }
            val archive = MBTilesFileArchive.getDatabaseFileArchive(mbtilesFile)
            val tileCacheDir = File(context.getExternalFilesDir(null), "osmdroid")
            if (!tileCacheDir.exists()) tileCacheDir.mkdirs()
            val target = File(tileCacheDir, mbtilesFile.name)
            if (!target.exists()) mbtilesFile.copyTo(target, overwrite = false)

            Log.d(TAG, "Registered MBTiles at ${target.absolutePath}")
        } catch (e: Exception) {
            Log.e(TAG, "registerMbtiles error", e)
        }
    }

    companion object {
        fun mbtilesTargetDir(context: Context): File {
            val tileCacheDir = File(context.getExternalFilesDir(null), "osmdroid")
            if (!tileCacheDir.exists()) tileCacheDir.mkdirs()
            return tileCacheDir
        }
    }
}