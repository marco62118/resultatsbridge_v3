// Détecteur pour le modèle "Enchères" (cartons de la boîte d'enchères empilés sur une photo).
// 12/12/2026 (Marco) : retour à l'inférence locale ONNX après comparaison avec le modèle hébergé
// Roboflow RF-DETR - nouveau modèle YOLOv11 NANO entraîné sur Colab (dataset Roboflow v5+v6
// fusionné et dédupliqué par hash, 2999 photos train, augmentations rotation 180° + jitter/
// brightness/exposure/blur/crop/shear/saturation/hue). mAP50=0.997, mAP50-95=0.869 sur le split
// valid Roboflow (25 photos/99 instances).
// Post-traitement inchangé par rapport à la version hébergée : une même annonce (ex. "PA") peut
// apparaître PLUSIEURS FOIS empilée sur une seule photo (un joueur qui passe à plusieurs tours),
// donc on garde toutes les détections après un NMS géométrique (IoU) + fusion par proximité
// verticale, PAS "1 seule box par classe sur toute l'image" comme pour les cartes.
package app.resultatsbridge.client

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.nio.FloatBuffer

class EncheresDetector(context: Context) {

    companion object {
        const val MODEL_FILE = "encheres_yolo11n_v4_best.onnx"
        private const val INPUT_SIZE = 640
        // 12/12/2026 : rendu public (plus "private") - ReconstructionEncheres.kt s'en sert pour
        // décider quelles détections sont "incertaines" (même seuil, pas de doublon de constante).
        const val CONFIDENCE_THRESHOLD = 0.25f
        // 10/12/2026 (Marco) : un carton physiquement présent mais dont la classe n'est pas sûre
        // ne doit pas disparaître purement et simplement (ex. Contre/Surcontre jamais détectés) -
        // on descend très bas pour capter le moindre signal et le garder comme candidat plutôt
        // que de laisser un trou dans le tableau (affiché avec son label suspecté, voir
        // CONFIDENCE_THRESHOLD plus bas).
        private const val SEUIL_PRESENCE = 0.08f
        private const val IOU_THRESHOLD = 0.45f
        // Cartons empilés avec un pas vertical régulier : 2 détections très proches en y sont le
        // MÊME carton physique (dupliqué par le modèle), même si leurs boîtes estimées diffèrent
        // assez en taille pour que l'IoU seul ne les fusionne pas.
        private const val PROXIMITE_VERTICALE = 0.5f
        // 12/12/2026 (Marco) : un parasite (ex. un "E" isolé sur la table) peut être détecté comme
        // une vraie annonce avec une confiance élevée (79% observé sur "Passe") - sa box est en
        // revanche nettement plus petite que celle des vrais cartons, puisqu'elle n'entoure qu'un
        // fragment. Rejette toute détection dont la surface est très inférieure à la moyenne des
        // box de la MÊME photo (les cartons peuvent différer d'une boîte d'enchères à l'autre,
        // donc la moyenne se calcule par photo, pas globalement). Exclut le Contre (X) : son cadre
        // n'entoure que la lettre "X" et a donc une taille naturellement proche de celle d'un
        // parasite - PAS le Surcontre (XX, 2 "X" l'un sur l'autre), dont la box fait une taille
        // normale (proche d'un carton de chiffre comme 1K).
        private const val SEUIL_TAILLE_RELATIF = 0.33f

        // Ordre exact des catégories COCO du dataset Roboflow marc-azmht/encheres (id 0..38) -
        // l'index 0 "Ench-res" est un placeholder de catégorie sans aucune annotation (jamais
        // détecté en pratique) mais DOIT rester dans la liste pour que les index des vraies
        // classes (1..38) correspondent à ceux appris par le modèle.
        val LABELS = listOf(
            "Ench-res",
            "1C","1K","1P","1SA","1T",
            "2C","2K","2P","2SA","2T",
            "3C","3K","3P","3SA","3T",
            "4C","4K","4P","4SA","4T",
            "5C","5K","5P","5SA","5T",
            "6C","6K","6P","6SA","6T",
            "7C","7K","7P","7SA","7T",
            "PA","X","XX"
        )
    }

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession

    init {
        val modelFile = File(context.filesDir, MODEL_FILE)
        if (!modelFile.exists()) {
            context.assets.open(MODEL_FILE).use { input ->
                modelFile.outputStream().use { output -> input.copyTo(output) }
            }
        }
        val threads = Runtime.getRuntime().availableProcessors()
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(threads) }
        session = env.createSession(modelFile.absolutePath, options)
    }

    data class Detection(
        val label: String,
        val cx: Float, val cy: Float, val w: Float, val h: Float,
        val confidence: Float
    )

    private data class Candidat(
        val label: String, val cx: Float, val cy: Float, val w: Float, val h: Float, val score: Float
    )

    fun detect(bitmap: Bitmap): List<Detection> = detecterTout(bitmap).first

    // 12/12/2026 (Marco) : la photo "🔍 box détectées" doit montrer TOUT ce que voit le modèle,
    // sans AUCUNE réduction (ni le filtre de taille, ni la fusion NMS des cartons empilés) - pour
    // vérifier visuellement que l'analyse finale (utilisée elle par la reconstruction de
    // l'enchère) est bonne. Une seule inférence ONNX ici (coûteuse), post-traitée des 2 façons -
    // même principe que detectBoxesEtCandidats() dans Yolo11Detector.kt.
    // Retourne (détections filtrées pour la logique, détections brutes pour l'affichage debug).
    fun detecterTout(bitmap: Bitmap): Pair<List<Detection>, List<Detection>> {
        val candidats = inferer(bitmap)
        val filtrees = postProcess(candidats)
        val brutes = candidats.map { Detection(it.label, it.cx, it.cy, it.w, it.h, it.score) }
        Log.i(
            "EncheresDetector",
            "${filtrees.size} détection(s) filtrée(s) / ${brutes.size} brute(s) : " +
                filtrees.joinToString(", ") { "${it.label}@(${"%.2f".format(it.cx)},${"%.2f".format(it.cy)}) ${(it.confidence * 100).toInt()}%" }
        )
        return filtrees to brutes
    }

    private fun preprocess(bitmap: Bitmap): OnnxTensor {
        val resized = Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        resized.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        val fb = FloatBuffer.allocate(3 * INPUT_SIZE * INPUT_SIZE)
        for (p in pixels) fb.put(((p shr 16) and 0xFF) / 255.0f)
        for (p in pixels) fb.put(((p shr 8)  and 0xFF) / 255.0f)
        for (p in pixels) fb.put((p           and 0xFF) / 255.0f)
        fb.rewind()
        return OnnxTensor.createTensor(env, fb, longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong()))
    }

    // Format YOLOv11 (sortie unique [1, 4+39, 8400]) : lignes 0-3 = cx,cy,w,h en pixels (0..640),
    // lignes 4..42 = score des 39 classes. Contrairement aux cartes (1 seule box par classe sur
    // toute l'image), ici on garde TOUTES les occurrences au-dessus de SEUIL_PRESENCE - une même
    // annonce (ex. "PA") peut être empilée plusieurs fois sur la photo - le dédoublonnage du
    // MÊME carton physique se fait ensuite dans postProcess() (NMS géométrique + proximité verticale).
    private fun inferer(bitmap: Bitmap): List<Candidat> {
        val inputTensor = preprocess(bitmap)
        val inputName = session.inputNames.iterator().next()
        val results = session.run(mapOf(inputName to inputTensor))
        inputTensor.close()
        @Suppress("UNCHECKED_CAST")
        val raw = (results[0].value as Array<Array<FloatArray>>)[0]
        results.close()

        val numAnchors = raw[0].size
        val numClasses = raw.size - 4
        val candidats = mutableListOf<Candidat>()
        for (j in 0 until numAnchors) {
            val cxNorm = raw[0][j] / INPUT_SIZE
            val cyNorm = raw[1][j] / INPUT_SIZE
            val wNorm  = raw[2][j] / INPUT_SIZE
            val hNorm  = raw[3][j] / INPUT_SIZE
            for (c in 0 until numClasses) {
                val score = raw[4 + c][j]
                if (score >= SEUIL_PRESENCE && c in LABELS.indices) {
                    candidats.add(Candidat(LABELS[c], cxNorm, cyNorm, wNorm, hNorm, score))
                }
            }
        }
        return candidats
    }

    private fun iou(a: Candidat, b: Candidat): Float {
        val ax1 = a.cx - a.w / 2; val ay1 = a.cy - a.h / 2; val ax2 = a.cx + a.w / 2; val ay2 = a.cy + a.h / 2
        val bx1 = b.cx - b.w / 2; val by1 = b.cy - b.h / 2; val bx2 = b.cx + b.w / 2; val by2 = b.cy + b.h / 2
        val ix1 = maxOf(ax1, bx1); val iy1 = maxOf(ay1, by1)
        val ix2 = minOf(ax2, bx2); val iy2 = minOf(ay2, by2)
        val iw = (ix2 - ix1).coerceAtLeast(0f)
        val ih = (iy2 - iy1).coerceAtLeast(0f)
        val inter = iw * ih
        val union = a.w * a.h + b.w * b.h - inter
        return if (union <= 0f) 0f else inter / union
    }

    // NMS géométrique (IoU) indépendant de la classe : 2 cartons empilés de la MÊME annonce
    // (ex. 2 Passe à des tours différents) se recouvrent peu (décalage vertical) et survivent
    // tous les deux ; seules les détections multiples du MÊME carton physique sont fusionnées
    // (garder la plus confiante). Fusion aussi par simple proximité verticale (pas seulement IoU).
    private fun filtrerParTaille(candidats: List<Candidat>): List<Candidat> {
        val reference = candidats.filter { it.label != "X" }
        if (reference.isEmpty()) return candidats
        val surfaceMoyenne = reference.map { it.w * it.h }.average().toFloat()
        return candidats.filter { it.label == "X" || it.w * it.h >= SEUIL_TAILLE_RELATIF * surfaceMoyenne }
    }

    private fun postProcess(candidats: List<Candidat>): List<Detection> {
        val restantes = filtrerParTaille(candidats).sortedByDescending { it.score }.toMutableList()
        val gardees = mutableListOf<Candidat>()
        while (restantes.isNotEmpty()) {
            val meilleure = restantes.removeAt(0)
            gardees.add(meilleure)
            restantes.removeAll {
                iou(meilleure, it) > IOU_THRESHOLD ||
                    kotlin.math.abs(meilleure.cy - it.cy) < PROXIMITE_VERTICALE * maxOf(meilleure.h, it.h)
            }
        }
        // 12/12/2026 (demande de Marco) : sous le seuil de confiance normal, on garde le label
        // SUSPECTÉ (ex. "XX") au lieu de le remplacer par un "?" générique qui effaçait
        // l'information - ReconstructionEncheres.kt se sert du score (pas du label) pour marquer
        // l'annonce "incertaine" côté affichage, et pour tenter l'hypothèse parasite.
        return gardees.map { Detection(it.label, it.cx, it.cy, it.w, it.h, it.score) }
    }

    fun close() { session.close(); env.close() }
}
