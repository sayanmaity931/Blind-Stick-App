package com.example.offlinecamvoice

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.offlinecamvoice.OfflineMapManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import androidx.core.net.toUri

@Composable
fun DownloadMapScreen(context: Context, modifier: Modifier = Modifier) {
    var url by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Idle") }
    val coroutineScope = rememberCoroutineScope()

    Column(modifier = modifier.padding(16.dp)) {
        OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("MBTiles URL") }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Button(onClick = {
            if (url.isBlank()) {
                status = "Enter URL"
                return@Button
            }
            status = "Downloading..."
            // kickoff download in coroutine
            val ctx = context.applicationContext
            val u = url
            coroutineScope.launch{
                val result = downloadMbtiles(ctx, u)
                status = if (result != null) {
                    // register
                    val mgr = OfflineMapManager(ctx)
                    mgr.registerMbtiles(result)
                    "Downloaded: ${result.name}"
                } else {
                    "Download failed"
                }
            }
        }) {
            Text("Download MBTiles")
        }
        Spacer(Modifier.height(12.dp))
        Text("Status: $status")
    }
}

private suspend fun downloadMbtiles(context: Context, url: String): File? = withContext(Dispatchers.IO) {
    try {
        val client = OkHttpClient()
        val req = Request.Builder().url(url).build()
        val resp = client.newCall(req).execute()
        if (!resp.isSuccessful) return@withContext null
        val body = resp.body ?: return@withContext null
        val filename = url.toUri().lastPathSegment ?: "map.mbtiles"
        val targetDir = OfflineMapManager.mbtilesTargetDir(context)
        val outFile = File(targetDir, filename)
        val sink = FileOutputStream(outFile)
        body.byteStream().use { input ->
            input.copyTo(sink)
        }
        sink.flush(); sink.close()
        outFile
    } catch (e: Exception) {
        Log.e("DownloadMap", "download failed", e)
        null
    }
}