package com.juliosotelo.geoposicion

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.location.Geocoder
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import kotlinx.coroutines.*
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvLocation: TextView
    private lateinit var tvAddress: TextView
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private lateinit var btnOpenMaps: Button

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationRequest: LocationRequest
    private var locationCallback: LocationCallback? = null

    // Guarda la última ubicación recibida para usar al abrir Maps
    private var lastLocation: Location? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms ->
            val fine = perms[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
            val coarse = perms[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
            if (fine || coarse) {
                startGetLocation()
            } else {
                Toast.makeText(this, "Permiso de ubicación denegado", Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvLocation = findViewById(R.id.tvLocation)
        tvAddress = findViewById(R.id.tvAddress)
        btnStart = findViewById(R.id.btnStart)
        btnStop = findViewById(R.id.btnStop)
        btnOpenMaps = findViewById(R.id.btnOpenMaps)

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        locationRequest = LocationRequest.create().apply {
            interval = 10_000L // 10s
            fastestInterval = 5_000L // 5s
            priority = LocationRequest.PRIORITY_HIGH_ACCURACY
        }

        btnStart.setOnClickListener { ensurePermissionsAndStart() }
        btnStop.setOnClickListener { stopLocationUpdates() }

        btnOpenMaps.setOnClickListener { openMapsWithLocation() }

        ensurePermissionsAndStart()
    }

    private fun ensurePermissionsAndStart() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED

        if (fine || coarse) {
            startGetLocation()
        } else {
            requestPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    private fun startGetLocation() {
        val lm = getSystemService(LOCATION_SERVICE) as android.location.LocationManager
        val gpsEnabled = lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)
        if (!gpsEnabled) {
            Toast.makeText(this, "Activa GPS para mayor precisión", Toast.LENGTH_LONG).show()
        }

        getLastLocationOnce()
        startLocationUpdates()
    }

    private fun getLastLocationOnce() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        fusedLocationClient.lastLocation
            .addOnSuccessListener { location: Location? ->
                if (location != null) {
                    updateLocationUI(location)
                } else {
                    tvLocation.text = "Ubicación: no disponible (lastLocation null)"
                }
            }
            .addOnFailureListener { e ->
                tvLocation.text = "Error lastLocation: ${e.message}"
            }
    }

    private fun startLocationUpdates() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        if (locationCallback == null) {
            locationCallback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    for (loc in result.locations) {
                        updateLocationUI(loc)
                    }
                }
            }
        }

        fusedLocationClient.requestLocationUpdates(locationRequest, locationCallback!!, mainLooper)
            .addOnSuccessListener {
                Toast.makeText(this, "Actualizaciones iniciadas", Toast.LENGTH_SHORT).show()
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "No se pudo iniciar updates: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    private fun stopLocationUpdates() {
        locationCallback?.let {
            fusedLocationClient.removeLocationUpdates(it)
            Toast.makeText(this, "Actualizaciones detenidas", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateLocationUI(location: Location) {
        lastLocation = location  // actualizamos la última ubicación disponible

        val lat = location.latitude
        val lon = location.longitude
        val acc = if (location.hasAccuracy()) "${location.accuracy} m" else "—"
        tvLocation.text = "Lat: $lat\nLon: $lon\nAccuracy: $acc\nProvider: ${location.provider}"

        scope.launch {
            val addressText = withContext(Dispatchers.IO) { reverseGeocode(lat, lon) }
            tvAddress.text = "Dirección: $addressText"
        }
    }

    private fun reverseGeocode(lat: Double, lon: Double): String {
        return try {
            val geocoder = Geocoder(this, Locale.getDefault())
            val list = geocoder.getFromLocation(lat, lon, 1)
            if (list != null && list.isNotEmpty()) {
                val a = list[0]
                val parts = listOfNotNull(
                    a.thoroughfare,
                    a.subThoroughfare,
                    a.locality,
                    a.adminArea,
                    a.countryName
                )
                parts.joinToString(", ")
            } else {
                "Dirección no encontrada"
            }
        } catch (e: Exception) {
            "Error geocoder: ${e.message}"
        }
    }

    /**
     * Abre Google Maps con la última ubicación conocida.
     * Si Google Maps no está instalada, abre el fallback en el navegador.
     */
    private fun openMapsWithLocation() {
        val loc = lastLocation
        if (loc == null) {
            Toast.makeText(this, "Ubicación todavía no disponible.", Toast.LENGTH_SHORT).show()
            return
        }

        val lat = loc.latitude
        val lon = loc.longitude

        // Intent para abrir en la app de Google Maps (si está)
        val label = Uri.encode("Mi ubicación")
        val geoUri = Uri.parse("geo:$lat,$lon?q=$lat,$lon($label)")
        val mapIntent = Intent(Intent.ACTION_VIEW, geoUri).apply {
            // opcional: forzar paquete de Google Maps (si quieres preferir Maps)
            setPackage("com.google.android.apps.maps")
        }

        try {
            startActivity(mapIntent)
        } catch (e: ActivityNotFoundException) {
            // Fallback: abrir en navegador con Google Maps web
            val webUri = Uri.parse("https://www.google.com/maps/search/?api=1&query=$lat,$lon")
            startActivity(Intent(Intent.ACTION_VIEW, webUri))
        } catch (e: Exception) {
            Toast.makeText(this, "No se pudo abrir Maps: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        stopLocationUpdates()
    }

    override fun onPause() {
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
    }
}
