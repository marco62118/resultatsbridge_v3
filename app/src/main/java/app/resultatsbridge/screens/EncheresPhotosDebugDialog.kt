// ÉCRAN DEBUG : affiche les 4 photos d'enchères analysées avec les box détectées dessinées
// dessus (façon PhotoBoxesViewer.kt pour les cartes), pour vérifier visuellement ce que le
// modèle voit vraiment - demande de Marco du 08/12/2026 suite à un 1er résultat "pas bon du
// tout" en test réel. Contrairement à PhotoBoxesDialog (cartes), pas de zoom/pan : juste les
// 4 photos empilées, scrollables, chacune avec ses box + label + confiance.
package app.resultatsbridge.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.resultatsbridge.client.EncheresDetector

@Composable
fun EncheresPhotosDebugDialog(
    photos: List<Triple<String, Bitmap, List<EncheresDetector.Detection>>>,
    nomsComplets: Map<String, String>,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Dernière analyse enchères", color = Color.White, fontSize = 15.sp)
                TextButton(onClick = onDismiss) { Text("Fermer", color = Color.White) }
            }

            photos.forEach { (siege, bitmap, detections) ->
                Text(
                    "${nomsComplets[siege] ?: siege} — ${detections.size} détection(s)",
                    color = Color.White, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                )
                val ratio = bitmap.width.toFloat() / bitmap.height.toFloat()
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    val largeur = maxWidth
                    val hauteur = largeur / ratio
                    Canvas(Modifier.size(largeur, hauteur)) {
                        drawImage(
                            image = bitmap.asImageBitmap(),
                            dstSize = IntSize(size.width.toInt(), size.height.toInt())
                        )
                        detections.forEach { d ->
                            val cx = d.cx * size.width
                            val cy = d.cy * size.height
                            val w = d.w * size.width
                            val h = d.h * size.height
                            val left = cx - w / 2f
                            val top = cy - h / 2f
                            val couleur = when {
                                d.confidence >= 0.70f -> Color(0xFF00E676)
                                d.confidence >= 0.40f -> Color(0xFFFFEB3B)
                                else -> Color(0xFFFF5252)
                            }
                            drawRect(
                                color = couleur,
                                topLeft = Offset(left, top),
                                size = Size(w, h),
                                style = Stroke(width = 3f)
                            )
                            val paint = android.graphics.Paint().apply {
                                color = android.graphics.Color.argb(
                                    (couleur.alpha * 255).toInt(), (couleur.red * 255).toInt(),
                                    (couleur.green * 255).toInt(), (couleur.blue * 255).toInt()
                                )
                                textSize = 28f
                                isFakeBoldText = true
                            }
                            drawContext.canvas.nativeCanvas.drawText(d.label, left, top - 8f, paint)
                            drawContext.canvas.nativeCanvas.drawText("${(d.confidence * 100).toInt()}", left, top - 38f, paint)
                        }
                    }
                }
            }
            Text(
                "Vert ≥70%  ·  Jaune 40-70%  ·  Rouge <40%",
                color = Color.White, fontSize = 13.sp,
                modifier = Modifier.padding(8.dp)
            )
        }
    }
}
