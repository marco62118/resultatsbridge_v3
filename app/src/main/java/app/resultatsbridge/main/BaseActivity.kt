package app.resultatsbridge.main

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.util.DisplayMetrics
import androidx.activity.ComponentActivity

open class BaseActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        val config = Configuration(newBase.resources.configuration)

        // Bloque la taille de police
        config.fontScale = 1.0f

        // Bloque le zoom d'affichage (Grand affichage Samsung) en utilisant la densité
        // native de CHAQUE appareil (stable, indépendante du réglage "Taille d'affichage")
        // au lieu d'une valeur fixe qui ne convient qu'à certains écrans.
        // DENSITY_DEVICE_STABLE n'existe qu'à partir d'Android 8 (API 26) ;
        // avant, ce réglage "Taille d'affichage" n'existait pas encore.
        config.densityDpi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            DisplayMetrics.DENSITY_DEVICE_STABLE
        } else {
            newBase.resources.displayMetrics.densityDpi
        }

        val context = newBase.createConfigurationContext(config)
        super.attachBaseContext(context)
    }

    override fun onResume() {
        super.onResume()
        // Réapplique au retour de l'appli (si l'utilisateur change les réglages pendant l'appli)
        val config = Configuration(resources.configuration)
        config.fontScale = 1.0f
        config.densityDpi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            DisplayMetrics.DENSITY_DEVICE_STABLE
        } else {
            resources.displayMetrics.densityDpi
        }
        createConfigurationContext(config)
    }
}