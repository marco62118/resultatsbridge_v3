package app.resultatsbridge.client

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.nio.FloatBuffer

// 19/11/2026 : inputHeight rendu configurable - le modèle v29 a été entraîné sur des images
// 640x480 (ratio réel 4:3, "Fit within") contrairement à v21 qui utilisait 640x384 ("Stretch"
// 5:3) - un mauvais inputHeight ferait planter l'inférence (forme de tenseur incompatible).
// 05/12/2026 : valeurs par défaut du constructeur alignées sur Nano v30 (nouveau modèle par
// défaut, remplace Medium v29/v30) - aucun point d'appel du projet n'utilisait ces valeurs par
// défaut (tous passent explicitement modelFileName/inputHeight), donc ce changement n'a aucun
// effet pratique, juste la cohérence.
class Yolo11Detector(context: Context, modelFileName: String = MODEL_FILE_NANO_V30, inputHeight: Int = 480) {

    companion object {
        // 22/11/2026 : modèles SMALL/SMALL_V11/SMALL_V12/SMALL_V15/MEDIUM_V21 retirés (constantes
        // ET fichiers .onnx dans assets/) pour réduire la taille de l'APK distribué (335 Mo avec
        // tous les modèles de test embarqués).
        // 05/12/2026 (demande de Marco) : MEDIUM_V29 et MEDIUM_V30 retirés à leur tour (constantes
        // ET fichiers .onnx) - comparaison terrain concluante en faveur de Nano v30 (voir plus bas),
        // promu modèle PAR DÉFAUT à leur place.
        // 05/12/2026 (demande de Marco) : même dataset v30 que l'ancien Medium v30 (PAS la
        // rotation 90° de v31/v35, abandonnée le 29/11), mais architecture YOLOv11 SMALL -
        // gardé en option de test après comparaison terrain concluante (vitesse et qualité).
        const val MODEL_FILE_SMALL_V30 = "bridge_yolo11s_v30_bridge_best.onnx"
        // 05/12/2026 (demande de Marco) : même dataset v30, architecture YOLOv11 NANO (encore
        // plus légère que Small) - entraînement Colab terminé en 32min (EarlyStopping epoch 52,
        // meilleur epoch 27, mAP50=98,6%, comparable à Small/Medium sur ce dataset). Confirmé en
        // conditions réelles le plus rapide des 3 (Medium/Small/Nano) avec une qualité de
        // détection équivalente - promu modèle PAR DÉFAUT.
        const val MODEL_FILE_NANO_V30 = "bridge_yolo11n_v30_bridge_best.onnx"
        private const val CONFIDENCE_THRESHOLD = 0.25f

        // À vérifier avec data.yaml du dataset v2 après entraînement Colab
        val LABELS = listOf(
            "10C","10K","10P","10T",
            "2C","2K","2P","2T",
            "3C","3K","3P","3T",
            "4C","4K","4P","4T",
            "5C","5K","5P","5T",
            "6C","6K","6P","6T",
            "7C","7K","7P","7T",
            "8C","8K","8P","8T",
            "9C","9K","9P","9T",
            "AC","AK","AP","AT",
            "DC","DK","DP","DT",
            "RC","RK","RP","RT",
            "VC","VK","VP","VT"
        )
    }

    private val inputW: Int = 640
    private val inputH: Int = inputHeight

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession

    init {
        val modelFile = File(context.filesDir, modelFileName)
        if (!modelFile.exists()) {
            context.assets.open(modelFileName).use { input ->
                modelFile.outputStream().use { output -> input.copyTo(output) }
            }
        }
        // 28/11/2026 (demande de Marco) : NNAPI testé puis RETIRÉ - mesuré à 18-24s/main
        // d'inférence sur son téléphone (pilote NNAPI du fabricant visiblement très mal
        // optimisé pour ce modèle), bien pire que le CPU seul (~5-6s/main avant ce fichier).
        // Problème connu et fréquent sur beaucoup d'Android non haut de gamme - NNAPI peut
        // ralentir au lieu d'accélérer. On garde uniquement le multi-thread CPU (compatible
        // minSdk 23/Android 6, sans risque de ce type de régression).
        val threads = Runtime.getRuntime().availableProcessors()
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(threads) }
        session = env.createSession(modelFile.absolutePath, options)
    }

    // Retourne List<Triple(code, cx_normalisé, confiance)> trié par cx — même interface que RtDetrDetector
    fun detect(bitmap: Bitmap): List<Triple<String, Float, Float>> {
        val inputTensor = preprocess(bitmap)
        val inputName = session.inputNames.iterator().next()
        val results = session.run(mapOf(inputName to inputTensor))
        inputTensor.close()
        @Suppress("UNCHECKED_CAST")
        // YOLOv11 ONNX : [1, num_classes+4, num_anchors] = [1, 56, 8400]
        val raw = (results[0].value as Array<Array<FloatArray>>)[0]
        results.close()
        return postProcess(raw)
    }

    private fun preprocess(bitmap: Bitmap): OnnxTensor {
        val resized = Bitmap.createScaledBitmap(bitmap, inputW, inputH, true)
        val pixels = IntArray(inputW * inputH)
        resized.getPixels(pixels, 0, inputW, 0, 0, inputW, inputH)
        val fb = FloatBuffer.allocate(3 * inputW * inputH)
        for (p in pixels) fb.put(((p shr 16) and 0xFF) / 255.0f)
        for (p in pixels) fb.put(((p shr 8)  and 0xFF) / 255.0f)
        for (p in pixels) fb.put((p           and 0xFF) / 255.0f)
        fb.rewind()
        return OnnxTensor.createTensor(env, fb, longArrayOf(1, 3, inputH.toLong(), inputW.toLong()))
    }

    // Format YOLOv11 : raw[ligne][ancre]
    //   lignes 0-3       = cx, cy, w, h en pixels (0..INPUT_SIZE)
    //   lignes 4..4+N-1  = score de chaque classe (N=52 cartes)
    // Pour chaque ancre : trouver la classe avec le score max, garder si > seuil.
    // Si une même classe est détectée plusieurs fois → garder la plus confiante.
    private fun postProcess(raw: Array<FloatArray>): List<Triple<String, Float, Float>> {
        val numAnchors = raw[0].size
        val numClasses = raw.size - 4

        data class Best(val score: Float, val cx: Float)
        val best = mutableMapOf<Int, Best>()

        for (j in 0 until numAnchors) {
            var bestCls = -1
            var bestScore = CONFIDENCE_THRESHOLD
            for (c in 0 until numClasses) {
                val score = raw[4 + c][j]
                if (score > bestScore) { bestScore = score; bestCls = c }
            }
            if (bestCls == -1 || bestCls !in LABELS.indices) continue
            val cxNorm = raw[0][j] / inputW
            val cur = best[bestCls]
            if (cur == null || bestScore > cur.score) best[bestCls] = Best(bestScore, cxNorm)
        }
        return best.entries.sortedBy { it.value.cx }.map { (cls, b) -> Triple(LABELS[cls], b.cx, b.score) }
    }

    // 19/11/2026 (demande de Marco) : CardBox + detectBoxes() — variante indépendante de
    // detect()/postProcess() qui garde la position ET la taille complètes (cx, cy, w, h,
    // normalisés 0..1) de chaque box, pour le visualiseur "photo + box dessinées"
    // (PhotoBoxesViewer.kt). N'affecte en rien detect()/postProcess() existants — module
    // facilement retirable si non retenu.
    data class CardBox(val code: String, val cx: Float, val cy: Float, val w: Float, val h: Float, val confidence: Float)

    fun detectBoxes(bitmap: Bitmap): List<CardBox> {
        val inputTensor = preprocess(bitmap)
        val inputName = session.inputNames.iterator().next()
        val results = session.run(mapOf(inputName to inputTensor))
        inputTensor.close()
        @Suppress("UNCHECKED_CAST")
        val raw = (results[0].value as Array<Array<FloatArray>>)[0]
        results.close()
        return postProcessBoxes(raw)
    }

    // 19/11/2026 : revenu au "1 seul box par classe sur toute l'image" (identique à
    // postProcess()/detect()) - une tentative de NMS spatiale (sans regarder la classe) a été
    // testée puis abandonnée : dans un jeu de cartes, une même carte (ex. 7♥) ne peut
    // physiquement apparaître qu'une seule fois, donc "1 par classe" n'était pas un bug mais
    // la bonne règle métier - la NMS spatiale laissait au contraire survivre des box en double/
    // quadruple sur les cartes du bord (moins cachées, plusieurs détections proches pour la
    // MÊME carte).
    private fun postProcessBoxes(raw: Array<FloatArray>): List<CardBox> {
        val numAnchors = raw[0].size
        val numClasses = raw.size - 4

        data class BestBox(val score: Float, val cx: Float, val cy: Float, val w: Float, val h: Float)
        val best = mutableMapOf<Int, BestBox>()

        for (j in 0 until numAnchors) {
            var bestCls = -1
            var bestScore = CONFIDENCE_THRESHOLD
            for (c in 0 until numClasses) {
                val score = raw[4 + c][j]
                if (score > bestScore) { bestScore = score; bestCls = c }
            }
            if (bestCls == -1 || bestCls !in LABELS.indices) continue
            val cxNorm = raw[0][j] / inputW
            val cyNorm = raw[1][j] / inputH
            val wNorm  = raw[2][j] / inputW
            val hNorm  = raw[3][j] / inputH
            val cur = best[bestCls]
            if (cur == null || bestScore > cur.score) best[bestCls] = BestBox(bestScore, cxNorm, cyNorm, wNorm, hNorm)
        }
        return best.entries.sortedBy { it.value.cx }.map { (cls, b) -> CardBox(LABELS[cls], b.cx, b.cy, b.w, b.h, b.score) }
    }

    // 20/11/2026 (demande de Marco) : TOUTES les détections brutes, sans AUCUNE réduction - ni
    // "1 classe par ancre" (comme detectBoxes()/detect() qui ne gardent que l'argmax de chaque
    // ancre) ni "1 ancre par classe sur toute l'image" (la réduction faite ensuite dans
    // postProcessBoxes()). Objectif : voir, pour une classe donnée, TOUTES ses occurrences à
    // travers la photo avec leur vraie position x,y et leur %, avant de décider lesquelles sont
    // la vraie carte et lesquelles sont du bruit - demande explicite de vérifier d'abord les
    // données brutes plutôt que de supposer leur forme (ex. désaccord sur une détection "au même
    // endroit" qui s'est avérée fausse une fois vérifiée en x ET y).
    // Une même ancre peut dépasser le seuil pour PLUSIEURS classes (contrairement à
    // detectBoxes() qui ne garde que l'argmax de l'ancre) - on les garde toutes aussi.
    fun detectToutesCandidates(bitmap: Bitmap): List<CardBox> {
        val inputTensor = preprocess(bitmap)
        val inputName = session.inputNames.iterator().next()
        val results = session.run(mapOf(inputName to inputTensor))
        inputTensor.close()
        @Suppress("UNCHECKED_CAST")
        val raw = (results[0].value as Array<Array<FloatArray>>)[0]
        results.close()
        return extraireToutesCandidates(raw)
    }

    // 04/12/2026 (demande de Marco, enquête sur la durée photo→résultat) : detectBoxes() et
    // detectToutesCandidates() refaisaient chacune leur propre inférence ONNX sur la même photo
    // (~4-6s chacune sur le Samsung testé) alors qu'elles ne diffèrent que par le post-traitement
    // du même tenseur brut - l'écran de saisie en tournoi (traiterPhoto()) appelait les deux à la
    // suite pour la même photo, doublant inutilement le temps d'analyse. Une seule inférence ici,
    // post-traitée des 2 façons - même principe que la fusion déjà faite le 28/11 côté écran batch.
    fun detectBoxesEtCandidats(bitmap: Bitmap): Pair<List<CardBox>, List<CardBox>> {
        val inputTensor = preprocess(bitmap)
        val inputName = session.inputNames.iterator().next()
        val results = session.run(mapOf(inputName to inputTensor))
        inputTensor.close()
        @Suppress("UNCHECKED_CAST")
        val raw = (results[0].value as Array<Array<FloatArray>>)[0]
        results.close()
        return postProcessBoxes(raw) to extraireToutesCandidates(raw)
    }

    private fun extraireToutesCandidates(raw: Array<FloatArray>): List<CardBox> {
        val numAnchors = raw[0].size
        val numClasses = raw.size - 4
        val out = mutableListOf<CardBox>()
        for (j in 0 until numAnchors) {
            val cxNorm = raw[0][j] / inputW
            val cyNorm = raw[1][j] / inputH
            val wNorm  = raw[2][j] / inputW
            val hNorm  = raw[3][j] / inputH
            for (c in 0 until numClasses) {
                val score = raw[4 + c][j]
                if (score > CONFIDENCE_THRESHOLD && c in LABELS.indices) {
                    out.add(CardBox(LABELS[c], cxNorm, cyNorm, wNorm, hNorm, score))
                }
            }
        }
        return out
    }

    fun close() { session.close(); env.close() }
}
