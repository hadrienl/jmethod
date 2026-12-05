package fr.jmethod.app.ui

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import fr.jmethod.app.pronote.ApproximatePosition

/**
 * Lecture unique d’une position approximative (« Autour de moi »), sans Play Services : fournisseur
 * réseau ou fusionné, permis par `ACCESS_COARSE_LOCATION`. Rien n’est gardé ni journalisé ; la
 * position ne sert qu’à la recherche (arrondie au centième avant l’envoi, `school-directory.md`).
 */
object ApproximateLocation {
    private const val TIMEOUT_MILLIS = 15_000L

    fun readOnce(context: Context, onResult: (ApproximatePosition?) -> Unit) {
        val manager = context.getSystemService(LocationManager::class.java)
        val main = Handler(Looper.getMainLooper())
        var delivered = false
        val signal = CancellationSignal()
        fun deliver(location: Location?) {
            if (delivered) return
            delivered = true
            signal.cancel()
            onResult(location?.let { ApproximatePosition(it.latitude, it.longitude) })
        }
        if (manager == null) {
            deliver(null)
            return
        }
        val candidates = buildList {
            add(LocationManager.NETWORK_PROVIDER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }
        val provider = candidates.firstOrNull { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (provider == null) {
            deliver(null)
            return
        }
        try {
            LocationManagerCompat.getCurrentLocation(manager, provider, signal, ContextCompat.getMainExecutor(context)) { location ->
                // Aucune position fraîche : la dernière connue du même fournisseur, s’il y en a une.
                deliver(location ?: runCatching { manager.getLastKnownLocation(provider) }.getOrNull())
            }
            main.postDelayed({ deliver(runCatching { manager.getLastKnownLocation(provider) }.getOrNull()) }, TIMEOUT_MILLIS)
        } catch (_: SecurityException) {
            deliver(null)
        } catch (_: IllegalArgumentException) {
            deliver(null)
        }
    }
}
