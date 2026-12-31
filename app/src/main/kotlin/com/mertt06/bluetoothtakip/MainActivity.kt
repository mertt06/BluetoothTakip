package com.mertt06.bluetoothtakip

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DeviceSummary(
    val deviceName: String,
    val deviceMac: String,
    val lastEventType: String,
    val lastConnected: BluetoothEvent?,
    val lastDisconnected: BluetoothEvent?
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dao = AppDatabase.getInstance(this).eventDao()
        setContent {
            MaterialTheme {
                BluetoothTrackerScreen(dao = dao)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BluetoothTrackerScreen(dao: BluetoothEventDao) {
    val context = LocalContext.current
    val events by dao.getAllEvents().collectAsState(initial = emptyList())
    var serviceActive by remember { mutableStateOf(BluetoothTrackerService.isRunning) }
    var selectedTab by remember { mutableIntStateOf(0) }

    val backgroundPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        startTracker(context)
        serviceActive = true
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val fineGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fineGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val bgGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            if (!bgGranted) {
                backgroundPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                return@rememberLauncherForActivityResult
            }
        }
        startTracker(context)
        serviceActive = true
    }

    val summaries = remember(events) {
        events.groupBy { it.deviceMac }.map { (mac, deviceEvents) ->
            val sorted = deviceEvents.sortedByDescending { it.timestamp }
            DeviceSummary(
                deviceName = sorted.first().deviceName,
                deviceMac = mac,
                lastEventType = sorted.first().eventType,
                lastConnected = sorted.firstOrNull { it.eventType == "CONNECTED" },
                lastDisconnected = sorted.firstOrNull { it.eventType == "DISCONNECTED" }
            )
        }.sortedByDescending { maxOf(it.lastConnected?.timestamp ?: 0L, it.lastDisconnected?.timestamp ?: 0L) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Bluetooth Takip") },
                actions = {
                    TextButton(
                        onClick = {
                            val csv = buildCsv(events)
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "Bluetooth Kayıtları")
                                putExtra(Intent.EXTRA_TEXT, csv)
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Kayıtları Paylaş"))
                        },
                        enabled = events.isNotEmpty()
                    ) {
                        Text("Paylaş")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (serviceActive) Color(0xFFE6F4EA) else Color(0xFFFCE8E6)
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = if (serviceActive) "Takip Aktif" else "Takip Kapalı",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (serviceActive) {
                            "Bağlanma ve kopma zamanları ile konumları otomatik kaydediliyor."
                        } else {
                            "Başlatmak için Bluetooth ve Konum ('Her zaman izin ver') izinlerini verin."
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (serviceActive) {
                                    context.stopService(Intent(context, BluetoothTrackerService::class.java))
                                    serviceActive = false
                                } else {
                                    val needed = mutableListOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                        needed.add(Manifest.permission.BLUETOOTH_CONNECT)
                                    }
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        needed.add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    permissionsLauncher.launch(needed.toTypedArray())
                                }
                            }
                        ) {
                            Text(if (serviceActive) "Durdur" else "Takibi Başlat")
                        }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                                context.startActivity(intent)
                            }
                        ) {
                            Text("Pil / İzin Ayarı")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Cihazlar (${summaries.size})") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Tüm Kayıtlar (${events.size})") }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (events.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Henüz Bluetooth kaydı yok.",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Takibi başlatıp bir kulaklık veya araç kitine bağlanarak test edin.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else if (selectedTab == 0) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(summaries, key = { it.deviceMac }) { summary ->
                        DeviceSummaryCard(summary = summary)
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(events, key = { it.id }) { event ->
                        EventCard(event = event)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceSummaryCard(summary: DeviceSummary) {
    val context = LocalContext.current
    val isConnected = summary.lastEventType == "CONNECTED"
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = summary.deviceName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isConnected) "● Bağlı" else "○ Koptu",
                    color = if (isConnected) Color(0xFF137333) else Color(0xFFC5221F),
                    style = MaterialTheme.typography.labelLarge
                )
            }
            Text(
                text = summary.deviceMac,
                style = MaterialTheme.typography.bodySmall,
                color = Color.Gray
            )
            Spacer(modifier = Modifier.height(8.dp))
            summary.lastConnected?.let { ev ->
                LocationRow("Son Bağlanma", ev) { openMap(context, ev) }
            }
            summary.lastDisconnected?.let { ev ->
                LocationRow("Son Kopma", ev) { openMap(context, ev) }
            }
        }
    }
}

@Composable
private fun LocationRow(label: String, event: BluetoothEvent, onMapClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "$label: ${formatTime(event.timestamp)}",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                text = formatLocation(event),
                style = MaterialTheme.typography.bodySmall,
                color = Color.Gray
            )
        }
        if (event.latitude != null && event.longitude != null) {
            TextButton(onClick = onMapClick) {
                Text("Haritada Gör")
            }
        }
    }
}

@Composable
private fun EventCard(event: BluetoothEvent) {
    val context = LocalContext.current
    val isConnected = event.eventType == "CONNECTED"
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${event.deviceName} · ${if (isConnected) "Bağlandı" else "Koptu"}",
                    fontWeight = FontWeight.SemiBold,
                    color = if (isConnected) Color(0xFF137333) else Color(0xFFC5221F)
                )
                Text(
                    text = formatTime(event.timestamp),
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = formatLocation(event),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray
                )
            }
            if (event.latitude != null && event.longitude != null) {
                TextButton(onClick = { openMap(context, event) }) {
                    Text("Harita")
                }
            }
        }
    }
}

private fun startTracker(context: android.content.Context) {
    val intent = Intent(context, BluetoothTrackerService::class.java)
    ContextCompat.startForegroundService(context, intent)
}

private fun openMap(context: android.content.Context, event: BluetoothEvent) {
    val lat = event.latitude ?: return
    val lon = event.longitude ?: return
    val label = Uri.encode("${event.deviceName} (${if (event.eventType == "CONNECTED") "Bağlandı" else "Koptu"})")
    val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon($label)")
    val mapIntent = Intent(Intent.ACTION_VIEW, uri)
    context.startActivity(mapIntent)
}

private fun formatTime(timestamp: Long): String {
    val sdf = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale("tr", "TR"))
    return sdf.format(Date(timestamp))
}

private fun formatLocation(event: BluetoothEvent): String {
    val lat = event.latitude
    val lon = event.longitude
    return if (lat != null && lon != null) {
        val acc = event.accuracy?.toInt()
        if (acc != null) {
            String.format(Locale.US, "%.5f, %.5f (±%dm)", lat, lon, acc)
        } else {
            String.format(Locale.US, "%.5f, %.5f", lat, lon)
        }
    } else {
        "Konum alınamadı"
    }
}

private fun buildCsv(events: List<BluetoothEvent>): String {
    val sb = StringBuilder("Cihaz;MAC;Durum;Tarih;Enlem;Boylam;Dogruluk(m)\n")
    events.forEach { e ->
        sb.append(
            "${e.deviceName};${e.deviceMac};${e.eventType};${formatTime(e.timestamp)};" +
                "${e.latitude ?: ""};${e.longitude ?: ""};${e.accuracy?.toInt() ?: ""}\n"
        )
    }
    return sb.toString()
}
