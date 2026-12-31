package com.mertt06.bluetoothtakip

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class BluetoothTrackerService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var eventDao: BluetoothEventDao
    private var receiverRegistered = false

    private val btReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }

            val eventType = when (action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> "CONNECTED"
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> "DISCONNECTED"
                else -> return
            }

            val name = try {
                device?.name ?: "Bilinmeyen Cihaz"
            } catch (_: SecurityException) {
                "Bilinmeyen Cihaz"
            }
            val mac = device?.address ?: "00:00:00:00:00:00"
            val timestamp = System.currentTimeMillis()

            fetchLocationAndSave(name, mac, eventType, timestamp)
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        eventDao = AppDatabase.getInstance(this).eventDao()

        startForegroundNotification()

        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        registerReceiver(btReceiver, filter)
        receiverRegistered = true
        isRunning = true
    }

    @SuppressLint("MissingPermission")
    private fun fetchLocationAndSave(name: String, mac: String, type: String, time: Long) {
        try {
            val tokenSource = CancellationTokenSource()
            fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, tokenSource.token)
                .addOnSuccessListener { currentLoc ->
                    if (currentLoc != null) {
                        saveEvent(name, mac, type, time, currentLoc)
                    } else {
                        fallbackLastLocation(name, mac, type, time)
                    }
                }
                .addOnFailureListener {
                    fallbackLastLocation(name, mac, type, time)
                }
        } catch (_: SecurityException) {
            saveEvent(name, mac, type, time, null)
        }
    }

    @SuppressLint("MissingPermission")
    private fun fallbackLastLocation(name: String, mac: String, type: String, time: Long) {
        try {
            fusedLocationClient.lastLocation
                .addOnSuccessListener { lastLoc ->
                    saveEvent(name, mac, type, time, lastLoc)
                }
                .addOnFailureListener {
                    saveEvent(name, mac, type, time, null)
                }
        } catch (_: SecurityException) {
            saveEvent(name, mac, type, time, null)
        }
    }

    private fun saveEvent(name: String, mac: String, type: String, time: Long, loc: Location?) {
        serviceScope.launch {
            eventDao.insert(
                BluetoothEvent(
                    deviceName = name,
                    deviceMac = mac,
                    eventType = type,
                    timestamp = time,
                    latitude = loc?.latitude,
                    longitude = loc?.longitude,
                    accuracy = loc?.accuracy
                )
            )
        }
    }

    private fun startForegroundNotification() {
        val channelId = "bt_tracker_channel"
        val channel = NotificationChannel(
            channelId,
            "Bluetooth Takibi",
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        val openIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Bluetooth Takibi Aktif")
            .setContentText("Bağlanma ve kopma konumları kaydediliyor")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                1001,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(1001, notification)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        isRunning = false
        if (receiverRegistered) {
            try {
                unregisterReceiver(btReceiver)
            } catch (_: IllegalArgumentException) {
            }
            receiverRegistered = false
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile
        var isRunning: Boolean = false
    }
}
