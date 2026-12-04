package app.resultatsbridge.screens

import android.media.AudioManager
import android.media.MediaActionSound
import android.os.Handler
import android.os.Looper
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.io.File

@Composable
fun CameraPreviewScreen(
    outputFile: File,
    label: String = "",
    onPhotoPrise: () -> Unit,
    onAnnulee: () -> Unit
) {
    val context        = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // 20/11/2026 (demande de Marco) : ImageCapture sans réglage demandait par défaut une
    // résolution bien plus basse (1440x1080 observé) que la résolution native du téléphone
    // (4080x3060, celle utilisée pour toutes les photos du dataset) - sur certains téléphones
    // (Samsung/Huawei), demander une résolution basse peut faire basculer sur un objectif/
    // cadrage différent, ce qui expliquerait le champ de vision plus large que prévu signalé
    // par Marco (une main voisine visible alors qu'elle n'était pas dans le cadre de l'aperçu).
    // On demande maintenant explicitement une résolution proche du natif 4:3, sur Preview ET
    // ImageCapture, pour qu'elles utilisent le même objectif/cadrage.
    val resolutionSelector = remember {
        ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy(Size(4000, 3000), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
            .build()
    }
    val imageCapture   = remember { ImageCapture.Builder().setResolutionSelector(resolutionSelector).build() }
    var enCours        by remember { mutableStateOf(false) }
    val shutterSound   = remember { MediaActionSound() }
    DisposableEffect(Unit) { onDispose { shutterSound.release() } }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {

        // ── Prévisualisation caméra plein écran ─────────────────────────────
        AndroidView(
            factory = { ctx ->
                val previewView = PreviewView(ctx).apply {
                    // 20/11/2026 : confirmé par test comparatif direct (demande de Marco) -
                    // avec FILL_CENTER remis, le débordement d'une main voisine revient
                    // immédiatement (reproduit 2 fois de suite) ; avec FIT_CENTER, 2 photos
                    // propres de suite. FILL_CENTER rognait l'aperçu pour remplir tout l'écran
                    // (qui n'est pas en 4:3), donc l'aperçu montrait MOINS que ce que la vraie
                    // photo capturait (cadre complet 4:3, non rogné) - FIT_CENTER montre tout
                    // le cadre réel, sans rien cacher, même si les éventuelles bandes noires
                    // sur les côtés sont peu visibles à l'écran.
                    scaleType = PreviewView.ScaleType.FIT_CENTER
                }
                ProcessCameraProvider.getInstance(ctx).addListener({
                    val provider = ProcessCameraProvider.getInstance(ctx).get()
                    val preview  = Preview.Builder().setResolutionSelector(resolutionSelector).build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    try {
                        provider.unbindAll()
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            imageCapture
                        )
                    } catch (_: Exception) { }
                }, ContextCompat.getMainExecutor(ctx))
                previewView
            },
            modifier = Modifier.fillMaxSize()
        )

        // ── Nom du joueur (haut centre) ─────────────────────────────────────
        if (label.isNotEmpty()) {
            Text(
                text       = label,
                color      = Color.White,
                fontSize   = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier   = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 36.dp)
                    .background(Color(0xAA000000), RoundedCornerShape(8.dp))
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            )
        }

        // ── Bouton Annuler (haut gauche) ────────────────────────────────────
        IconButton(
            onClick  = onAnnulee,
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
        ) {
            Box(
                Modifier.size(48.dp).background(Color(0xAA000000), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Close, contentDescription = "Annuler",
                    tint = Color.White, modifier = Modifier.size(28.dp))
            }
        }

        // ── Bouton déclencheur (bas centre) ─────────────────────────────────
        Box(
            modifier         = Modifier.align(Alignment.BottomCenter).padding(bottom = 40.dp),
            contentAlignment = Alignment.Center
        ) {
            // Anneau extérieur noir — visible sur fond clair ET fond sombre
            Box(Modifier.size(80.dp).background(Color.Black, CircleShape))
            // Bouton intérieur blanc (gris quand prise en cours)
            Button(
                onClick = {
                    if (!enCours) {
                        enCours = true
                        // Son à ~20 % du volume courant
                        val am       = context.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
                        val prevVol  = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                        val quietVol = (am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 0.07f)
                            .toInt().coerceAtLeast(1)
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, quietVol, 0)
                        shutterSound.play(MediaActionSound.SHUTTER_CLICK)
                        Handler(Looper.getMainLooper()).postDelayed({
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, prevVol, 0)
                        }, 400L)
                        imageCapture.takePicture(
                            ImageCapture.OutputFileOptions.Builder(outputFile).build(),
                            ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                                    onPhotoPrise()
                                }
                                override fun onError(exc: ImageCaptureException) {
                                    enCours = false
                                    onAnnulee()
                                }
                            }
                        )
                    }
                },
                modifier        = Modifier.size(68.dp),
                shape           = CircleShape,
                colors          = ButtonDefaults.buttonColors(
                    containerColor         = if (enCours) Color.Gray else Color.White,
                    disabledContainerColor = Color.Gray
                ),
                enabled         = !enCours,
                contentPadding  = PaddingValues(0.dp)
            ) { }
        }
    }
}
