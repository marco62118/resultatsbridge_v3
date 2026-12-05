package app.resultatsbridge.screens

// 19/11/2026 (demande de Marco) : visualiseur "photo + box détectées" façon Roboflow, pour
// vérifier visuellement ce que le modèle détecte vraiment (position + % de chaque carte,
// avant le tri/gapFill qui ne garde qu'un ordre gauche-à-droite). Première étape demandée :
// juste AFFICHER, pas encore de correction au clic.
//
// Module volontairement isolé (ce fichier + CardBox/detectBoxes() dans Yolo11Detector.kt +
// quelques lignes d'appel dans AffichageMainsScreen.kt) pour pouvoir être retiré facilement
// si ce n'est pas pertinent — ne touche à aucune logique existante (detect()/gapFill()
// inchangés).

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import app.resultatsbridge.BuildConfig
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.resultatsbridge.client.Yolo11Detector
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 19/11/2026 (demande de Marco) : enregistre la photo EXACTE analysée (telle que vue par le
// modèle, après rotation éventuelle) dans la galerie du téléphone, pour vérifier ses vraies
// dimensions/cadrage avec une autre appli (ex. suspicion que la capture voit plus large que
// l'aperçu caméra - cf. CameraPreviewScreen.kt, ImageCapture sans ratio précisé).
// 25/11/2026 (demande de Marco) : dossier séparé "BridgeCartes" (différent de "ResultatsBridge",
// les photos brutes de AffichageMainsScreen.kt/sauvegarderPhotoEnGalerie) - l'ancienne API
// MediaStore.Images.Media.insertImage() ne permet pas de choisir le dossier, remplacée par
// ContentValues/RELATIVE_PATH (même mécanisme que sauvegarderPhotoEnGalerie()). Bouton réservé
// au debug, voir appel plus bas (BuildConfig.DEBUG).
private fun enregistrerDansGalerie(context: Context, bitmap: Bitmap) {
    try {
        val nom = "bridge_apercu_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.FRANCE).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, nom)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BridgeCartes")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        val succes = uri != null && context.contentResolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
        } == true
        Toast.makeText(context, if (succes) "Photo enregistrée dans la galerie (BridgeCartes)" else "Échec de l'enregistrement", Toast.LENGTH_LONG).show()
    } catch (e: Exception) {
        Toast.makeText(context, "Échec de l'enregistrement : ${e.message}", Toast.LENGTH_LONG).show()
    }
}

// 20/11/2026 (demande de Marco) : "les photos enregistrées il n'y a pas les box ?" — le bouton
// 💾 enregistrait jusqu'ici le bitmap BRUT (sans les rectangles/textes, qui n'étaient dessinés
// que dans le Canvas Compose affiché à l'écran). On "grave" maintenant les mêmes box + textes +
// corrections directement dans une COPIE du bitmap avant de l'enregistrer, avec un android.graphics.Canvas
// classique — les coordonnées normalisées (0..1) des box s'appliquent ici directement en pixels
// réels du bitmap d'ORIGINE (non tourné), exactement comme le fait le Canvas Compose (qui dessine
// dans un repère de même ratio que le bitmap, la rotation 90° n'étant qu'un habillage visuel
// appliqué ensuite via graphicsLayer).
private fun dessinerBoxesSurBitmap(
    bitmap: Bitmap,
    boxes: List<Yolo11Detector.CardBox>,
    correctionParBox: Map<Yolo11Detector.CardBox, String>
): Bitmap {
    val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = android.graphics.Canvas(out)
    val w = out.width.toFloat()
    val h = out.height.toFloat()
    val echelle = w / 1000f
    boxes.forEach { box ->
        val cx = box.cx * w; val cy = box.cy * h
        val bw = box.w * w; val bh = box.h * h
        val left = cx - bw / 2f; val top = cy - bh / 2f; val right = cx + bw / 2f
        val couleur = when {
            box.confidence >= 0.70f -> android.graphics.Color.rgb(0x00, 0xE6, 0x76)
            box.confidence >= 0.40f -> android.graphics.Color.rgb(0xFF, 0xEB, 0x3B)
            else -> android.graphics.Color.rgb(0xFF, 0x52, 0x52)
        }
        val paintRect = android.graphics.Paint().apply {
            color = couleur; style = android.graphics.Paint.Style.STROKE; strokeWidth = 4f * echelle
        }
        canvas.drawRect(left, top, right, top + bh, paintRect)
        val paintTexte = android.graphics.Paint().apply { color = couleur; textSize = 36f * echelle; isFakeBoldText = true }
        canvas.drawText(box.code, left, top - 10f * echelle, paintTexte)
        canvas.drawText("${(box.confidence * 100).toInt()}", left, top - 46f * echelle, paintTexte)
        correctionParBox[box]?.let { correction ->
            val paintCorrige = android.graphics.Paint().apply {
                color = android.graphics.Color.rgb(0x40, 0xC4, 0xFF); textSize = 36f * echelle; isFakeBoldText = true
            }
            canvas.drawText("→ $correction", right, top - 10f * echelle, paintCorrige)
        }
    }
    return out
}

@Composable
fun PhotoBoxesDialog(
    bitmap: Bitmap,
    boxes: List<Yolo11Detector.CardBox>,
    cartesFinales: List<String> = emptyList(),
    // 20/11/2026 (demande de Marco) : "je préférerais que ce soit comme sur le résumé" - au lieu
    // d'un texte refait différemment, on réaffiche ICI la/les suggestion(s) de CETTE main telles
    // que calculées par calculerSuggestionsDonne() (même fonction, même texte, mêmes mini-cartes
    // que dans le bandeau de résumé) - cf. AfficherSuggestion()/SuggestionAction dans
    // AffichageMainsScreen.kt, rendues accessibles (plus "private") pour être réutilisées ici.
    suggestions: List<SuggestionAction> = emptyList(),
    onCandidatClique: (SuggestionAction, String) -> Unit = { _, _ -> },
    onDismiss: () -> Unit
) {
    // 20/11/2026 (demande de Marco) : affiche, à côté de chaque box jugée fausse, la valeur
    // finale corrigée (une fois Marco passé par l'écran de correction) - la box d'origine
    // n'est jamais déplacée, on ajoute juste l'info de l'autre côté. Les cartes finales qui
    // n'ont aucune box du tout (vraiment invisibles pour le modèle) sont listées à part, avec
    // la valeur qu'on pense qu'elles sont (ce qu'a tapé/choisi Marco).
    val codesFinauxValides = cartesFinales.filter { it != "?" && it.length >= 2 }
    val codesDetectes = boxes.map { it.code }.toSet()
    val codesFinauxSet = codesFinauxValides.toSet()
    // Cartes finales qu'aucune box ne représente du tout (ni juste ni fausse) - vraiment invisibles.
    val manquantes = codesFinauxValides.filter { it !in codesDetectes }
    // Box dont le code détecté ne correspond à aucune carte finale - donc jugée fausse par Marco.
    val boxesFausses = boxes.filter { it.code !in codesFinauxSet }.sortedBy { it.cx }
    // Association par ordre gauche-à-droite : la 1ère box fausse correspond à la 1ère carte
    // manquante, etc. (hypothèse : les cartes sont à peu près dans le même ordre sur la photo).
    val correctionParBox = boxesFausses.zip(manquantes).toMap()
    val manquantesSansBox = manquantes.drop(boxesFausses.size)

    // 19/11/2026 (demande de Marco) : pinch-zoom + déplacement - une photo tournée en paysage
    // (ratio large) dans un écran de téléphone en portrait (ratio étroit) ne peut pas remplir
    // toute la hauteur SANS rogner l'image (c'est géométrique, pas un bug) - on laisse donc
    // Marco zoomer lui-même pour inspecter les détails.
    var scale by remember { mutableStateOf(1f) }
    var offsetX by remember { mutableStateOf(0f) }
    var offsetY by remember { mutableStateOf(0f) }
    // 19/11/2026 : transformable() est l'API Compose standard pour pince-zoom + glisser -
    // panChange est déjà exprimé dans l'espace écran, donc fiable même avec la rotation 90°
    // appliquée séparément via graphicsLayer (translationX/Y s'appliquent APRÈS rotation/zoom,
    // dans l'espace du parent = l'écran). L'ancienne version (detectTransformGestures "à la
    // main" + offset/rotate/scale chaînés séparément) mélangeait les espaces de coordonnées,
    // d'où le glissement dans le mauvais sens signalé par Marco.
    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        scale = (scale * zoomChange).coerceIn(1f, 6f)
        offsetX += panChange.x
        offsetY += panChange.y
    }
    val context = LocalContext.current

    // 01/12/2026 (bug Huawei : "Permission Denial" WRITE_EXTERNAL_STORAGE sur Android <10) :
    // le bitmap à enregistrer est mis de côté le temps de la demande de permission, puis
    // enregistré dès qu'elle est accordée (même mécanisme que sauvegarderPhotoEnGalerie()).
    var bitmapEnAttente by remember { mutableStateOf<Bitmap?>(null) }
    val permissionStockageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { accordee ->
        val bmp = bitmapEnAttente
        bitmapEnAttente = null
        if (accordee && bmp != null) enregistrerDansGalerie(context, bmp)
        else if (!accordee) Toast.makeText(context, "Permission de stockage refusée", Toast.LENGTH_LONG).show()
    }
    fun demanderEnregistrement(bmp: Bitmap) {
        if (Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            bitmapEnAttente = bmp
            permissionStockageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            enregistrerDansGalerie(context, bmp)
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Color.Black),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "${boxes.size} détection(s)  ·  ${bitmap.width}×${bitmap.height}px",
                    color = Color.White, fontSize = 13.sp
                )
                Row {
                    // 25/11/2026 (demande de Marco) : réservé au debug (même logique que les
                    // photos brutes, cf. sauvegarderPhotoEnGalerie() dans AffichageMainsScreen.kt).
                    if (BuildConfig.DEBUG) {
                        TextButton(onClick = { demanderEnregistrement(dessinerBoxesSurBitmap(bitmap, boxes, correctionParBox)) }) { Text("💾 Enregistrer", color = Color.White) }
                    }
                    TextButton(onClick = onDismiss) { Text("Fermer", color = Color.White) }
                }
            }

            val bmpRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
            BoxWithConstraints(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .transformable(transformState),
                contentAlignment = Alignment.Center
            ) {
                val availW = maxWidth
                val availH = maxHeight
                // Après rotation 90°, largeur visuelle ↔ hauteur disponible, hauteur visuelle ↔ largeur disponible.
                var layoutW = availH
                var layoutH = layoutW / bmpRatio
                if (layoutH > availW) { layoutH = availW; layoutW = layoutH * bmpRatio }

                Canvas(
                    Modifier
                        .size(layoutW, layoutH)
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            rotationZ = 90f,
                            translationX = offsetX,
                            translationY = offsetY
                        )
                ) {
                    // Normalisé 0..1 → directement proportionnel à la taille réelle du Canvas,
                    // quelle que soit la résolution de la photo ou la largeur de l'écran.
                    drawImage(
                        image = bitmap.asImageBitmap(),
                        dstSize = IntSize(size.width.toInt(), size.height.toInt())
                    )
                    boxes.forEach { box ->
                        val cx = box.cx * size.width
                        val cy = box.cy * size.height
                        val w  = box.w  * size.width
                        val h  = box.h  * size.height
                        val left = cx - w / 2f
                        val top  = cy - h / 2f
                        val couleur = when {
                            box.confidence >= 0.70f -> Color(0xFF00E676)
                            box.confidence >= 0.40f -> Color(0xFFFFEB3B)
                            else -> Color(0xFFFF5252)
                        }
                        drawRect(
                            color = couleur,
                            topLeft = Offset(left, top),
                            size = Size(w, h),
                            style = Stroke(width = 3f)
                        )
                        // 19/11/2026 (demande de Marco) : % (sans le signe) au-dessus, code juste
                        // au-dessus de la box, la box en bas.
                        val paint = android.graphics.Paint().apply {
                            color = couleur.toArgbCompat()
                            textSize = 28f
                            isFakeBoldText = true
                        }
                        drawContext.canvas.nativeCanvas.drawText(box.code, left, top - 8f, paint)
                        drawContext.canvas.nativeCanvas.drawText("${(box.confidence * 100).toInt()}", left, top - 38f, paint)

                        // 20/11/2026 (demande de Marco) : valeur finale corrigée, de l'AUTRE côté
                        // de la box (à droite) si cette détection a été jugée fausse.
                        val correction = correctionParBox[box]
                        if (correction != null) {
                            val right = cx + w / 2f
                            val paintCorrige = android.graphics.Paint().apply {
                                color = android.graphics.Color.rgb(0x40, 0xC4, 0xFF)
                                textSize = 28f
                                isFakeBoldText = true
                            }
                            drawContext.canvas.nativeCanvas.drawText("→ $correction", right, top - 8f, paintCorrige)
                        }
                    }
                }
            }

            Text(
                "Vert ≥70%  ·  Jaune 40-70%  ·  Rouge <40%  ·  Bleu = correction",
                color = Color.White, fontSize = 13.sp,
                modifier = Modifier.padding(8.dp)
            )
            // 20/11/2026 (demande de Marco) : cartes finales sans aucune box (invisibles pour
            // le modèle) - listées à part, peu importe où, puisqu'il n'y a pas de position réelle.
            if (manquantesSansBox.isNotEmpty()) {
                Text(
                    "Manquante(s), non détectée(s) : " + manquantesSansBox.joinToString(", ") { "? → $it" },
                    color = Color(0xFF40C4FF), fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            // 20/11/2026 (demande de Marco) : même suggestion, même présentation que le résumé -
            // fond blanc comme dans le bandeau de résumé (AfficherSuggestion écrit en noir).
            if (suggestions.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    suggestions.forEach { s ->
                        AfficherSuggestion(s, 16.sp) { candidat -> onCandidatClique(s, candidat) }
                    }
                }
            }
        }
    }
}

private fun Color.toArgbCompat(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt()
)
