package app.resultatsbridge.screens

import android.Manifest
import app.resultatsbridge.BuildConfig
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Build
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import app.resultatsbridge.client.Yolo11Detector
import app.resultatsbridge.common.ui.components.BoutonRetour
import app.resultatsbridge.common.ui.components.CarteUnifiee
import app.resultatsbridge.common.ui.components.SuiteSymbol
import app.resultatsbridge.common.ui.components.TextSuites
import app.resultatsbridge.common.EcranPleinScaffold
import app.resultatsbridge.common.model.Carte
import app.resultatsbridge.common.model.JeuDeCartes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class SaisieMode { MANUEL, PHOTO }
// 05/12/2026 (demande de Marco) : YOLO11 (Medium v29) et YOLO11_V30 (Medium v30) retirés -
// Nano v30 promu modèle PAR DÉFAUT, Small v30 gardé en option de test.
private enum class ModelePhoto { YOLO11_SMALL_V30, YOLO11_NANO_V30 }

private data class DiagnosticDonne(
    val manquantes   : List<String>,           // codes absents des 52 (identifiés uniques)
    val doublonsIntra: Map<Int, List<String>>, // main → codes apparaissant 2+ fois dans cette main
    val doublonsInter: Map<String, List<Int>>, // code → indices des mains qui le portent (≥2 mains)
    val inconnus     : Map<Int, Int>,          // main → nb de "?"
    val comptes      : List<Int>               // taille de chaque main
)

private fun returnCardToBlocFn(carte: Carte, blocs: SnapshotStateList<SnapshotStateList<Carte?>>) {
    val origIndex = JeuDeCartes.toutesLesCartes.indexOfFirst {
        it.valeur == carte.valeur && it.couleur == carte.couleur
    }
    if (origIndex < 0) return
    blocs.getOrNull(origIndex / 13)?.set(origIndex % 13, carte)
}

private fun trierMainFn(main: MutableList<Carte>) {
    val ordreCouleurs = listOf("P","C","T","K")
    val ordreValeurs  = listOf("A","R","D","V","10","9","8","7","6","5","4","3","2")
    main.sortWith(compareBy({ ordreCouleurs.indexOf(it.couleur) }, { ordreValeurs.indexOf(it.valeur) }))
}

// ─────────────────────────────────────────────────────────────────────────────
// Helpers analyse
// ─────────────────────────────────────────────────────────────────────────────

// 25/11/2026 (demande de Marco) : "conserver les photos si je ne peux pas les récupérer, ça ne
// sert à rien" - en debug, la photo est donc copiée dans la galerie publique (Pictures/
// ResultatsBridge) via MediaStore au lieu de rester dans le cache privé de l'appli : elle
// devient visible dans l'appli Galerie et récupérable par n'importe quel moyen normal (câble
// USB, Google Photos, etc.), sans adb/root. En release : ne fait rien (aucune photo gardée).
// "Best effort" volontaire (try/catch large) : un souci d'écriture galerie ne doit jamais
// empêcher l'enregistrement de la donne, qui est l'action principale de l'utilisateur.
private fun sauvegarderPhotoEnGalerie(context: Context, file: File) {
    if (!BuildConfig.DEBUG) return
    try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ResultatsBridge")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
        }
    } catch (_: Exception) { /* ignoré volontairement, voir commentaire ci-dessus */ }
}

// 27/11/2026 (demande de Marco) : décodage à taille réduite (inSampleSize) au lieu de la
// pleine résolution (ex. 4000x3000+) - le modèle ne garde de toute façon que 640x480 au final
// (Yolo11Detector.preprocess()). maxDim=1000 laisse de la marge avant ce redimensionnement
// final précis.
// 28/11/2026 (demande de Marco) : rotation EXIF retirée - vérifié sur 28 photos réelles,
// toujours orientation=6 (1440x1080, appareil tenu en paysage comme demandé au joueur),
// l'EXIF ne varie que si l'appareil est tenu en vertical, ce qui n'arrive jamais ici. Le fixe
// pivoter90CCW (ex-traiterPhoto()) compensait cette rotation EXIF pour revenir pile à l'image
// brute du capteur (1440x1080 paysage, cartes verticales sur la petite hauteur) - exactement
// l'orientation du dataset d'entraînement. Les deux rotations faisaient donc 2 copies de
// bitmap pour un résultat net nul : autant garder le bitmap brut directement.
// 04/12/2026 (demande de Marco) : hypothèse du 28/11 fausse pour le Huawei - confirmé par test
// (orientation EXIF totalement figée par appareil, 1 pour le Huawei/6 pour le Samsung, ne varie
// JAMAIS quelle que soit la façon de tenir le téléphone - ni l'un ni l'autre n'est donc un signal
// par photo). L'image brute du Huawei n'est PAS alignée sur le dataset comme celle du Samsung.
// Rotation de correction réintroduite, mais mémorisée par installation (SharedPreferences,
// PAS par modèle/marque codé en dur) - voir rotationCalibreeOuNull/enregistrerRotationCalibree/
// rotationInitialeDepuisExif, qui pilotent cette rotation à partir d'un test réel sur l'appareil.
private fun loadBitmapExif(file: File, rotationDegrees: Int = 0, maxDim: Int = 1000): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var inSampleSize = 1
    while (bounds.outWidth / inSampleSize > maxDim || bounds.outHeight / inSampleSize > maxDim) {
        inSampleSize *= 2
    }
    val options = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
    val bmp = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
    if (rotationDegrees == 0) return bmp
    val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
}

// 04/12/2026 (demande de Marco) : calibration de la rotation par installation - voir
// commentaire de loadBitmapExif() ci-dessus. "SharedPreferences" nom fixe, une seule valeur
// par téléphone (pas de notion de modèle) ; null = pas encore calibré sur cet appareil.
private const val PREFS_ROTATION = "resultatsbridge_rotation_camera"
private const val CLE_ROTATION_CALIBREE = "rotation_calibree_degres"

private fun rotationCalibreeOuNull(context: Context): Int? {
    val prefs = context.getSharedPreferences(PREFS_ROTATION, Context.MODE_PRIVATE)
    return if (prefs.contains(CLE_ROTATION_CALIBREE)) prefs.getInt(CLE_ROTATION_CALIBREE, 0) else null
}

private fun enregistrerRotationCalibree(context: Context, degres: Int) {
    context.getSharedPreferences(PREFS_ROTATION, Context.MODE_PRIVATE)
        .edit().putInt(CLE_ROTATION_CALIBREE, degres).apply()
}

// Devine une rotation de départ à partir de l'EXIF de CETTE photo : orientation=6 (Samsung,
// confirmé) → image brute déjà alignée sur le dataset, on ne fait rien (0°). orientation=1
// (Huawei, confirmé) → on tente 270° (05/12/2026 : 90° testé dans le mauvais sens par rapport
// aux cartes sur le Huawei, confirmé par Marco en visualisant la photo+box - le texte des box
// se retrouvait à l'envers). Toute autre valeur (appareil non encore rencontré) → 0° par défaut,
// pas de supposition. Seulement utilisé comme point de départ lors de la calibration initiale
// sur un nouvel appareil, jamais répété ensuite (voir rotationCalibreeOuNull).
private fun rotationInitialeDepuisExif(file: File): Int {
    val orientation = try {
        ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }
    return when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 0
        ExifInterface.ORIENTATION_NORMAL -> 270
        else -> 0
    }
}

// Seuil de qualité utilisé pour juger une calibration de rotation : moins de la moitié des 13
// cartes reconnues ("?") = rotation manifestement fausse, on retente avec l'autre (04/12/2026,
// seuil confirmé par Marco).
private fun rotationCalibrationEstMauvaise(codes: List<String>): Boolean =
    codes.count { it == "?" } > 6

// ─────────────────────────────────────────────────────────────────────────────
// gapFill : reconstruit une main de 13 cartes à partir des détections brutes.
//
// ENTRÉE : liste de Triple(code_carte, position_x, confiance) triée par position_x
//          position_x : 0.0 = gauche de l'image, 1.0 = droite
//          confiance  : score du modèle, 0.0 → 1.0 (ex: 0.87 = 87 %)
//
// ÉTAPES (dans l'ordre) :
//   1. Chevauchement (distance < 0.02) — SEULEMENT si > 13 cartes :
//      deux boîtes qui se chevauchent = même carte lue 2 fois par le modèle
//      → on garde la plus confiante, on supprime l'autre
//      (si ≤ 13 cartes, on ne touche pas : ce sont peut-être vraiment 2 cartes proches)
//   2. Code doublon à deux positions différentes :
//      • si > 13 cartes → supprimer la moins confiante (en trop)
//      • si = 13 cartes → remplacer par "?" (vraie carte non détectée à cet endroit)
//   3. Si < 13 cartes → combler les trous avec "?" proportionnellement aux espaces visuels
//
// SORTIE : liste de 13 éléments, code carte ("RP", "8T"…) ou "?"
// ─────────────────────────────────────────────────────────────────────────────
private fun gapFill(sorted: List<Triple<String, Float, Float>>): List<String> {
    if (sorted.isEmpty()) return List(13) { "?" }

    Log.d("BridgeGapFill", "Détections (${sorted.size}): ${sorted.joinToString { "${it.first}@${"%.3f".format(it.second)}(${(it.third*100).toInt()}%)" }}")

    val working = sorted.toMutableList()

    // ── Étape 1 : boîtes qui se chevauchent (distance < 0.02) ────────────────
    // 04/09/2026 (bug signalé par Marco) : remis conforme au commentaire d'en-tête de
    // la fonction ("SEULEMENT si > 13 cartes") — la boucle s'arrête dès qu'on est
    // revenu à 13, au lieu de continuer à comparer les paires suivantes. Sans ce
    // garde-fou, dans une main en éventail, 2 cartes VRAIMENT différentes peuvent être
    // à moins de 0.02 l'une de l'autre à un autre endroit de la main (chevauchement
    // visuel dû à l'éventail, pas une double détection) et se faire supprimer à tort
    // après que la vraie carte en trop a déjà été retirée (cas vérifié en photo par
    // Marco : 2K@0.159 dupliquait bien 2C@0.159 dist=0.000, mais DC@0.178 supprimé
    // ensuite dist=0.019 était une carte réelle bien séparée visuellement).
    var i = 0
    while (working.size > 13 && i < working.size - 1) {
        val dist = working[i + 1].second - working[i].second
        if (dist < 0.02f) {
            val keepFirst = working[i].third >= working[i + 1].third
            val removed = if (keepFirst) working[i + 1] else working[i]
            Log.d("BridgeGapFill", "Chevauch. supprimé: ${removed.first}(${(removed.third*100).toInt()}%) dist=${"%.3f".format(dist)}")
            working.removeAt(if (keepFirst) i + 1 else i)
            // Ne pas incrémenter i : on revérifie la nouvelle paire (i, i+1)
        } else {
            i++
        }
    }

    // ── Étape 2 : code doublon à 2 positions différentes ─────────────────────
    // (si < 13 après étape 1, pas de doublon possible — gapFill ajoutera des "?")
    if (working.size > 13) {
        // > 13 cartes : pour chaque code en double, supprimer le moins confiant
        val best = mutableMapOf<String, Int>()   // code → index de la meilleure occurrence
        val toRemove = mutableListOf<Int>()
        for (i in working.indices) {
            val code = working[i].first
            if (code == "?") continue
            val prev = best[code]
            if (prev != null) {
                if (working[i].third > working[prev].third) { toRemove.add(prev); best[code] = i }
                else toRemove.add(i)
            } else best[code] = i
        }
        if (toRemove.isNotEmpty()) {
            Log.d("BridgeGapFill", "Doublons code supprimés (${toRemove.size}): ${toRemove.map { working[it].first }}")
            toRemove.sortedDescending().forEach { working.removeAt(it) }
        }
    } else {
        // = 13 cartes : remplacer le MOINS CONFIANT des doublons par "?"
        val best = mutableMapOf<String, Int>()   // code → index de la meilleure occurrence
        val toReplace = mutableListOf<Int>()
        for (i in working.indices) {
            val code = working[i].first
            if (code == "?") continue
            val prev = best[code]
            if (prev != null) {
                if (working[i].third > working[prev].third) { toReplace.add(prev); best[code] = i }
                else toReplace.add(i)
            } else best[code] = i
        }
        for (i in toReplace) {
            Log.d("BridgeGapFill", "Doublon ${working[i].first}(${(working[i].third*100).toInt()}%) → ? (gardé: ${(working[best[working[i].first]!!].third*100).toInt()}%)")
            working[i] = Triple("?", working[i].second, 0f)
        }
    }

    val n = working.size
    val missing = (13 - n).coerceAtLeast(0)

    if (missing == 0) {
        Log.d("BridgeGapFill", "13 → OK : ${working.map { it.first }}")
        return working.map { it.first }
    }

    if (n <= 1) {
        val result = mutableListOf<String>()
        if (n == 1) result.add(working[0].first)
        while (result.size < 13) result.add("?")
        Log.d("BridgeGapFill", "≤1 carte → rembourrage ? : $result")
        return result
    }

    // ── Étape 3 : gap-fill proportionnel ─────────────────────────────────────
    // gap[0] = espace avant la 1ère carte, gap[i] = entre cartes i-1 et i,
    // gap[n] = après la dernière. On distribue les `missing` "?" proportionnellement.
    val positions = working.map { it.second }
    val gapSizes = FloatArray(n + 1)
    gapSizes[0] = positions[0]
    for (i in 1 until n) gapSizes[i] = positions[i] - positions[i - 1]
    gapSizes[n] = 1f - positions[n - 1]
    val totalGap = gapSizes.sum().coerceAtLeast(0.0001f)

    val insertions = IntArray(n + 1)
    var assigned = 0
    for (i in gapSizes.indices) {
        val v = ((gapSizes[i] / totalGap) * missing).toInt()
        insertions[i] = v; assigned += v
    }
    var remaining = missing - assigned
    gapSizes.indices.sortedByDescending { gapSizes[it] }.forEach { i ->
        if (remaining-- > 0) insertions[i]++
    }

    Log.d("BridgeGapFill", "Missing=$missing, gaps=${gapSizes.map { "%.3f".format(it) }}, insertions=${insertions.toList()}")

    val result = mutableListOf<String>()
    repeat(insertions[0]) { result.add("?") }
    result.add(working[0].first)
    for (i in 1 until n) {
        repeat(insertions[i]) { result.add("?") }
        result.add(working[i].first)
    }
    repeat(insertions[n]) { result.add("?") }
    Log.d("BridgeGapFill", "Résultat (${result.size}): $result")
    return result
}

private fun pivoter90CCW(bmp: Bitmap): Bitmap {
    val matrix = Matrix().apply { postRotate(-90f) }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
}

private fun pivoter90CW(bmp: Bitmap): Bitmap {
    val matrix = Matrix().apply { postRotate(90f) }
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
}

private fun analyserDetectionsLocales(dets: List<Triple<String, Float, Float>>): Pair<List<String>, Map<String, Float>> {
    val confMap = dets.associate { it.first to it.third }
    return gapFill(dets) to confMap
}

// 20/11/2026 (demande de Marco) : "il faut commencer par ça" - avant toute hypothèse sur le
// regroupement par classe, voir d'abord TOUTES les détections brutes (position x ET y, %) telles
// que renvoyées par le modèle, sans aucune réduction. Pur logging, ne touche à aucune donnée de
// jeu (cartesCodes/boxesParMain) - groupé par classe puis trié par % décroissant, comme demandé.
// 21/11/2026 (demande de Marco) : "le système mis en place devrait s'appliquer à tous les
// modèles" - séparé en 2 pour que Roboflow (candidats obtenus via l'API, pas via un
// Yolo11Detector) puisse réutiliser le regroupement+log sans dépendre d'un détecteur ONNX.
private fun logEtRegrouperCandidats(candidats: List<Yolo11Detector.CardBox>, idxMain: Int): List<OccurrenceClasse> {
    try {
        val parClasse = candidats.groupBy { it.code }
            .toSortedMap()
            .entries.joinToString("  ||  ") { (code, liste) ->
                code + " : " + liste.sortedByDescending { it.confidence }
                    .joinToString(", ") { "${(it.confidence * 100).toInt()}% x${"%.3f".format(it.cx)}y${"%.3f".format(it.cy)}" }
            }
        Log.d("BridgeRawCandidats", "Main $idxMain (${candidats.size} candidats bruts) : $parClasse")

        // 20/11/2026 (demande de Marco) : une carte en éventail montre normalement son coin
        // haut-gauche ET bas-gauche (2 "occurrences" légitimes de la même classe, PAS un doublon),
        // la carte à l'extérieur droite peut en montrer jusqu'à 4 (ses 4 coins visibles) - la
        // grille dense du modèle redétecte en plus chaque coin plusieurs fois (jitter de quelques
        // millièmes) - on fusionne donc d'abord les détections très proches d'une même classe pour
        // ne garder que les occurrences réellement distinctes (coins réels), avant de pouvoir dire
        // si une classe a "trop" d'occurrences (> 4, ou > 2 si ce n'est pas la carte extrême).
        // 20/11/2026 (correction de Marco) : 1 occurrence au lieu de 2 ne veut pas forcément dire
        // "coin hors cadre" - le plus souvent c'est un coin caché par une autre carte mal alignée.
        val occurrences = regrouperCandidatsParOccurrence(candidats)
        val parClasseGroupe = occurrences.groupBy { it.code }.toSortedMap()
            .entries.joinToString("  ||  ") { (code, liste) ->
                code + "(" + liste.size + ") : " + liste.sortedByDescending { it.confidence }
                    .joinToString(", ") { "${(it.confidence * 100).toInt()}% x${"%.3f".format(it.cx)}y${"%.3f".format(it.cy)} [${it.nbDetections} détect.]" }
            }
        Log.d("BridgeOccurrences", "Main $idxMain : $parClasseGroupe")
        return occurrences
    } catch (_: Exception) { return emptyList() }
}


// 21/11/2026 : organigramme complet mis au point avec Marco (sa structure + nos précisions) :
//   1. Compter les classes par main → trop (1a) / pas assez (1b)
//   2. Classes des 52 jamais vues nulle part → manquante(s)
//   3. Main en trop (1a) sans doublon inter-main pour l'expliquer → supprimer la classe la plus
//      faible de CETTE main (pas de critère géométrique fiable - cartes mal alignées - Marco
//      accepte le risque de faire apparaître une manquante à la place, la position exacte du
//      résumé n'a pas d'importance)
//   4. Classe présente dans 2+ mains → si une main porteuse est EN TROP, on la lui retire
//      seulement si son % y est inférieur à ailleurs (sinon doute, rien de supprimé) ; si
//      aucune main porteuse n'est en trop, simple comparaison de % (jamais le déficit d'une
//      main comme motif pour lui voler une carte ailleurs) ; reboucle jusqu'à point fixe
//   8. Main(s) en déficit + carte(s) manquante(s) des 52 → si une seule main est en déficit,
//      toutes les manquantes lui reviennent forcément (assignées, pas juste suggérées) ; sinon,
//      aucune preuve pour trancher → laissées "?" dans les mains concernées (la suggestion-chip
//      existante de calculerSuggestionsDonne() les proposera, inchangée).
// Garanti mathématiquement de toujours trouver une explication (52 cartes = 4×13, jamais
// d'impasse silencieuse) - seule l'affectation PRÉCISE d'une main en déficit à une carte
// manquante peut rester ambiguë si plusieurs des deux à la fois (aucune position pour trancher).
//
// 21/11/2026 (demande de Marco) : ce moteur est désormais la vraie source de `cartesCodes`
// (remplace `gapFill()` pour les modèles YOLO11 locaux) - `ResolutionCroisee.cartesParMain`
// est écrit directement dans `cartesCodes` par `traiterPhoto()`, pas seulement loggé.
private data class ResolutionCroisee(
    val cartesParMain: List<List<String>>,
    val confidencesParMain: List<Map<String, Float>>,
    val lignesLog: List<String>,
    // 05/12/2026 (demande de Marco) : nombre de cartes assignées par pure déduction (confiance
    // 0%, jamais détectées même faiblement) par main - voir alerteEclairage dans PhotoSaisieContent.
    val deductionsParMain: List<Int> = listOf(0, 0, 0, 0)
)

private data class EntreeResolution(val cx: Float, val confidence: Float)

private fun resoudreOrganigrammeComplet(occurrencesParMain: List<List<OccurrenceClasse>>): ResolutionCroisee {
    val lignes = mutableListOf<String>()

    // Nettoyage de bruit (indépendant du comptage : une classe ne compte qu'une fois par main
    // quel que soit son nombre d'occurrences) - 1 à 4 occurrences sont toutes normales (3 = carte
    // extérieure avec un coin hors cadre/non détecté), seul 5+ est impossible (max 4 coins réels).
    occurrencesParMain.forEachIndexed { idx, occs ->
        occs.groupBy { it.code }.forEach { (code, liste) ->
            if (liste.size > 4) {
                val pireConf = liste.minOf { it.confidence }
                lignes.add("⚠ Main $idx : $code a ${liste.size} occurrences (max possible 4) - au moins la plus faible (${(pireConf * 100).toInt()}%) est forcément fausse")
            }
        }
    }

    // Meilleure confiance (+ sa position x) par classe, par main - mutable pour retirer au fil de la résolution.
    val parMain = (0..3).map { idx ->
        occurrencesParMain[idx].groupBy { it.code }
            .mapValues { (_, liste) -> liste.maxByOrNull { it.confidence }!!.let { EntreeResolution(it.cx, it.confidence) } }
            .toMutableMap()
    }

    // ── Étape 4 (clarifiée par Marco, 21/11/2026) : un doublon n'est JAMAIS retiré à cause du
    // déficit d'une autre main (ça volait des cartes solides à des mains complètes) - la vraie
    // règle :
    //   - si l'une des mains qui porte cette classe est EN TROP (>13) : on la retire de là
    //     SEULEMENT si son % y est inférieur au meilleur % trouvé ailleurs pour la même classe ;
    //     si son % y est au contraire égal/supérieur → DOUTE, on ne retire rien (signalé en log).
    //   - si AUCUNE des mains qui portent cette classe n'est en trop (ex. une main complète ET
    //     une main en déficit partagent la même classe - cas réel confirmé par Marco avec AC
    //     88% Est / 40% Sud, Sud "en moins" pas "en trop") → simple comparaison de %, on retire
    //     la plus faible, sans jamais regarder le déficit.
    // Chaque retrait peut faire apparaître une NOUVELLE main en trop/en moins ailleurs - on
    // reboucle donc jusqu'à un point fixe (plus aucun changement dans une passe complète).
    var changement = true
    while (changement) {
        changement = false
        val toutesClasses = (0..3).flatMap { parMain[it].keys }.toSet()
        for (code in toutesClasses) {
            val presences = (0..3).filter { code in parMain[it] }
            if (presences.size <= 1) continue
            val enTrop = presences.filter { parMain[it].size > 13 }
            if (enTrop.isNotEmpty()) {
                for (idx in enTrop) {
                    val conf = parMain[idx].getValue(code).confidence
                    val meilleureAilleurs = (presences - idx).maxOf { parMain[it].getValue(code).confidence }
                    if (conf < meilleureAilleurs) {
                        val gagnant = (presences - idx).maxByOrNull { parMain[it].getValue(code).confidence }!!
                        parMain[idx].remove(code)
                        lignes.add("✅ $code : supprimé de main $idx (${(conf * 100).toInt()}%, main en trop) - gardé dans main $gagnant (${(meilleureAilleurs * 100).toInt()}%)")
                        changement = true
                    } else {
                        lignes.add("⏳ $code : main $idx en trop mais % (${(conf * 100).toInt()}%) pas inférieur à ailleurs (${(meilleureAilleurs * 100).toInt()}%) - doute, non supprimé")
                    }
                }
            } else {
                val gagnant = presences.maxByOrNull { parMain[it].getValue(code).confidence }!!
                for (idx in presences) {
                    if (idx == gagnant) continue
                    val conf = parMain[idx].remove(code)!!.confidence
                    lignes.add("✅ $code : supprimé de main $idx (${(conf * 100).toInt()}%) - gardé dans main $gagnant (${(parMain[gagnant].getValue(code).confidence * 100).toInt()}%, aucune main en trop ici)")
                    changement = true
                }
            }
        }
    }

    // ── Étape 3 : main(s) encore en trop après les doublons inter-mains ──────────────────
    for (idx in 0..3) {
        while (parMain[idx].size > 13) {
            val pire = parMain[idx].entries.minByOrNull { it.value.confidence }!!
            parMain[idx].remove(pire.key)
            lignes.add("✅ ${pire.key} : supprimé de main $idx (${(pire.value.confidence * 100).toInt()}%, la plus faible de cette main) - aucun doublon inter-main trouvé pour l'expliquer")
        }
    }

    // ── Étape 2/8 : cartes manquantes des 52 + mains en déficit ──────────────────────────
    val classesRestantes = (0..3).flatMap { parMain[it].keys }.toSet()
    val manquantes = Yolo11Detector.LABELS.filter { it !in classesRestantes }
    val deficitFinal = (0..3).map { idx -> 13 - parMain[idx].size }
    val mainsEnDeficit = (0..3).filter { deficitFinal[it] > 0 }

    if (manquantes.isNotEmpty()) lignes.add("⚠ Manquante(s) des 52, aucune détection nulle part même faible : ${manquantes.joinToString(", ")}")
    when {
        manquantes.isEmpty() && mainsEnDeficit.isEmpty() -> {}
        // 21/11/2026 : s'il n'y a qu'UNE SEULE main en déficit, les manquantes lui reviennent
        // forcément (aucune autre main ne peut les recevoir) - assignées ICI (pas juste suggérées),
        // position inconnue donc placées en fin de main (cx=2f, après toutes les positions réelles
        // qui sont dans 0..1) ; confiance 0 pour signaler que c'est déduit, pas détecté.
        mainsEnDeficit.size == 1 -> {
            val h = mainsEnDeficit[0]
            lignes.add("➡ $h : la SEULE main en déficit (${deficitFinal[h]} carte(s)) → ${manquantes.joinToString(", ")} assignée(s) (ordre/position non déterminé(s))")
            manquantes.forEachIndexed { i, code -> parMain[h][code] = EntreeResolution(2f + i * 0.001f, 0f) }
        }
        manquantes.isEmpty() != mainsEnDeficit.isEmpty() ->
            lignes.add("⚠ Incohérence (bug possible) : manquantes=${manquantes} mains en déficit=${mainsEnDeficit} - ces 2 listes devraient toujours être vides ou non-vides ensemble (52 cartes = 4×13)")
        else ->
            lignes.add("⏳ Ambigu : ${manquantes.size} carte(s) manquante(s) (${manquantes.joinToString(", ")}) pour ${mainsEnDeficit.size} main(s) en déficit (${mainsEnDeficit.joinToString(", ") { "main $it (${deficitFinal[it]})" }}) - laissées \"?\" (la suggestion habituelle du résumé proposera les candidats)")
    }

    val cartesParMain = (0..3).map { idx ->
        val liste = parMain[idx].entries.sortedBy { it.value.cx }.map { it.key }.toMutableList()
        while (liste.size < 13) liste.add("?")
        liste
    }
    val confidencesParMain = (0..3).map { idx -> parMain[idx].mapValues { it.value.confidence } }
    // 05/12/2026 : confiance exactement 0f = assignée par déduction ci-dessus (étape 2/8),
    // jamais détectée même faiblement - voir ResolutionCroisee.deductionsParMain.
    val deductionsParMain = (0..3).map { idx -> parMain[idx].values.count { it.confidence == 0f } }

    // 21/11/2026 : dédoublonnage - un "doute" non résolu (⏳) peut se reloguer identique à chaque
    // passage du bouclage à point fixe tant que d'autres classes changent encore ailleurs.
    return ResolutionCroisee(cartesParMain, confidencesParMain, lignes.distinct(), deductionsParMain)
}

private fun logAnalyseOccurrencesGlobales(occurrencesParMain: List<List<OccurrenceClasse>>): ResolutionCroisee {
    return try {
        val res = resoudreOrganigrammeComplet(occurrencesParMain)
        Log.d("BridgeAnalyseOccurrences", if (res.lignesLog.isEmpty()) "RAS - tout cohérent sur les 4 mains" else res.lignesLog.joinToString(" | "))
        res
    } catch (e: Exception) {
        // 28/11/2026 (demande de Marco) : repli vers la résolution rapide PAR MAIN
        // (resoudreUneMain, déjà calculée/affichée pour les 3 premières mains avant que la
        // 4ème arrive) au lieu d'effacer les 4 mains en "?" - signalé par Marco : une
        // disposition de cartes difficile (portrait, paquets de 4-5) a fait planter la
        // résolution croisée, et les 4 mains sont alors toutes reparties à "?" alors que 3
        // d'entre elles étaient déjà correctes. On perd juste la correction croisée
        // (doublons/manquantes entre les 4 mains), pas les détections individuelles.
        Log.d("BridgeAnalyseOccurrences", "Erreur d'analyse (repli par main) : ${e.message}")
        val repli = occurrencesParMain.map { resoudreUneMain(it) }
        ResolutionCroisee(repli.map { it.first }, repli.map { it.second }, emptyList())
    }
}

// 21/11/2026 (demande de Marco) : résolution RAPIDE d'UNE SEULE main (juste après sa photo,
// avant que les 3 autres soient prêtes) - étapes 1+3 seulement (pas de comparaison inter-mains,
// impossible tant que les autres mains n'ont pas encore de données). Remplacée par la résolution
// croisée complète (resoudreOrganigrammeComplet) dès que les 4 mains sont prêtes.
private fun resoudreUneMain(occurrences: List<OccurrenceClasse>): Pair<List<String>, Map<String, Float>> {
    val parClasse = occurrences.groupBy { it.code }
        .mapValues { (_, liste) -> liste.maxByOrNull { it.confidence }!!.let { EntreeResolution(it.cx, it.confidence) } }
        .toMutableMap()
    while (parClasse.size > 13) {
        val pire = parClasse.entries.minByOrNull { it.value.confidence }!!
        parClasse.remove(pire.key)
    }
    val tries = parClasse.entries.sortedBy { it.value.cx }
    val codes = tries.map { it.key }.toMutableList()
    while (codes.size < 13) codes.add("?")
    val confMap = tries.associate { it.key to it.value.confidence }
    return codes to confMap
}

// 20/11/2026 (demande de Marco) : fusionne les détections d'une MÊME classe qui sont très proches
// (jitter de la grille dense du modèle sur un même coin réel) en occurrences distinctes - ne
// fusionne JAMAIS 2 classes différentes entre elles (règle déjà actée précédemment). Approche
// gloutonne : à chaque tour, prend la détection restante la plus confiante comme "représentant"
// de l'occurrence, absorbe toutes les autres détections restantes à moins de [seuilDistance]
// d'ELLE (pas de chaînage transitif), répète jusqu'à épuisement.
private data class OccurrenceClasse(val code: String, val confidence: Float, val cx: Float, val cy: Float, val nbDetections: Int)

private fun regrouperCandidatsParOccurrence(candidats: List<Yolo11Detector.CardBox>, seuilDistance: Float = 0.03f): List<OccurrenceClasse> {
    val resultat = mutableListOf<OccurrenceClasse>()
    for ((code, liste) in candidats.groupBy { it.code }) {
        val restants = liste.sortedByDescending { it.confidence }.toMutableList()
        while (restants.isNotEmpty()) {
            val representant = restants.removeAt(0)
            var nb = 1
            restants.removeAll { autre ->
                val dx = autre.cx - representant.cx
                val dy = autre.cy - representant.cy
                val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                (dist < seuilDistance).also { if (it) nb++ }
            }
            resultat.add(OccurrenceClasse(code, representant.confidence, representant.cx, representant.cy, nb))
        }
    }
    return resultat
}

private fun formatCodeCarte(code: String): String {
    if (code.length < 2) return code
    val sym = when (code.last()) { 'P' -> "♠"; 'C' -> "♥"; 'K' -> "♦"; 'T' -> "♣"; else -> "?" }
    return "${code.dropLast(1)}$sym"
}

// ─────────────────────────────────────────────────────────────────────────────
// diagnostiquerDonne : photographie l'état des 4 mains et détecte tous les problèmes.
//
// C'est la fonction centrale du moteur de correction. Elle est appelée à chaque
// recomposition (chaque fois qu'une carte est modifiée) et produit un snapshot
// complet que les autres fonctions (calculerErreursDonne, calculerSuggestionsDonne,
// calculerSuspectsDonne) utilisent ensuite sans recalculer.
//
// ENTRÉE : cartesCodes[0..3] = les 4 mains (Nord=0, Est=1, Sud=2, Ouest=3)
//          Chaque case est soit un code valide ("RP", "8T"…) soit "?" si inconnu.
//
// ── Ce que calcule chaque variable ──────────────────────────────────────────
//
//   identifiees[i] = codes valides de la main i (on exclut "?" et codes trop courts)
//   ex: Nord a ["RP","8T","?","3C"] → identifiees[0] = ["RP","8T","3C"]
//
//   presentes = union de toutes les cartes identifiées dans les 4 mains
//   ex: {"RP","8T","3C", "AC","2P", ...}
//
//   manquantes = cartes des 52 qui ne sont dans AUCUNE main
//   ex: si 5♣ n'apparaît nulle part → manquantes contient "5T"
//   ⚠ Ce sont les CANDIDATES pour corriger les "?" et les doublons :
//     si on retire un doublon, la vraie carte manquante est dans cette liste.
//
//   doublonsIntra = cartes présentes 2× DANS LA MÊME main
//   Structure : Map<indiceMain, List<codeCarte>>
//   ex: RP détecté 2 fois dans Nord (indice 0) → {0: ["RP"]}
//   Comment : on groupe les codes de chaque main, on filtre ceux avec >1 occurrence.
//
//   occMap = pour chaque code, liste des indices de mains qui le contiennent
//   ex: "RP" est dans Nord (0) et Est (1) → occMap["RP"] = [0, 1]
//   On utilise .distinct() pour ne compter chaque main qu'une fois même si la carte
//   y est en doublon intra (ce doublon est déjà traité séparément).
//
//   doublonsInter = cartes présentes dans au moins 2 MAINS DIFFÉRENTES
//   Structure : Map<codeCarte, List<indiceMain>>
//   ex: "RP" dans Nord et Est → {"RP": [0, 1]}
//
//   inconnus[i] = nombre de "?" dans la main i
//   ex: Nord a 2 "?" → inconnus[0] = 2
//
//   comptes[i] = taille totale de la main i (cartes valides + "?")
//   ex: Nord a 12 cartes valides + 1 "?" → comptes[0] = 13 ✓
//   ex: Est a 14 cartes → comptes[1] = 14 ✗ (erreur : doublon non nettoyé)
//
// RETOUR : DiagnosticDonne regroupant tous ces champs pour la suite du pipeline
// ─────────────────────────────────────────────────────────────────────────────
private fun diagnostiquerDonne(cartesCodes: List<out List<String>>): DiagnosticDonne {
    // Filtrer les "?" pour ne travailler qu'avec les codes identifiés
    val identifiees = List(4) { i -> cartesCodes[i].filter { it != "?" && it.length >= 2 } }

    // Toutes les cartes identifiées parmi les 4 mains (comme un set pour recherche rapide)
    val presentes = identifiees.flatten().toSet()

    // Cartes du jeu de 52 absentes de toutes les mains = candidates pour les corrections
    val manquantes = JeuDeCartes.toutesLesCartes.map { it.code }.filter { it !in presentes }

    // Doublons intra-main : même code 2× dans la même main
    val doublonsIntra = (0..3).associate { i ->
        i to identifiees[i].groupBy { it }.filter { it.value.size > 1 }.keys.toList()
    }.filter { it.value.isNotEmpty() }

    // Doublons inter-mains : même code dans des mains différentes
    // On construit une map code → [indices des mains qui le contiennent]
    val occMap = mutableMapOf<String, MutableList<Int>>()
    for (i in 0..3) {
        identifiees[i].distinct()  // .distinct() : si RP est 2× dans Nord, on l'ajoute une seule fois
            .forEach { c -> occMap.getOrPut(c) { mutableListOf() }.add(i) }
    }
    val doublonsInter = occMap.filter { it.value.size > 1 }.mapValues { it.value.toList() }

    // Nombre de "?" par main et taille totale de chaque main
    val inconnus = (0..3).associate { i -> i to cartesCodes[i].count { it == "?" || it.length < 2 } }
    val comptes  = (0..3).map { cartesCodes[it].size }

    return DiagnosticDonne(manquantes, doublonsIntra, doublonsInter, inconnus, comptes)
}

// ─────────────────────────────────────────────────────────────────────────────
// calculerErreursDonne : liste TOUS les problèmes détectés, sans suggestion de correction.
//
// Utilisée pour :
//   • Le Logcat ([ROUGE]) → debug pendant les tests
//   • La section ATTENTE du BatchScreen (aperçu avant d'entrer en CORRECTION)
//
// Différence avec calculerSuggestionsDonne :
//   calculerErreursDonne = constat ("3C en double dans Nord ET Est")
//   calculerSuggestionsDonne = action  ("Remplacer 3♣ de Nord par 5♣")
//
// ── Les 5 types d'erreurs signalées ─────────────────────────────────────────
//
//   1. Compte ≠ 13 : la main n'a pas exactement 13 cartes
//      ex: "Nord : 14/13 cartes" → une carte en trop (doublon non nettoyé par gapFill)
//      ex: "Est : 11/13 cartes"  → 2 cartes manquantes (photo ratée)
//
//   2. Doublon intra : même carte 2× dans la même main
//      ex: "R♠ détecté 2× dans Nord"
//      Note : avec la version actuelle de gapFill, ce cas ne devrait plus arriver
//      pour les doublons de position (étape 1), mais peut survenir si le modèle
//      détecte la même carte à 2 positions éloignées (> 0.02).
//
//   3. Doublon inter : même carte dans 2 mains différentes
//      ex: "R♠ en double : Nord & Est"
//      C'est le cas le plus fréquent → le modèle a lu la même vraie carte
//      dans les deux photos (cartes proches sur la table, mauvais cadrage).
//
//   4. Cartes inconnues [?] : cases non identifiées dans une main
//      ex: "Nord : 2 carte(s) [?]"
//      Chaque "?" sera affiché en orange dans la grille.
//
//   5. Cartes manquantes des 52 : des cartes du jeu complet n'apparaissent nulle part
//      ex: "Manquante(s) des 52 : V♥, 8♦"
//      C'est souvent la conséquence d'un doublon (la carte qui devrait être là
//      à la place du doublon n'a pas été détectée).
//
// ⚠ Ces erreurs ne sont PAS affichées directement à l'opérateur (trop techniques).
//    Elles servent au Logcat et au comptage. L'opérateur voit les SUGGESTIONS.
// ─────────────────────────────────────────────────────────────────────────────
private fun calculerErreursDonne(
    diag: DiagnosticDonne,
    joueurs: List<String>,
    confidences: List<out Map<String, Float>>
): List<String> {
    val errors = mutableListOf<String>()

    // 26/08/2026 : confiance (%) affichée entre parenthèses à côté de chaque main, pour
    // pouvoir vérifier dans les logs laquelle a été jugée la plus/moins fiable (demande de
    // Marco). Vide si le modèle n'a pas fourni de confiance pour ce code à cette main.
    fun conf(i: Int, code: String) = confidences[i][code]?.let { " (${(it * 100).toInt()}%)" } ?: ""

    // Erreur 1 : compte ≠ 13
    for (i in 0..3) {
        if (diag.comptes[i] != 13)
            errors.add("${joueurs[i]} : ${diag.comptes[i]}/13 cartes")
    }

    // Erreur 2 : doublon intra-main (même carte 2× dans la même main)
    for ((i, codes) in diag.doublonsIntra)
        codes.forEach { c -> errors.add("${formatCodeCarte(c)} détecté 2× dans ${joueurs[i]}${conf(i, c)}") }

    // Erreur 3 : doublon inter-mains (même carte dans 2 mains différentes)
    for ((c, mains) in diag.doublonsInter)
        errors.add("${formatCodeCarte(c)} en double : ${mains.joinToString(" & ") { "${joueurs[it]}${conf(it, c)}" }}")

    // Erreur 4 : cases inconnues "?"
    for (i in 0..3) {
        val n = diag.inconnus[i] ?: 0
        if (n > 0) errors.add("${joueurs[i]} : $n carte(s) [?]")
    }

    // Erreur 5 : cartes absentes des 52
    if (diag.manquantes.isNotEmpty())
        errors.add("Manquante(s) des 52 : ${diag.manquantes.joinToString(", ") { formatCodeCarte(it) }}")

    return errors
}

// ─────────────────────────────────────────────────────────────────────────────
// calculerSuggestionsDonne : traduit le diagnostic en actions concrètes.
//
// PRIORITÉ des actions (ordre d'importance) :
//   1. Mains avec trop de "?" (>= SEUIL) → photo ratée, demander de recommencer
//   2. Doublons dans la même main          → supprimer (si >13) ou remplacer (si 13)
//   3. Même carte dans 2 mains différentes → corriger la main la moins confiante
//   4. "?" avec des candidates connues     → identifier la carte manquante
//   5. Compte incorrect sans explication   → reprendre la photo
//
// Pour les doublons INTER-mains, on choisit quelle main corriger :
//   → Si on a les confidences des 2 détections : on corrige la moins confiante
//     (le modèle était moins sûr de lui = plus susceptible d'être faux)
//   → Sinon : on corrige la main qui n'a pas 13 cartes (si une des deux en a 14)
//   → Par défaut : la première main dans la liste
//
// "candidats" = cartes absentes des 52 = celles qui pourraient remplacer l'erreur
//   On affiche au plus 3 candidats pour ne pas surcharger l'affichage.
// ─────────────────────────────────────────────────────────────────────────────
private const val SEUIL_MAUVAISE_PHOTO = 5  // >= 5 "?" dans une main = photo inutilisable

// 26/08/2026 : une suggestion de correction. [texte] est toujours affiché ; quand [candidats]
// n'est pas vide, [texte] s'arrête à "... par" et les candidats sont affichés en boutons
// cliquables juste après (appuyer dessus applique directement le remplacement) - [joueurIdx]
// et [ancienneCarte] servent à retrouver la carte à remplacer dans cartesCodes. Pour les
// suggestions sans remplacement direct (reprendre la photo, supprimer, identifier sans
// candidat connu), [candidats] reste vide et [texte] contient le message complet.
// 20/11/2026 : rendu accessible (plus "private") pour que PhotoBoxesViewer.kt puisse réafficher
// EXACTEMENT la même suggestion, dans la même présentation, sur la page photo d'une main
// (demande de Marco : "je préférerais que ce soit comme sur le résumé").
data class SuggestionAction(
    val texte: String,
    val joueurIdx: Int? = null,
    val ancienneCarte: String? = null,
    val candidats: List<String> = emptyList()
)

private fun calculerSuggestionsDonne(
    diag: DiagnosticDonne,
    joueurs: List<String>,
    confidences: List<out Map<String, Float>>
): List<SuggestionAction> {
    val actions = mutableListOf<SuggestionAction>()

    // ── 1. Photos inutilisables (trop de "?") ────────────────────────────────
    // Si une main a 5 "?" ou plus, on ne peut pas corriger à la main :
    // le modèle a raté plus de la moitié des cartes → reprendre la photo.
    // Les autres erreurs éventuelles dans cette main sont ignorées.
    val mauvaisesPhotos = (0..3).filter { (diag.inconnus[it] ?: 0) >= SEUIL_MAUVAISE_PHOTO }.toSet()
    for (i in mauvaisesPhotos) {
        val nbQ = diag.inconnus[i] ?: 0
        // 18/10/2026 : "vérifier rotation" retiré — c'est fait automatiquement maintenant (demande de Marco).
        actions.add(SuggestionAction("${joueurs[i]} : reprendre la photo ($nbQ ? ) 📷"))
    }
    // Si TOUTES les mains photographiées sont mauvaises, inutile d'aller plus loin
    if (mauvaisesPhotos.size == (0..3).count { diag.comptes[it] > 0 }) return actions

    // Cartes candidates pour les remplacements (codes bruts, absents des 52 cartes connues) -
    // affichées en mini-cartes cliquables dès qu'il y en a au moins une (voir AfficherSuggestion).
    // 18/10/2026 : toutes les cartes manquantes sont proposées (plus de limite à 3) — demande de
    // Marco, qui voulait voir l'ensemble des candidats possibles, pas seulement les 3 premiers.
    val candidatsRaw: List<String> = diag.manquantes

    // ── 2. Doublons intra-main (même carte 2× dans la même main) ─────────────
    // Ex: RP détecté 2× dans Nord.
    //   • Si Nord a 14 cartes : l'une des deux est fausse → supprimer
    //   • Si Nord a 13 cartes : le modèle a lu une vraie carte comme RP → remplacer
    for ((i, codes) in diag.doublonsIntra) {
        if (i in mauvaisesPhotos) continue
        codes.forEach { code ->
            if (diag.comptes[i] > 13)
                actions.add(SuggestionAction("${joueurs[i]} : supprimer un ${formatCodeCarte(code)}"))
            else
                actions.add(SuggestionAction(
                    texte         = joueurs[i],
                    joueurIdx     = i,
                    ancienneCarte = code,
                    candidats     = candidatsRaw
                ))
        }
    }

    // ── 3. Doublons inter-mains (même carte dans 2 mains différentes) ─────────
    // Ex: RP dans Nord ET Est. La vraie RP est dans l'une des deux, l'autre est fausse.
    // On choisit la main à corriger selon la confiance du modèle.
    for ((code, mains) in diag.doublonsInter) {
        val mainsValides = mains.filter { it !in mauvaisesPhotos }
        if (mainsValides.isEmpty()) continue
        val confs = mainsValides.mapNotNull { idx -> confidences[idx][code]?.let { idx to it } }
        val mainAFixer = when {
            // Si on a la confiance pour toutes les mains → corriger la moins confiante
            confs.size == mainsValides.size -> confs.minByOrNull { it.second }!!.first
            // Sinon → corriger celle qui a un mauvais compte (ex: 14 cartes)
            else -> mainsValides.firstOrNull { diag.comptes[it] != 13 } ?: mainsValides[0]
        }
        if (diag.comptes[mainAFixer] > 13)
            actions.add(SuggestionAction("${joueurs[mainAFixer]} : supprimer ${formatCodeCarte(code)}"))
        else
            actions.add(SuggestionAction(
                texte         = joueurs[mainAFixer],
                joueurIdx     = mainAFixer,
                ancienneCarte = code,
                candidats     = candidatsRaw
            ))
    }

    // ── 4. "?" avec candidates identifiables ──────────────────────────────────
    // Les "?" restants (peu nombreux) peuvent être identifiés si on sait
    // quelles cartes manquent du jeu complet.
    val mainsAvecQ = (0..3).filter { it !in mauvaisesPhotos && (diag.inconnus[it] ?: 0) > 0 }
    for (i in mainsAvecQ) {
        if (candidatsRaw.isNotEmpty())
            actions.add(SuggestionAction(
                texte         = joueurs[i],
                joueurIdx     = i,
                ancienneCarte = "?",
                candidats     = candidatsRaw
            ))
        else
            actions.add(SuggestionAction("${joueurs[i]} : identifier carte(s) inconnue(s)"))
    }

    // ── 5. Compte incorrect sans explication connue ───────────────────────────
    // Une main n'a pas 13 cartes, mais pas de doublon qui l'explique :
    // le modèle a sauté des cartes sans laisser de "?". Reprendre la photo.
    for (i in 0..3) {
        if (i in mauvaisesPhotos) continue
        val nb = diag.comptes[i]
        if (nb > 0 && nb != 13 && !diag.doublonsIntra.containsKey(i) &&
            diag.doublonsInter.none { it.value.contains(i) } && (diag.inconnus[i] ?: 0) == 0)
            actions.add(SuggestionAction("${joueurs[i]} : ${nb}/13 — vérifier la photo"))
    }

    // ── Tri : "reprendre la photo" d'abord (bloquant, à régler avant le reste), puis
    // Nord, Est, Sud, Ouest (ordre de joueurs) — demande de Marco du 18/10/2026.
    return actions.sortedWith(
        compareByDescending<SuggestionAction> { it.texte.contains("reprendre la photo") }
            .thenBy { s -> joueurs.indexOfFirst { s.texte == it || s.texte.startsWith("$it :") } }
    )
}

// 26/08/2026 : affiche une suggestion — texte seul, ou texte + boutons cliquables SUR LA MÊME
// LIGNE pour appliquer directement un candidat (remplace la carte dans cartesCodes sans
// repasser par le clavier) : nom du joueur, ancienne carte (style mini-carte : valeur au-dessus
// du symbole, comme dans la grille des mains), une flèche, puis TOUS les candidats possibles
// (mêmes mini-cartes, cliquables) dans une rangée qui défile horizontalement si besoin.
// 18/10/2026 : refonte demandée par Marco — plus de mot "remplacer" (gain de place), ancienne
// carte et candidats en mini-cartes (comme sur les mains) au lieu de texte inline, et affichage
// de toutes les cartes manquantes (plus de limite à 3, voir calculerSuggestionsDonne).
@Composable
fun AfficherSuggestion(s: SuggestionAction, fontSize: androidx.compose.ui.unit.TextUnit, cardWidthDp: Float = 30f, onCandidatClique: (String) -> Unit) {
    if (s.candidats.isNotEmpty() && s.joueurIdx != null && s.ancienneCarte != null) {
        val cardH = cardWidthDp * 1.5f
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(s.texte, color = Color.Black, fontSize = fontSize, fontWeight = FontWeight.Bold)
            MiniCarteSuggestion(s.ancienneCarte, cardWidthDp, cardH)
            Text("→", color = Color.Black, fontSize = fontSize, fontWeight = FontWeight.Bold)
            Row(
                modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                s.candidats.forEach { candidat ->
                    MiniCarteSuggestion(candidat, cardWidthDp, cardH, onClick = { onCandidatClique(candidat) })
                }
            }
        }
    } else {
        TextSuites(s.texte, color = Color.Black, fontSize = fontSize, fontWeight = FontWeight.Bold)
    }
}

// Mini-carte pour les suggestions : même style que les cartes des mains (CardSlotPhoto) — fond
// crème, coins arrondis côté gauche — en largeur identique aux cartes des mains et moins haute.
// 18/10/2026 : remplace l'ancien texte inline "10♦" et les gros boutons carrés gris (jugés trop
// larges) — demande de Marco.
@Composable
fun MiniCarteSuggestion(code: String, widthDp: Float, heightDp: Float, onClick: (() -> Unit)? = null) {
    val isHole = code == "?" || code.length < 2
    val cardShape = RoundedCornerShape(topStart = 5.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 5.dp)
    Box(
        modifier = Modifier
            .width(widthDp.dp).height(heightDp.dp)
            .clip(cardShape)
            .background(if (isHole) Color(0xFFE8E8E8) else Color(0xFFFFF9E6))
            .border(1.dp, Color(0xFFBBBBBB), cardShape)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        contentAlignment = Alignment.Center
    ) {
        if (isHole) {
            Text("?", color = Color.LightGray, fontWeight = FontWeight.ExtraBold, fontSize = (heightDp * 0.4f).coerceIn(12f, 18f).sp)
        } else {
            val valeur   = code.dropLast(1)
            val couleur  = code.last().toString()
            val symColor = when (couleur) { "C", "K" -> Color(0xFFB71C1C); else -> Color.Black }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(valeur, fontWeight = FontWeight.ExtraBold, fontSize = (heightDp * 0.34f).coerceIn(11f, 17f).sp, color = Color.Black)
                SuiteSymbol(couleur = couleur, color = symColor, sizeDp = (heightDp * 0.26f).coerceIn(9f, 15f))
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// calculerSuspectsDonne : détermine quelles cartes afficher en orange à l'écran.
//
// Une carte est "suspecte" (fond orange dans la grille) si :
//   • Elle est en doublon dans la même main (les 2 occurrences sont oranges)
//   • Elle est en doublon inter-mains ET est dans la main la moins confiante
//     (la main la plus confiante garde sa couleur normale car elle est probablement juste)
//   • C'est un "?" (carte non identifiée)
//
// RETOUR : liste de 4 ensembles d'indices (un par joueur)
//          ex: suspects[0] = {2, 7} → les cartes aux positions 2 et 7 de Nord sont oranges
// ─────────────────────────────────────────────────────────────────────────────
private fun calculerSuspectsDonne(
    diag: DiagnosticDonne,
    cartesCodes: List<out List<String>>,
    confidences: List<out Map<String, Float>>
): List<Set<Int>> {
    val suspects = List(4) { mutableSetOf<Int>() }
    // Doublons intra : les 2 occurrences sont toutes les deux oranges
    for ((i, codes) in diag.doublonsIntra)
        codes.forEach { code -> cartesCodes[i].forEachIndexed { idx, c -> if (c == code) suspects[i].add(idx) } }
    // Doublons inter : orange dans toutes les mains SAUF la plus confiante
    // (la plus confiante est probablement la bonne → elle garde sa couleur)
    for ((code, mains) in diag.doublonsInter) {
        val confs  = mains.mapNotNull { idx -> confidences[idx][code]?.let { idx to it } }
        val maxIdx = if (confs.size == mains.size) confs.maxByOrNull { it.second }?.first else null
        for (i in mains) if (i != maxIdx)
            cartesCodes[i].forEachIndexed { idx, c -> if (c == code) suspects[i].add(idx) }
    }
    // "?" : toujours orange (carte non identifiée)
    for (i in 0..3) cartesCodes[i].forEachIndexed { idx, c -> if (c == "?" || c.length < 2) suspects[i].add(idx) }
    return suspects.map { it.toSet() }
}


// ─────────────────────────────────────────────────────────────────────────────
// Entrée publique — mode batch (4 photos → analyse → correction)
// ─────────────────────────────────────────────────────────────────────────────
private enum class EtapeBatch { CAPTURE, ATTENTE, CORRECTION }

@Composable
fun AffichageMainsBatchScreen(
    numeroDonne: Int,
    demarrerDirectement: Boolean = false,
    initialModele: String = "YOLO11_NANO_V30",
    initialRotation90: Boolean = false,
    initialCartes: List<List<String>>? = null,
    onRetour: () -> Unit,
    onEnregistrer: (List<List<Carte>>) -> Unit
) {
    val context = LocalContext.current
    val scope   = rememberCoroutineScope()
    val joueurs = listOf("Nord", "Est", "Sud", "Ouest")

    var etape          by remember { mutableStateOf(if (initialCartes != null) EtapeBatch.CORRECTION else EtapeBatch.CAPTURE) }
    var modele         by remember { mutableStateOf(when (initialModele) {
        "YOLO11_SMALL_V30" -> ModelePhoto.YOLO11_SMALL_V30
        else -> ModelePhoto.YOLO11_NANO_V30
    }) }
    var modeleExpanded by remember { mutableStateOf(false) }
    var rotation90     by remember { mutableStateOf(initialRotation90) }
    var rotation90CW   by remember { mutableStateOf(false) }

    var joueurCourant     by remember { mutableStateOf(0) }
    var cameraOuverte     by remember { mutableStateOf(false) }
    var cameraAnnulee     by remember { mutableStateOf(false) }
    var triggerAutoCamera by remember { mutableStateOf(0) }
    val analyseTerminee = remember { if (initialCartes != null) mutableStateListOf(true, true, true, true) else mutableStateListOf(false, false, false, false) }

    val photoFiles   = remember { mutableStateListOf<File?>(null, null, null, null) }
    val cartesCodes  = remember { List(4) { i -> mutableStateListOf<String>().also { list -> initialCartes?.getOrNull(i)?.forEach { list.add(it) } } } }
    val confidences  = remember { List(4) { mutableStateMapOf<String, Float>() } }

    // 24/11/2026 (demande de Marco) : même visualiseur "photo + box détectées" que l'écran en
    // cours de tournoi (PhotoSaisieContent), porté ici pour pouvoir enchaîner des dizaines de
    // mains rapidement et retester la pression mémoire du bug du 23/11 (toutes cartes "?").
    val boxesParMain   = remember { mutableStateListOf<List<Yolo11Detector.CardBox>>(emptyList(), emptyList(), emptyList(), emptyList()) }
    val bitmapsParMain = remember { mutableStateListOf<Bitmap?>(null, null, null, null) }
    var joueurApercuBoxes by remember { mutableStateOf(-1) }

    // 28/11/2026 (demande de Marco) : détecteur ONNX mis en cache (comme PhotoSaisieContent) -
    // création de session mesurée à ~800-1000ms, inutile de la refaire à chaque main alors que
    // les 4 mains d'une même donne utilisent le même modèle.
    var yolo11SmallV30 by remember { mutableStateOf<Yolo11Detector?>(null) }
    var yolo11NanoV30  by remember { mutableStateOf<Yolo11Detector?>(null) }

    // État correction
    var joueurActif     by remember { mutableStateOf(0) }
    var selectedCardIdx by remember { mutableStateOf(-1) }
    var kbValue         by remember { mutableStateOf("") }
    var kbSuit          by remember { mutableStateOf("") }
    var alerteMsg        by remember { mutableStateOf<String?>(null) }
    var forceNewCode     by remember { mutableStateOf<String?>(null) }
    var forceAvert       by remember { mutableStateOf("") }
    var correctionAutoMsgs    by remember { mutableStateOf<List<String>>(emptyList()) }
    // 26/08/2026 : suivi par POSITION (main, index) et non plus par simple code — un Set<String>
    // de codes marquait "auto-corrigé" TOUTE occurrence future de ce code n'importe où dans la
    // donne, y compris un doublon sans rapport apparu plus tard dans une autre main (bug signalé
    // par Marco : la main la plus confiante d'un doublon inter-mains restait orange au lieu de
    // redevenir blanche, à cause de ce chevauchement).
    var autoCorrigesPositions by remember { mutableStateOf(emptySet<Pair<Int, Int>>()) }
    var avertissementsCapture by remember { mutableStateOf<List<String>>(emptyList()) }
    var captureManuelle       by remember { mutableStateOf(false) }

    var tempsDebut            by remember { mutableStateOf(0L) }
    var dureeMsAnalyse     by remember { mutableStateOf(0L) }

    val scrollState   = rememberScrollState()
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val cardHeightDp = (screenWidthDp / 13f).coerceAtLeast(22f) * 2.2f
    val density = LocalDensity.current

    // Correction par élimination : si N "?" = N cartes manquantes dans la même main → auto-identification
    fun autoCorrigerParElimination(): String? {
        val tousPresents = (0..3).flatMap { cartesCodes[it].filter { c -> c != "?" && c.length >= 2 } }.toSet()
        val manquantes = JeuDeCartes.toutesLesCartes.map { it.code }.filter { it !in tousPresents }
        val pointsInterro = (0..3).flatMap { idx ->
            cartesCodes[idx].mapIndexedNotNull { i, c -> if (c == "?" || c.length < 2) (idx to i) else null }
        }
        if (pointsInterro.isEmpty() || manquantes.size != pointsInterro.size) return null
        val mainsDistinctes = pointsInterro.map { it.first }.toSet()
        if (mainsDistinctes.size != 1) return null  // "?" dans plusieurs mains → ambigu
        val hIdx = mainsDistinctes.first()
        val list = cartesCodes[hIdx].toMutableList()
        val positionsRemplies = mutableListOf<Int>()
        var mIdx = 0
        for (i in list.indices) {
            if ((list[i] == "?" || list[i].length < 2) && mIdx < manquantes.size) {
                list[i] = manquantes[mIdx++]
                positionsRemplies.add(i)
            }
        }
        // Pas de tri — la carte reste à sa position physique sur la table
        cartesCodes[hIdx].clear()
        cartesCodes[hIdx].addAll(list)
        autoCorrigesPositions = autoCorrigesPositions + positionsRemplies.map { hIdx to it }
        return if (manquantes.size == 1)
            "✅ ${formatCodeCarte(manquantes[0])} auto-identifiée dans ${joueurs[hIdx]}"
        else
            "✅ ${manquantes.size} cartes auto-identifiées dans ${joueurs[hIdx]} : ${manquantes.joinToString(", ") { formatCodeCarte(it) }}"
    }

    // Suppression automatique d'un doublon inter-mains quand une main à 13 l'a déjà
    fun autoCorrigerDoublons(): List<String> {
        val msgs = mutableListOf<String>()
        val occMap = mutableMapOf<String, MutableList<Int>>()
        for (i in 0..3) cartesCodes[i].filter { it != "?" && it.length >= 2 }.forEach { c -> occMap.getOrPut(c) { mutableListOf() }.add(i) }
        for ((code, mains) in occMap.filter { it.value.size > 1 }) {
            val mainsD = mains.distinct()
            val mains13   = mainsD.filter { cartesCodes[it].size == 13 }
            val mainsPlus = mainsD.filter { cartesCodes[it].size != 13 }
            if (mains13.size == 1 && mainsPlus.isNotEmpty()) {
                for (idx in mainsPlus) {
                    val list = cartesCodes[idx].toMutableList()
                    val pos = list.indexOfFirst { it == code }
                    if (pos >= 0) { list.removeAt(pos); cartesCodes[idx].clear(); cartesCodes[idx].addAll(list) }
                }
                val from = mainsPlus.joinToString(" et ") { joueurs[it] }
                msgs.add("✅ ${formatCodeCarte(code)} supprimé de $from (déjà dans ${joueurs[mains13[0]]})")
            }
        }
        return msgs
    }

    // Erreur unique : exactement 1 code en doublon inter-mains (2 mains à 13) + 1 carte manquante
    // → remplacer l'occurrence la moins confiante par la carte manquante (fond orange)
    // Retourne le message ET la position finale pour que l'appelant puisse focaliser le slot.
    fun autoCorrigerErreurUnique(): Pair<String, Pair<Int,Int>>? {
        val tousPresents = (0..3).flatMap { cartesCodes[it].filter { c -> c != "?" && c.length >= 2 } }
        val manquantes = JeuDeCartes.toutesLesCartes.map { it.code }.filter { it !in tousPresents.toSet() }
        if (manquantes.size != 1) return null
        val manquante = manquantes[0]
        val occMap = mutableMapOf<String, MutableList<Int>>()
        for (i in 0..3) cartesCodes[i].filter { it != "?" && it.length >= 2 }.forEach { c -> occMap.getOrPut(c) { mutableListOf() }.add(i) }
        val doublonEntry = occMap.entries.firstOrNull { e ->
            e.value.distinct().size == 2 && e.value.distinct().all { idx -> cartesCodes[idx].size == 13 }
        } ?: return null
        if (occMap.values.count { it.distinct().size > 1 } != 1) return null
        val (codeDoublon, mains) = doublonEntry
        val mainsD = mains.distinct()
        val confA = confidences[mainsD[0]][codeDoublon] ?: 0f
        val confB = confidences[mainsD[1]][codeDoublon] ?: 0f
        val mainsCorrige = if (confA <= confB) mainsD[0] else mainsD[1]
        val list = cartesCodes[mainsCorrige].toMutableList()
        val pos = list.indexOfFirst { it == codeDoublon }
        if (pos < 0) return null
        list[pos] = manquante
        // Pas de tri — la carte remplacée reste à sa position physique sur la table
        cartesCodes[mainsCorrige].clear()
        cartesCodes[mainsCorrige].addAll(list)
        autoCorrigesPositions = autoCorrigesPositions + (mainsCorrige to pos)
        return "✅ ${formatCodeCarte(codeDoublon)} → ${formatCodeCarte(manquante)} dans ${joueurs[mainsCorrige]} (erreur unique)" to (mainsCorrige to pos)
    }

    // Passage automatique en CORRECTION quand toutes les analyses sont terminées
    LaunchedEffect(analyseTerminee[0], analyseTerminee[1], analyseTerminee[2], analyseTerminee[3]) {
        if (etape == EtapeBatch.ATTENTE && analyseTerminee.all { it }) {
            val msgs = mutableListOf<String>()
            autoCorrigerParElimination()?.let { msgs.add(it) }
            msgs.addAll(autoCorrigerDoublons())
            autoCorrigerErreurUnique()?.let { (msg, _) -> msgs.add(msg) }
            correctionAutoMsgs = msgs
            if (tempsDebut > 0L) dureeMsAnalyse = System.currentTimeMillis() - tempsDebut
            // Logcat partiel — cartes + corrections auto (erreurs/suggestions loggées dans CORRECTION)
            val tag = "BridgeCorrection"
            Log.d(tag, "=== CORRECTION donne $numeroDonne ===")
            if (msgs.isEmpty()) Log.d(tag, "[BLEU] Aucune correction auto")
            else msgs.forEach { m -> Log.d(tag, "[BLEU] $m") }
            joueurs.forEachIndexed { i, nom ->
                val conf = cartesCodes[i].filter { c -> c != "?" && c.length >= 2 }.mapNotNull { c -> confidences[i][c] }
                val minPct = conf.minOrNull()?.let { c -> "${(c * 100).toInt()}%" } ?: "n/a"
                Log.d(tag, "  $nom (${cartesCodes[i].size}/13 — min $minPct): ${cartesCodes[i].joinToString()}")
            }
            val tousPresentsLog = (0..3).flatMap { cartesCodes[it].filter { c -> c != "?" && c.length >= 2 } }.toSet()
            val manquantesLog = JeuDeCartes.toutesLesCartes.map { it.code }.filter { it !in tousPresentsLog }
            if (manquantesLog.isNotEmpty()) Log.d(tag, "  Manquantes des 52 : ${manquantesLog.joinToString()}")
            else Log.d(tag, "  52 cartes : aucune manquante")
            etape = EtapeBatch.CORRECTION
        }
    }

    // 04/09/2026 : reprise d'une seule photo DEPUIS l'écran CORRECTION (pas la 1ère analyse
    // des 4 mains) - la chaîne "dernière erreur évidente" (autoCorrigerErreurUnique) ne se
    // relançait alors pas : seules la correction manuelle au clavier et le clic sur une
    // suggestion la relançaient (cf. appliquerCode/appliquerCandidat plus haut, corrigé le
    // 26/08 pour un bug identique). Signalé par Marco (4♠ dupliqué Nord/Sud, 4♣ manquant,
    // resté non corrigé après une reprise de photo).
    LaunchedEffect(analyseTerminee[0], analyseTerminee[1], analyseTerminee[2], analyseTerminee[3]) {
        if (etape == EtapeBatch.CORRECTION && analyseTerminee.all { it }) {
            autoCorrigerParElimination()?.let { correctionAutoMsgs = correctionAutoMsgs + it }
            autoCorrigerErreurUnique()?.let { (msg, _) -> correctionAutoMsgs = correctionAutoMsgs + msg }
        }
    }

    // Avertissements doublons inter-mains dès la 2ème analyse terminée (CAPTURE / ATTENTE)
    LaunchedEffect(analyseTerminee[0], analyseTerminee[1], analyseTerminee[2], analyseTerminee[3]) {
        val analysed = (0..3).filter { analyseTerminee[it] }
        if (analysed.size < 2) { avertissementsCapture = emptyList(); return@LaunchedEffect }
        val occMap = mutableMapOf<String, MutableList<Int>>()
        analysed.forEach { i ->
            cartesCodes[i].filter { it != "?" && it.length >= 2 }.distinct()
                .forEach { c -> occMap.getOrPut(c) { mutableListOf() }.add(i) }
        }
        avertissementsCapture = occMap.filter { it.value.size > 1 }.map { (code, mains) ->
            "${formatCodeCarte(code)} : ${mains.joinToString(" & ") { joueurs[it] }}"
        }
    }

    LaunchedEffect(selectedCardIdx) {
        if (selectedCardIdx >= 0) {
            val h = with(density) { (cardHeightDp + 30f).dp.roundToPx() }
            scrollState.animateScrollTo(joueurActif * h)
        }
    }
    LaunchedEffect(joueurActif) {
        val h = with(density) { (cardHeightDp + 30f).dp.roundToPx() }
        scrollState.animateScrollTo(joueurActif * h)
    }

    fun mainComplete(idx: Int) = cartesCodes[idx].size == 13 && cartesCodes[idx].none { it == "?" || it.length < 2 }
    val toutesCompletes = (0..3).all { mainComplete(it) }

    fun appliquerCode(code: String) {
        val list = cartesCodes[joueurActif].toMutableList()
        if (selectedCardIdx < list.size) {
            list[selectedCardIdx] = code
            cartesCodes[joueurActif].clear()
            cartesCodes[joueurActif].addAll(list)
            autoCorrigesPositions = autoCorrigesPositions - (joueurActif to selectedCardIdx)
        }
        autoCorrigerParElimination()?.let { correctionAutoMsgs = correctionAutoMsgs + it }
        autoCorrigerErreurUnique()?.let { (msg, _) -> correctionAutoMsgs = correctionAutoMsgs + msg }
    }

    // 26/08/2026 : applique un candidat cliqué depuis une suggestion (AfficherSuggestion),
    // puis enchaîne sur la même chaîne d'auto-correction que le clavier (appliquerCode
    // ci-dessus) - sans ça, la dernière correction évidente (1 doublon + 1 carte manquante
    // restants) ne se faisait pas automatiquement après avoir cliqué 3 boutons de suite
    // (signalé par Marco).
    fun appliquerCandidat(joueurIdx: Int, ancienneCarte: String, candidat: String) {
        val liste = cartesCodes[joueurIdx]
        val idx = liste.indexOf(ancienneCarte)
        if (idx >= 0) {
            liste[idx] = candidat
            autoCorrigesPositions = autoCorrigesPositions - (joueurIdx to idx)
        }
        autoCorrigerParElimination()?.let { correctionAutoMsgs = correctionAutoMsgs + it }
        autoCorrigerErreurUnique()?.let { (msg, _) -> correctionAutoMsgs = correctionAutoMsgs + msg }
    }

    // showDialog=false sur les boutons valeur : avertissement inline seulement,
    // pas de dialog bloquant (l'opérateur peut encore changer la couleur librement).
    // showDialog=true sur les boutons couleur et Valider : dialog de confirmation.
    fun updateCard(showDialog: Boolean = true) {
        if (selectedCardIdx < 0 || kbValue.isEmpty() || kbSuit.isEmpty()) return
        val code = kbValue + kbSuit
        val list = cartesCodes[joueurActif].toMutableList()
        if (list.filterIndexed { i, c -> i != selectedCardIdx && c == code }.isNotEmpty()) { alerteMsg = "${formatCodeCarte(code)} déjà dans cette main !"; return }
        val autreIdx = (0..3).filter { it != joueurActif }.firstOrNull { code in cartesCodes[it].filter { c -> c != "?" && c.length >= 2 } }
        if (autreIdx != null) {
            if (showDialog) { forceNewCode = code; forceAvert = "${formatCodeCarte(code)} est déjà dans la main ${joueurs[autreIdx]}."; return }
            else { alerteMsg = "${formatCodeCarte(code)} déjà dans ${joueurs[autreIdx]} — changez la couleur"; return }
        }
        appliquerCode(code)
    }

    fun diagnostiquer() = diagnostiquerDonne(cartesCodes)

    fun calculerErreurs(diag: DiagnosticDonne)     = calculerErreursDonne(diag, joueurs, confidences)

    fun calculerSuggestions(diag: DiagnosticDonne) = calculerSuggestionsDonne(diag, joueurs, confidences)
    fun calculerSuspects(diag: DiagnosticDonne)    = calculerSuspectsDonne(diag, cartesCodes, confidences)

    // Lance l'analyse d'un joueur en arrière-plan (détecteur créé + fermé dans la coroutine)
    // 28/11/2026 (demande de Marco) : chronos détaillés par phase (tag "BridgeChrono") + fusion
    // des 2 appels redondants par photo (detectBoxes+detect() en local, 2 requêtes réseau
    // identiques pour Roboflow) qui faisaient tourner le modèle/l'API 2 fois pour le même
    // résultat (une fois pour le visualiseur "👁 Box", une fois pour les codes).
    fun lancerAnalyse(idx: Int) {
        scope.launch {
            val file = photoFiles[idx]
            var bmpPourVisualiseur: Bitmap? = null
            var boxesPourVisualiseur: List<Yolo11Detector.CardBox> = emptyList()
            val tDebut = System.currentTimeMillis()
            val (codes, conf) = if (file != null) withContext(Dispatchers.IO) {
                // 04/12/2026 (demande de Marco) : calibration de la rotation caméra par
                // installation - voir commentaire de loadBitmapExif(). Isolé ici en fonction
                // locale pour pouvoir tenter 2 rotations différentes lors du 1er réglage.
                fun detecterAvecRotation(rotationDegrees: Int): Pair<List<String>, Map<String, Float>> {
                    val bmp = loadBitmapExif(file, rotationDegrees) ?: return List(13) { "?" } to emptyMap()
                    val tPhoto = System.currentTimeMillis()
                    Log.d("BridgeChrono", "Main $idx [$modele] chargement photo (${bmp.width}x${bmp.height}, rotation=$rotationDegrees°) : ${tPhoto - tDebut}ms")
                    bmpPourVisualiseur = bmp
                    val resultat = when (modele) {
                        ModelePhoto.YOLO11_SMALL_V30 -> {
                            // 05/12/2026 (demande de Marco) : modèle de test YOLOv11 SMALL entraîné sur
                            // le même dataset v30 que MEDIUM_V30 - voir MODEL_FILE_SMALL_V30. Objectif :
                            // comparer vitesse/précision face au Medium v30 (actuel par défaut).
                            val tAvantDet = System.currentTimeMillis()
                            val det = yolo11SmallV30 ?: try {
                                Yolo11Detector(context, Yolo11Detector.MODEL_FILE_SMALL_V30, inputHeight = 480).also { yolo11SmallV30 = it }
                            } catch (_: Exception) { null }
                            val tApresCreation = System.currentTimeMillis()
                            Log.d("BridgeChrono", "Main $idx [YOLO11_SMALL_V30] récupération détecteur (création si 1ère main) : ${tApresCreation - tAvantDet}ms")
                            if (det == null) List(13) { "?" } to emptyMap()
                            else {
                                val boxes = try { det.detectBoxes(bmp) } catch (_: Exception) { emptyList() }
                                val tApresInference = System.currentTimeMillis()
                                Log.d("BridgeChrono", "Main $idx [YOLO11_SMALL_V30] inférence (detectBoxes, 1 seul passage) : ${tApresInference - tApresCreation}ms")
                                boxesPourVisualiseur = boxes
                                analyserDetectionsLocales(boxes.map { Triple(it.code, it.cx, it.confidence) })
                            }
                        }
                        ModelePhoto.YOLO11_NANO_V30 -> {
                            // 05/12/2026 (demande de Marco) : modèle de test YOLOv11 NANO entraîné sur
                            // le même dataset v30 que MEDIUM_V30/SMALL_V30 - voir MODEL_FILE_NANO_V30.
                            val tAvantDet = System.currentTimeMillis()
                            val det = yolo11NanoV30 ?: try {
                                Yolo11Detector(context, Yolo11Detector.MODEL_FILE_NANO_V30, inputHeight = 480).also { yolo11NanoV30 = it }
                            } catch (_: Exception) { null }
                            val tApresCreation = System.currentTimeMillis()
                            Log.d("BridgeChrono", "Main $idx [YOLO11_NANO_V30] récupération détecteur (création si 1ère main) : ${tApresCreation - tAvantDet}ms")
                            if (det == null) List(13) { "?" } to emptyMap()
                            else {
                                val boxes = try { det.detectBoxes(bmp) } catch (_: Exception) { emptyList() }
                                val tApresInference = System.currentTimeMillis()
                                Log.d("BridgeChrono", "Main $idx [YOLO11_NANO_V30] inférence (detectBoxes, 1 seul passage) : ${tApresInference - tApresCreation}ms")
                                boxesPourVisualiseur = boxes
                                analyserDetectionsLocales(boxes.map { Triple(it.code, it.cx, it.confidence) })
                            }
                        }
                    }
                    Log.d("BridgeChrono", "Main $idx [$modele] analyse complète (hors chargement photo) : ${System.currentTimeMillis() - tPhoto}ms")
                    return resultat
                }

                val rotationCalibree = rotationCalibreeOuNull(context)
                if (rotationCalibree != null) {
                    detecterAvecRotation(rotationCalibree)
                } else {
                    val rotationDepart = rotationInitialeDepuisExif(file)
                    val (codes1, conf1) = detecterAvecRotation(rotationDepart)
                    if (!rotationCalibrationEstMauvaise(codes1)) {
                        enregistrerRotationCalibree(context, rotationDepart)
                        codes1 to conf1
                    } else {
                        val rotationAlternative = if (rotationDepart == 0) 90 else 0
                        val (codes2, conf2) = detecterAvecRotation(rotationAlternative)
                        if (!rotationCalibrationEstMauvaise(codes2)) {
                            enregistrerRotationCalibree(context, rotationAlternative)
                            codes2 to conf2
                        } else {
                            alerteMsg = "Impossible de régler automatiquement l'orientation de la caméra sur cet appareil (2 essais, aucun satisfaisant). Reprends une photo bien éclairée, cartes bien à plat."
                            codes2 to conf2
                        }
                    }
                }
            } else List(13) { "?" } to emptyMap()
            cartesCodes[idx].clear(); cartesCodes[idx].addAll(codes)
            confidences[idx].clear(); confidences[idx].putAll(conf)
            boxesParMain[idx] = boxesPourVisualiseur
            bitmapsParMain[idx] = bmpPourVisualiseur
            analyseTerminee[idx] = true
            Log.d("BridgeChrono", "Main $idx [$modele] TOTAL : ${System.currentTimeMillis() - tDebut}ms")
        }
    }

    // Caméra
    var capturedPhotoFile by remember { mutableStateOf<File?>(null) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            capturedPhotoFile = File.createTempFile("bridge_batch_", ".jpg", context.cacheDir)
            cameraOuverte = true
        }
    }
    fun lancerCamera() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) { permLauncher.launch(Manifest.permission.CAMERA); return }
        capturedPhotoFile = File.createTempFile("bridge_batch_", ".jpg", context.cacheDir)
        cameraOuverte = true
    }

    // 01/12/2026 : même correctif que PhotoSaisieContent (bug Huawei WRITE_EXTERNAL_STORAGE).
    val permissionStockageLauncherBatch = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionStockageLauncherBatch.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    fun reprendreCapture() {
        for (i in 0..3) { analyseTerminee[i] = false; cartesCodes[i].clear(); confidences[i].clear(); photoFiles[i] = null }
        joueurCourant = 0; cameraAnnulee = false; correctionAutoMsgs = emptyList(); autoCorrigesPositions = emptySet(); avertissementsCapture = emptyList()
        tempsDebut = 0L; dureeMsAnalyse = 0L
        selectedCardIdx = -1; kbValue = ""; kbSuit = ""
        etape = EtapeBatch.CAPTURE
        lancerCamera()
    }

    // Enchaînement automatique : quand un joueur est photographié, ouvre la caméra pour le suivant
    LaunchedEffect(triggerAutoCamera) { if (triggerAutoCamera > 0) lancerCamera() }
    // Lancement immédiat si on vient du bouton "Saisir" (pas si cartes déjà chargées)
    LaunchedEffect(Unit) { if (initialCartes == null && demarrerDirectement) lancerCamera() }

    // Alertes
    if (alerteMsg != null) AlertDialog(onDismissRequest = { alerteMsg = null }, title = { Text("Erreur") }, text = { Text(alerteMsg!!) }, confirmButton = { TextButton(onClick = { alerteMsg = null }) { Text("OK") } })
    if (forceNewCode != null) AlertDialog(
        onDismissRequest = { forceNewCode = null },
        title = { Text("⚠ Doublon inter-mains") },
        text  = { Text("$forceAvert\n\nForcer quand même ?") },
        confirmButton = { TextButton(onClick = { val c = forceNewCode!!; forceNewCode = null; appliquerCode(c) }) { Text("Forcer", color = Color(0xFFE65100)) } },
        dismissButton = { TextButton(onClick = { forceNewCode = null }) { Text("Annuler") } }
    )

    val valRow1 = listOf("A","R","D","V","10"); val valRow2 = listOf("9","8","7","6","5","4","3","2")
    val suits   = listOf("P" to "♠", "C" to "♥", "K" to "♦", "T" to "♣")

    Box(Modifier.fillMaxSize()) {
    EcranPleinScaffold {
        Scaffold(
            modifier  = Modifier.fillMaxSize(),
            bottomBar = {
                when (etape) {

                    // ── Barre CAPTURE ──────────────────────────────────────────
                    EtapeBatch.CAPTURE -> Row(Modifier.fillMaxWidth().background(Color(0xFF1B5E20)).padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        BoutonRetour(onClick = onRetour, modifier = Modifier.padding(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            // Bouton photo : caméra fermée ET (mode manuel OU photo annulée)
                            if (!cameraOuverte && (!demarrerDirectement || cameraAnnulee)) {
                                Button(
                                    onClick = { cameraAnnulee = false; lancerCamera() },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1565C0))
                                ) {
                                    Text(
                                        "📷 ${if (cameraAnnulee) "Retenter" else "Photographier"} ${joueurs[joueurCourant]}",
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    // ── Barre ATTENTE ──────────────────────────────────────────
                    EtapeBatch.ATTENTE -> Box(Modifier.fillMaxWidth().background(Color(0xFF1B5E20)).padding(12.dp), contentAlignment = Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            CircularProgressIndicator(color = Color.White, modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Analyse ${analyseTerminee.count { it }} / 4 terminée(s)…", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    // ── Barre CORRECTION ───────────────────────────────────────
                    // 18/10/2026 : la liste des suggestions + le bouton "Enregistrer" sont passés
                    // dans le contenu principal (juste après la dernière main) pour être collés aux
                    // mains au lieu d'être plaqués en bas de l'écran avec un grand vide entre les
                    // deux - demande de Marco. Il ne reste ici que le clavier (visible seulement
                    // quand une carte est sélectionnée).
                    EtapeBatch.CORRECTION -> if (selectedCardIdx >= 0) {
                            Column(Modifier.fillMaxWidth().background(Color(0xFF2E7D32)).padding(horizontal = 6.dp, vertical = 4.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    valRow1.forEach { v -> Button(onClick = { kbValue = v }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = if (kbValue == v) Color(0xFFFFD54F) else Color(0xFF37474F)), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 5.dp)) { Text(v, color = if (kbValue == v) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) } }
                                }
                                Spacer(Modifier.height(3.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    valRow2.forEach { v -> Button(onClick = { kbValue = v }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = if (kbValue == v) Color(0xFFFFD54F) else Color(0xFF37474F)), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 5.dp)) { Text(v, color = if (kbValue == v) Color.Black else Color.White, fontSize = 13.sp) } }
                                }
                                Spacer(Modifier.height(3.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    suits.forEach { (code, _) ->
                                        val symColor = when (code) { "C", "K" -> Color.Red; "T" -> Color.Black; else -> Color.Black }
                                        Button(onClick = { kbSuit = code; updateCard() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = if (kbSuit == code) Color(0xFFFFD54F) else Color.White), contentPadding = PaddingValues(horizontal = 2.dp, vertical = 5.dp)) {
                                            SuiteSymbol(couleur = code, color = symColor, sizeDp = 22f)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Button(onClick = {
                                        val candidate = if (kbValue.isNotEmpty() && kbSuit.isNotEmpty()) kbValue + kbSuit else null
                                        val current = cartesCodes[joueurActif].getOrNull(selectedCardIdx)
                                        if (candidate != null && candidate != current) updateCard()
                                        if (forceNewCode == null) {
                                            val cur = cartesCodes[joueurActif].getOrNull(selectedCardIdx)
                                            if (cur == null || cur == "?" || cur.length < 2) alerteMsg = "Saisissez une valeur ET une couleur."
                                            else { selectedCardIdx = -1; kbValue = ""; kbSuit = "" }
                                        }
                                    }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B5E20))) { Text("Valider", fontWeight = FontWeight.Bold) }
                                    if (cartesCodes[joueurActif].size >= 13) Button(
                                        onClick = {
                                            val l = cartesCodes[joueurActif].toMutableList()
                                            if (l.size > 13) l.removeAt(selectedCardIdx) else l[selectedCardIdx] = "?"
                                            cartesCodes[joueurActif].clear(); cartesCodes[joueurActif].addAll(l)
                                            selectedCardIdx = -1; kbValue = ""; kbSuit = ""
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB71C1C))
                                    ) { Text(if (cartesCodes[joueurActif].size > 13) "Supprimer" else "→ ?", color = Color.White, fontWeight = FontWeight.Bold) }
                                }
                            }
                        }
                }
            }
        ) { innerPadding ->
            Column(Modifier.padding(innerPadding).fillMaxSize().background(Color(0xFF0B6623)).padding(horizontal = 8.dp, vertical = 4.dp)) {
                if (BuildConfig.DEBUG) Text("[ Saisie photo donne (batch) ]", color = Color(0xFFFFEB3B), fontWeight = FontWeight.Bold, fontSize = 11.sp)

                // Ligne 1 : Modèle + Retour (pendant la correction) + chrono + N° donne
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Modèle :", color = Color.White, fontSize = 12.sp, modifier = Modifier.padding(end = 6.dp))
                    Box {
                        OutlinedButton(onClick = { modeleExpanded = true }, colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White), border = BorderStroke(1.dp, Color.White), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text(when (modele) {
                                ModelePhoto.YOLO11_SMALL_V30 -> "YOLOv11s v30 🧪⚡"
                                else -> "YOLOv11n v30 ⚡"
                            }, fontSize = 12.sp)
                        }
                        DropdownMenu(expanded = modeleExpanded, onDismissRequest = { modeleExpanded = false }) {
                            DropdownMenuItem(text = { Text("YOLOv11n v30 ⚡ (par défaut)") }, onClick = { modele = ModelePhoto.YOLO11_NANO_V30; modeleExpanded = false })
                            DropdownMenuItem(text = { Text("YOLOv11s v30 🧪⚡ (test vitesse)") }, onClick = { modele = ModelePhoto.YOLO11_SMALL_V30; modeleExpanded = false })
                        }
                    }
                    // 18/10/2026 : Retour affiché ici (après Modèle) pendant la correction — il
                    // prenait de la place sur la zone des corrections en bas. Rond rouge comme
                    // avant, demande de Marco.
                    if (etape == EtapeBatch.CORRECTION) {
                        BoutonRetour(onClick = onRetour, modifier = Modifier.padding(start = 10.dp), size = 34.dp)
                    }
                    Spacer(Modifier.weight(1f))
                    if (dureeMsAnalyse > 0L) {
                        val s = dureeMsAnalyse / 1000
                        val d = (dureeMsAnalyse % 1000) / 100
                        Text("⏱ ${s}.${d}s", color = Color(0xFFFFD54F), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("Donne N° $numeroDonne", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                }

                // Ligne 2 : 4 joueurs — clic = photo rotation 90°
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    joueurs.forEachIndexed { idx, nom ->
                        val estJoueurCourant = joueurCourant == idx
                        val estActif    = joueurActif == idx
                        val estAnalyse  = analyseTerminee[idx]
                        val estComplet  = mainComplete(idx)
                        val photoOk     = photoFiles[idx] != null
                        val isYellow    = (etape == EtapeBatch.CORRECTION && estActif) || (etape == EtapeBatch.CAPTURE && estJoueurCourant)
                        Button(
                            onClick = {
                                // 28/11/2026 (demande de Marco) : pendant la capture initiale, cliquer
                                // sur N'IMPORTE LEQUEL des 4 boutons démarre la même rafale qu'avant
                                // (enchaînement auto photo→photo), juste à partir de ce joueur - utile
                                // si un joueur en particulier n'a pas encore étalé ses cartes (ex.
                                // commencer par Est si Nord n'est pas prêt). Pendant la correction,
                                // ce bouton reprend une seule main ponctuellement (comportement
                                // inchangé, pas de rafale).
                                captureManuelle = etape != EtapeBatch.CAPTURE
                                joueurCourant = idx; joueurActif = idx
                                selectedCardIdx = -1; kbValue = ""; kbSuit = ""
                                // 05/12/2026 (demande de Marco) : invalider cette main TOUT DE SUITE
                                // (avant même que la nouvelle photo soit prise) si on reprend une main
                                // déjà analysée - sinon "Enregistrer la donne" restait affiché avec les
                                // anciennes cartes pendant toute la prise/analyse de la nouvelle photo.
                                if (captureManuelle) { analyseTerminee[idx] = false; cartesCodes[idx].clear(); confidences[idx].clear() }
                                lancerCamera()
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = when {
                                isYellow                  -> Color(0xFFFFD54F)
                                !estAnalyse && photoOk    -> Color(0xFF37474F)
                                estComplet                -> Color(0xFF2E7D32)
                                estAnalyse && !estComplet -> Color(0xFFB71C1C)
                                else                      -> Color(0xFF263238)
                            }),
                            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 3.dp)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(nom, fontSize = 11.sp,
                                        fontWeight = if (isYellow) FontWeight.ExtraBold else FontWeight.Normal,
                                        color = if (isYellow) Color.Black else Color.White)
                                    Spacer(Modifier.width(3.dp))
                                    Text("📷", fontSize = 10.sp)
                                }
                                Text(
                                    when {
                                        !estAnalyse && photoOk -> "⏳"
                                        estAnalyse -> "${cartesCodes[idx].count { it != "?" && it.length >= 2 }}/13"
                                        else -> "0/13"
                                    },
                                    fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    color = if (isYellow) Color.Black else Color.White
                                )
                            }
                        }
                    }
                }

                // 24/11/2026 (demande de Marco) : rangée "👁 Box" comme sur l'écran en cours de
                // tournoi - revoir la photo + les box détectées par main, une fois analysées.
                if (etape == EtapeBatch.CORRECTION && boxesParMain.any { it.isNotEmpty() }) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        joueurs.forEachIndexed { idx, _ ->
                            Button(
                                onClick = { joueurApercuBoxes = idx },
                                enabled = boxesParMain[idx].isNotEmpty() && bitmapsParMain[idx] != null,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF455A64)),
                                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 3.dp)
                            ) { Text("👁 Box", fontSize = 11.sp) }
                        }
                    }
                }

                when (etape) {

                    // ── CAPTURE ────────────────────────────────────────────────
                    EtapeBatch.CAPTURE -> {
                        Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            when {
                                cameraAnnulee -> Text("⚠️ Photo annulée — cliquez sur un joueur pour retenter", color = Color(0xFFFF8A65), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                cameraOuverte -> Text("📷 Appareil photo ouvert…", color = Color(0xFFFFD54F), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                else          -> Text("Cliquez sur un joueur pour photographier sa main.", color = Color(0xFFB3E5FC), fontSize = 13.sp)
                            }
                            if (avertissementsCapture.isNotEmpty()) {
                                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF8D4040))) {
                                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text("⚠️ Doublons entre mains :", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        avertissementsCapture.forEach { msg -> TextSuites("• $msg", color = Color.White, fontSize = 14.sp) }
                                    }
                                }
                            }
                        }
                    }

                    // ── ATTENTE ────────────────────────────────────────────────
                    EtapeBatch.ATTENTE -> {
                        val toutesAnalysees = analyseTerminee.all { it }
                        val diagPreview     = if (toutesAnalysees) diagnostiquer() else null
                        val actionsAttentePreview = if (diagPreview != null) calculerSuggestions(diagPreview) else emptyList()
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Spacer(Modifier.height(16.dp))
                            when {
                                !toutesAnalysees              -> Text("Analyse en cours…", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                actionsAttentePreview.isEmpty() -> Text("✅ Prêt à enregistrer", color = Color(0xFF80CBC4), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                else                          -> Text("⚠️ ${actionsAttentePreview.size} correction(s) à faire", color = Color(0xFFFFD54F), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                            joueurs.forEachIndexed { idx, nom ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    if (analyseTerminee[idx]) Text("✅", fontSize = 20.sp)
                                    else CircularProgressIndicator(color = Color.White, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                    Text(nom, color = Color.White, fontSize = 16.sp)
                                }
                            }
                            if (toutesAnalysees) {
                                if (actionsAttentePreview.isNotEmpty()) {
                                    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
                                        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            actionsAttentePreview.forEach { s ->
                                                AfficherSuggestion(s, 17.sp) { candidat ->
                                                    if (s.joueurIdx != null && s.ancienneCarte != null) appliquerCandidat(s.joueurIdx, s.ancienneCarte, candidat)
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF2E7D32))) {
                                        Text("✅ Donne prête", color = Color.White, fontWeight = FontWeight.Medium, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
                                    }
                                }
                            } else if (avertissementsCapture.isNotEmpty()) {
                                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF8D4040))) {
                                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text("⚠️ Doublons entre mains :", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        avertissementsCapture.forEach { TextSuites("• $it", color = Color.White, fontSize = 14.sp) }
                                    }
                                }
                            }
                        }
                    }

                    // ── CORRECTION ─────────────────────────────────────────────
                    EtapeBatch.CORRECTION -> {
                        val diag       = diagnostiquer()
                        val suspects   = calculerSuspects(diag)
                        val erreurs    = calculerErreurs(diag)
                        val logActions = calculerSuggestions(diag)
                        // 26/08/2026 : "erreursDoublon"/"isErreur" supprimé - marquait TOUTES les
                        // occurrences d'un doublon en orange sans tenir compte de la confiance,
                        // court-circuitant l'exclusion (voir calculerSuspectsDonne) qui garde la
                        // main la plus confiante blanche. "suspects"/"isSuspect" ci-dessus fait déjà
                        // tout correctement (intra ET inter-mains) - bug signalé par Marco : les 2
                        // mains d'un doublon inter-mains restaient orange au lieu d'une seule.
                        if (erreurs.isEmpty()) Log.d("BridgeCorrection", "[ROUGE] Aucune erreur ✅")
                        else erreurs.forEach { e -> Log.d("BridgeCorrection", "[ROUGE] $e") }
                        if (logActions.isEmpty()) Log.d("BridgeCorrection", "[ORANGE] Donne prête ✅")
                        else logActions.forEach { a -> Log.d("BridgeCorrection", "[ORANGE] ${a.texte}") }
                        Column(Modifier.fillMaxWidth().verticalScroll(scrollState)) {
                            joueurs.forEachIndexed { idx, nom ->
                                val estActif    = joueurActif == idx
                                val estComplet  = mainComplete(idx)
                                val estAutoCalc = photoFiles[idx] == null && cartesCodes[idx].isNotEmpty()
                                val codes       = cartesCodes[idx]
                                val lineColor   = when { estActif -> Color.Yellow; estAutoCalc -> Color(0xFFFF8A65); estComplet -> Color(0xFF80CBC4); else -> Color.White }
                                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                    HorizontalDivider(Modifier.weight(1f), color = lineColor, thickness = if (estActif) 2.dp else 1.dp)
                                    Text("  $nom (${codes.count { it != "?" && it.length >= 2 }}/13)  ",
                                        color = lineColor,
                                        fontWeight = if (estActif) FontWeight.ExtraBold else FontWeight.Normal, fontSize = 13.sp)
                                    if (!analyseTerminee[idx]) {
                                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(14.dp), strokeWidth = 1.5.dp)
                                        Spacer(Modifier.width(4.dp))
                                    }
                                    HorizontalDivider(Modifier.weight(1f), color = lineColor, thickness = if (estActif) 2.dp else 1.dp)
                                }
                                BoxWithConstraints(Modifier.fillMaxWidth()) {
                                    val cardW = maxWidth.value / 13f
                                    val cardH = cardW * 2.2f
                                    Column(Modifier.fillMaxWidth()) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                            for (i in 0 until minOf(13, codes.size)) {
                                                val code = codes.getOrNull(i)
                                                CardSlotPhoto(code = code, isSelected = estActif && i == selectedCardIdx, isSuspect = i in suspects[idx], isAutoCorrige = (idx to i) in autoCorrigesPositions, onClick = {
                                                    if (joueurActif != idx) { joueurActif = idx; selectedCardIdx = i; kbValue = code?.let { if (it != "?" && it.length >= 2) it.dropLast(1) else "" } ?: ""; kbSuit = code?.lastOrNull()?.toString()?.takeIf { it in listOf("P","C","K","T") } ?: "" }
                                                    else if (selectedCardIdx == i) { selectedCardIdx = -1; kbValue = ""; kbSuit = "" }
                                                    else { selectedCardIdx = i; kbValue = code?.let { if (it != "?" && it.length >= 2) it.dropLast(1) else "" } ?: ""; kbSuit = code?.lastOrNull()?.toString()?.takeIf { it in listOf("P","C","K","T") } ?: "" }
                                                }, widthDp = cardW, heightDp = cardH)
                                            }
                                        }
                                        if (codes.size > 13) {
                                            Spacer(Modifier.height(2.dp))
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                                for (i in 13 until codes.size) {
                                                    val code = codes.getOrNull(i)
                                                    CardSlotPhoto(code = code, isSelected = estActif && i == selectedCardIdx, isSuspect = i in suspects[idx], isAutoCorrige = (idx to i) in autoCorrigesPositions, onClick = {
                                                        if (joueurActif != idx) { joueurActif = idx; selectedCardIdx = i; kbValue = code?.let { if (it != "?" && it.length >= 2) it.dropLast(1) else "" } ?: ""; kbSuit = code?.lastOrNull()?.toString()?.takeIf { it in listOf("P","C","K","T") } ?: "" }
                                                        else if (selectedCardIdx == i) { selectedCardIdx = -1; kbValue = ""; kbSuit = "" }
                                                        else { selectedCardIdx = i; kbValue = code?.let { if (it != "?" && it.length >= 2) it.dropLast(1) else "" } ?: ""; kbSuit = code?.lastOrNull()?.toString()?.takeIf { it in listOf("P","C","K","T") } ?: "" }
                                                    }, widthDp = cardW, heightDp = cardH)
                                                }
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                            }
                        }
                        // 18/10/2026 : zone des corrections collée directement sous la dernière
                        // main (plus de grand vide) — déplacée ici depuis la barre du bas, demande
                        // de Marco. Hauteur plafonnée + défilement propre (26/08/2026 : avant,
                        // beaucoup de suggestions poussaient les 4 mains hors de l'écran visible).
                        if (logActions.isNotEmpty()) {
                            // Largeur des mini-cartes = largeur des cartes des mains (même formule
                            // maxWidth/13 que la grille ci-dessus) — demande de Marco.
                            BoxWithConstraints(Modifier.fillMaxWidth()) {
                                val cardWSugg = maxWidth.value / 13f
                                Column(
                                    Modifier.fillMaxWidth().heightIn(max = 220.dp).background(Color.White)
                                        .verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    logActions.forEach { s ->
                                        AfficherSuggestion(s, 18.sp, cardWSugg) { candidat ->
                                            if (s.joueurIdx != null && s.ancienneCarte != null) appliquerCandidat(s.joueurIdx, s.ancienneCarte, candidat)
                                        }
                                    }
                                }
                            }
                        } else {
                            Text("✅ Donne prête", color = Color(0xFF80CBC4), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp))
                        }
                        if (selectedCardIdx < 0 && toutesCompletes) {
                            Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                                if (logActions.isEmpty()) {
                                    Button(
                                        onClick = {
                                            // 25/11/2026 (demande de Marco) : donne enregistrée → plus besoin des
                                            // bitmaps/box en RAM (visualiseur "👁 Box"), dans TOUTES les versions.
                                            // Fichiers photo sur disque : en debug, copiés d'abord dans la galerie
                                            // publique (sauvegarderPhotoEnGalerie, récupérables via USB/Photos) ;
                                            // en release, ne copie rien. Dans les deux cas, le fichier du cache
                                            // privé est ensuite supprimé - plus besoin une fois la donne enregistrée.
                                            joueurApercuBoxes = -1
                                            for (i in 0..3) { bitmapsParMain[i]?.recycle(); bitmapsParMain[i] = null; boxesParMain[i] = emptyList() }
                                            photoFiles.forEach { it?.let { f -> sauvegarderPhotoEnGalerie(context, f); f.delete() } }
                                            for (i in 0..3) photoFiles[i] = null
                                            onEnregistrer(cartesCodes.map { codes -> codes.map { Carte.fromCode(it) } })
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1565C0))
                                    ) { Text("Enregistrer la donne", fontWeight = FontWeight.Bold, color = Color.White) }
                                } else {
                                    // 25/08/2026 : mains complètes (13 cartes chacune) mais doublons/
                                    // corrections restants (logActions non vide) - bloque l'enregistrement
                                    // au lieu de laisser sauvegarder une donne avec des doublons (bug
                                    // signalé par Marco : le bouton était déjà présent malgré les doublons).
                                    Text("⚠️ ${logActions.size} correction(s) à faire", color = Color(0xFFFFD54F), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 24/11/2026 (demande de Marco) : même visualiseur que PhotoSaisieContent, version simplifiée
    // (sans les suggestions cliquables - pas le même système de diagnostic sur cet écran batch).
    if (joueurApercuBoxes in 0..3 && bitmapsParMain[joueurApercuBoxes] != null) {
        val idxApercu = joueurApercuBoxes
        PhotoBoxesDialog(
            bitmap = bitmapsParMain[idxApercu]!!,
            boxes = boxesParMain[idxApercu],
            cartesFinales = cartesCodes[idxApercu].toList(),
            onDismiss = { joueurApercuBoxes = -1 }
        )
    }

    // Overlay CameraX — s'affiche par-dessus l'interface, aucun bouton OK système
    if (cameraOuverte) {
        val f = capturedPhotoFile
        if (f != null) {
            key(f.absolutePath) {
                CameraPreviewScreen(
                    outputFile  = f,
                    label       = joueurs[joueurCourant],
                    onPhotoPrise = {
                        val file = capturedPhotoFile
                        cameraOuverte = false
                        if (file != null) {
                            photoFiles[joueurCourant] = file
                            cameraAnnulee = false
                            if (tempsDebut == 0L) tempsDebut = System.currentTimeMillis()
                            analyseTerminee[joueurCourant] = false
                            lancerAnalyse(joueurCourant)
                            if (!captureManuelle) {
                                // 28/11/2026 (demande de Marco) : enchaînement cyclique (modulo 4) au
                                // lieu de s'arrêter à l'index 3 - permet de démarrer la rafale depuis
                                // n'importe quel joueur (ex. Est→Sud→Ouest→Nord) et pas seulement
                                // Nord→Est→Sud→Ouest. S'arrête dès que tout le monde a une photo, ou
                                // dès que le joueur suivant en a déjà une (reprise ponctuelle démarrée
                                // en plein milieu d'une capture déjà faite ailleurs).
                                val suivant = (joueurCourant + 1) % 4
                                if (photoFiles.all { it != null } || photoFiles[suivant] != null) {
                                    etape = EtapeBatch.ATTENTE
                                } else {
                                    joueurCourant = suivant
                                    triggerAutoCamera++
                                }
                            } else {
                                captureManuelle = false
                                if (photoFiles.all { it != null } && etape == EtapeBatch.CAPTURE) etape = EtapeBatch.ATTENTE
                            }
                        }
                    },
                    onAnnulee = { cameraOuverte = false; cameraAnnulee = true }
                )
            }
        }
    }
    } // Box
}

// ─────────────────────────────────────────────────────────────────────────────
// Entrée publique
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun AffichageMainsScreen(
    numeroDonne: Int,
    onRetour: () -> Unit,
    onEnregistrer: (List<List<Carte>>) -> Unit,
    demarrerPhoto: Boolean = false,
    // 01/12/2026 (demande de Marco) : mains déjà saisies par une équipe précédente pour cette
    // donne (ordre Nord/Est/Sud/Ouest), si on en a trouvé - pré-remplit l'écran manuel ou photo
    // qui s'ouvre, sans empêcher de les corriger ensuite (remplace l'ancien "bouton unique
    // Vérification des mains" qui menait en fait vers cet écran totalement vide).
    initialCartes: List<List<Carte>>? = null
) {
    val blocs = remember {
        JeuDeCartes.toutesLesCartes.chunked(13)
            .map { g -> g.map { it as Carte? }.toMutableStateList() }
            .toMutableStateList()
    }
    val selectedHands = remember {
        List(4) { i -> mutableStateListOf<Carte>().also { list -> initialCartes?.getOrNull(i)?.forEach { list.add(it) } } }
    }
    // Retire du pool "cartes restantes" celles déjà attribuées ci-dessus, sinon elles
    // apparaîtraient encore sélectionnables alors qu'une main les a déjà.
    remember {
        if (initialCartes != null) {
            for (bloc in blocs) for (i in bloc.indices) {
                val c = bloc[i] ?: continue
                if (initialCartes.any { main -> c in main }) bloc[i] = null
            }
        }
    }
    val mode = remember { mutableStateOf(if (demarrerPhoto) SaisieMode.PHOTO else SaisieMode.MANUEL) }

    when (mode.value) {
        SaisieMode.MANUEL -> ManuelSaisieContent(
            numeroDonne   = numeroDonne,
            blocs         = blocs,
            selectedHands = selectedHands,
            onRetour      = onRetour,
            onEnregistrer = onEnregistrer
        )
        SaisieMode.PHOTO -> PhotoSaisieContent(
            numeroDonne   = numeroDonne,
            onRetour      = onRetour,
            onEnregistrer = onEnregistrer,
            initialCartes = initialCartes
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Mode PHOTO — style BridgeCardDetector, correction inline, toutes les mains visibles
// ─────────────────────────────────────────────────────────────────────────────
@Composable
private fun PhotoSaisieContent(
    numeroDonne: Int,
    onRetour: () -> Unit,
    onEnregistrer: (List<List<Carte>>) -> Unit,
    initialCartes: List<List<Carte>>? = null
) {
    val context = LocalContext.current
    val scope   = rememberCoroutineScope()
    val joueurs = listOf("Nord","Est","Sud","Ouest")

    var modele             by remember { mutableStateOf(ModelePhoto.YOLO11_NANO_V30) }
    var modeleMenuExpanded by remember { mutableStateOf(false) }
    val rotation90         = true
    val rotation90CW       = false
    var joueurActif        by remember { mutableStateOf(0) }
    var isAnalyzing        by remember { mutableStateOf(false) }
    var selectedCardIdx    by remember { mutableStateOf(-1) }
    var kbValue            by remember { mutableStateOf("") }
    var kbSuit             by remember { mutableStateOf("") }
    var alerteDoublons          by remember { mutableStateOf<String?>(null) }
    var alerteChangementJoueur  by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var forceNewCode            by remember { mutableStateOf<String?>(null) }
    var forceAvertissement      by remember { mutableStateOf("") }
    var yolo11SmallV30          by remember { mutableStateOf<Yolo11Detector?>(null) }
    var yolo11NanoV30           by remember { mutableStateOf<Yolo11Detector?>(null) }
    var yolo11Erreur            by remember { mutableStateOf(false) }
    // 04/12/2026 (demande de Marco) : calibration automatique de la rotation caméra par
    // installation en échec (2 essais) - voir rotationCalibrationEstMauvaise().
    var erreurRotation          by remember { mutableStateOf<String?>(null) }
    // 05/12/2026 (demande de Marco) : alerte si beaucoup de cartes d'une main ont été assignées
    // par pure déduction (confiance 0%, jamais détectées même faiblement) - la main a l'air
    // complète à l'écran mais rien n'a réellement été vu pour ces cartes, souvent un problème
    // d'éclairage (cartes qui brillent) - voir ResolutionCroisee.deductionsParMain.
    var alerteEclairage         by remember { mutableStateOf<String?>(null) }
    var joueurAutoRempliIdx     by remember { mutableStateOf<Int?>(null) }
    var codesAutoRempli         by remember { mutableStateOf<List<String>?>(null) }
    var erreursParMain          by remember { mutableStateOf<Map<Int, List<String>>>(emptyMap()) }
    var autocalcules            by remember { mutableStateOf(setOf<Int>()) }
    var alerteAutoCalc          by remember { mutableStateOf<Int?>(null) }
    var tempsDebut              by remember { mutableStateOf(0L) }
    var dureeMsAnalyse          by remember { mutableStateOf(0L) }
    var cameraOuverte           by remember { mutableStateOf(false) }
    // 28/11/2026 (demande de Marco) : même rafale que l'écran batch, mais cet écran
    // (tournoi en direct) n'avait aucun enchaînement auto - un seul bouton pris = la
    // caméra attendait un clic manuel pour le joueur suivant. Voir onPhotoPrise plus bas.
    var triggerAutoCameraPSC    by remember { mutableStateOf(0) }

    // 01/12/2026 (demande de Marco) : pré-rempli avec les cartes déjà connues (équipe
    // précédente) si fournies - affiché d'entrée comme "complet" (vert) sans exiger de photo,
    // mais chaque carte reste cliquable/corrigeable exactement comme après une vraie détection.
    val cartesCodes = remember {
        List(4) { i -> mutableStateListOf<String>().also { list -> initialCartes?.getOrNull(i)?.forEach { c -> list.add(c.code) } } }
    }
    val confidences = remember { List(4) { mutableStateMapOf<String, Float>() } }

    // 25/11/2026 : déplacé ici (avant verifierEtEnregistrer()) - ces 4 états doivent être
    // déclarés avant toute fonction locale qui les référence, sinon "Unresolved reference"
    // (une fonction locale Kotlin ne voit que ce qui est déclaré AVANT elle dans le bloc,
    // même si elle n'est appelée qu'au clic, bien plus tard à l'exécution).
    val boxesParMain       = remember { mutableStateListOf<List<Yolo11Detector.CardBox>>(emptyList(), emptyList(), emptyList(), emptyList()) }
    val bitmapsParMain     = remember { mutableStateListOf<Bitmap?>(null, null, null, null) }
    var joueurApercuBoxes  by remember { mutableStateOf(-1) }
    val fichiersPhotos     = remember { mutableStateListOf<File>() }

    val scrollState   = rememberScrollState()
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val cardHeightDp  = (screenWidthDp / 13f).coerceAtLeast(22f) * 2.2f
    val density       = LocalDensity.current

    // Scroll vers le joueur actif quand le clavier de correction s'ouvre
    LaunchedEffect(selectedCardIdx) {
        if (selectedCardIdx >= 0) {
            val hauteurParJoueurPx = with(density) { (cardHeightDp + 30f).dp.roundToPx() }
            scrollState.animateScrollTo(joueurActif * hauteurParJoueurPx)
        }
    }
    LaunchedEffect(joueurActif) {
        val hauteurParJoueurPx = with(density) { (cardHeightDp + 30f).dp.roundToPx() }
        scrollState.animateScrollTo(joueurActif * hauteurParJoueurPx)
    }

    // 21/11/2026 (bug signalé par Marco) : "j'ai corrigé Sud ?->2P, ça aurait dû corriger
    // automatiquement Ouest ?->4C" - la résolution croisée (resoudreOrganigrammeComplet) ne se
    // relance que depuis traiterPhoto() (nouvelle photo) - une correction MANUELLE (clavier,
    // clic sur une suggestion) ne la redéclenche jamais. Ce LaunchedEffect réagit à TOUT
    // changement de cartesCodes (peu importe la cause) et complète automatiquement la dernière
    // carte manquante dès qu'il ne reste plus qu'UNE SEULE main en déficit - même règle que
    // l'étape 8 de l'organigramme, rejouée ici pour les corrections manuelles.
    val signatureCartes = (0..3).joinToString("|") { cartesCodes[it].joinToString(",") }
    LaunchedEffect(signatureCartes) {
        // Garde : seulement une fois les 4 mains photographiées - sinon "manquantes" ne veut
        // rien dire (3 mains vides compteraient presque toutes les cartes comme "manquantes").
        if ((0..3).any { cartesCodes[it].isEmpty() }) return@LaunchedEffect
        val diag = diagnostiquerDonne(cartesCodes)
        val mainsEnDeficit = (0..3).filter { idx -> cartesCodes[idx].any { it == "?" || it.length < 2 } }
        if (diag.manquantes.isNotEmpty() && mainsEnDeficit.size == 1) {
            val h = mainsEnDeficit[0]
            val l = cartesCodes[h].toMutableList()
            var i = 0
            for (pos in l.indices) {
                if ((l[pos] == "?" || l[pos].length < 2) && i < diag.manquantes.size) l[pos] = diag.manquantes[i++]
            }
            cartesCodes[h].clear(); cartesCodes[h].addAll(l)
        }
    }

    fun mainComplete(idx: Int) = cartesCodes[idx].size == 13 &&
            cartesCodes[idx].none { it == "?" || it.length < 2 }

    val toutesCompletes = (0..3).all { mainComplete(it) }

    fun calculerErreursMain(idx: Int): List<String> {
        val erreurs = mutableListOf<String>()
        val nb = cartesCodes[idx].size
        if (nb == 0) return erreurs
        if (nb != 13) erreurs.add("$nb/13 cartes")
        val nbQ = cartesCodes[idx].count { it == "?" || it.length < 2 }
        if (nbQ > 0) erreurs.add("$nbQ carte(s) [?]")
        val codesIdent = cartesCodes[idx].filter { it != "?" && it.length >= 2 }
        codesIdent.groupBy { it }.filter { it.value.size > 1 }.keys.forEach { c ->
            erreurs.add("${formatCodeCarte(c)} en double dans cette main")
        }
        val autresPhoto = (0..3).filter { it != idx && cartesCodes[it].isNotEmpty() }
        if (autresPhoto.isNotEmpty()) {
            val autresCodes = autresPhoto.flatMap { i -> cartesCodes[i].filter { c -> c != "?" && c.length >= 2 } }.toSet()
            codesIdent.toSet().intersect(autresCodes).forEach { c ->
                val dans = autresPhoto.filter { c in cartesCodes[it] }.joinToString(" & ") { joueurs[it] }
                erreurs.add("${formatCodeCarte(c)} aussi dans $dans")
            }
        }
        return erreurs
    }

    // ── Mise à jour avec vérification des doublons ───────────────────────────
    fun appliquerCode(newCode: String) {
        val list = cartesCodes[joueurActif].toMutableList()
        if (selectedCardIdx < list.size) {
            list[selectedCardIdx] = newCode
            cartesCodes[joueurActif].clear()
            cartesCodes[joueurActif].addAll(list)
        }

        // Recalculer tous les joueurs : une correction peut résoudre un doublon inter-mains
        erreursParMain = (0..3).associate { it to calculerErreursMain(it) }

        // Si exactement 1 "?" restant et 1 carte manquante des 52 → auto-appliquer sans confirmation
        val tousPresents = (0..3).flatMap { cartesCodes[it].filter { c -> c != "?" && c.length >= 2 } }.toSet()
        val restants = JeuDeCartes.toutesLesCartes.map { it.code }.filter { it !in tousPresents }
        val interros = (0..3).flatMap { i -> cartesCodes[i].indices.mapNotNull { pos -> if (cartesCodes[i][pos] == "?" || cartesCodes[i][pos].length < 2) (i to pos) else null } }
        if (restants.size == 1 && interros.size == 1) {
            val (hIdx, pos) = interros[0]
            val l = cartesCodes[hIdx].toMutableList()
            l[pos] = restants[0]
            // Pas de tri — la carte reste à sa position physique sur la table
            cartesCodes[hIdx].clear()
            cartesCodes[hIdx].addAll(l)
            erreursParMain = (0..3).associate { it to calculerErreursMain(it) }
        }
    }

    fun updateCard(showDialog: Boolean = true) {
        if (selectedCardIdx < 0 || kbValue.isEmpty() || kbSuit.isEmpty()) return
        val newCode = kbValue + kbSuit
        // Doublon dans cette main → bloquant (toujours une erreur)
        val list = cartesCodes[joueurActif].toMutableList()
        if (list.filterIndexed { i, c -> i != selectedCardIdx && c == newCode }.isNotEmpty()) {
            alerteDoublons = "${formatCodeCarte(newCode)} déjà dans cette main !"; return
        }
        // Doublon dans une autre main : si bouton valeur → inline, si bouton couleur/Valider → dialog
        val autreMainIdx = (0..3).filter { it != joueurActif }
            .firstOrNull { newCode in cartesCodes[it].filter { c -> c != "?" && c.length >= 2 } }
        if (autreMainIdx != null) {
            if (showDialog) { forceNewCode = newCode; forceAvertissement = "${formatCodeCarte(newCode)} est déjà dans la main ${joueurs[autreMainIdx]}."; return }
            else { alerteDoublons = "${formatCodeCarte(newCode)} déjà dans ${joueurs[autreMainIdx]} — changez la couleur"; return }
        }
        appliquerCode(newCode)
    }

    // ── Validation finale ────────────────────────────────────────────────────
    fun verifierEtEnregistrer() {
        if (autocalcules.isNotEmpty()) { alerteAutoCalc = autocalcules.first(); return }
        val toutesLesCodes = JeuDeCartes.toutesLesCartes.map { it.code }.toSet()
        // Pour chaque code valide, liste des mains qui le contiennent
        val apparitions = mutableMapOf<String, MutableList<String>>()
        for (i in 0..3) {
            cartesCodes[i].filter { it != "?" && it.length >= 2 }.forEach { code ->
                apparitions.getOrPut(code) { mutableListOf() }.add(joueurs[i])
            }
        }
        val messages = mutableListOf<String>()
        // Doublons avec noms des mains concernées
        apparitions.filter { it.value.size > 1 }.forEach { (code, mains) ->
            messages.add("${formatCodeCarte(code)} en double : ${mains.joinToString(" et ")}")
        }
        // Cartes manquantes (conséquence des doublons)
        val manquantes = toutesLesCodes - apparitions.keys.toSet()
        if (manquantes.isNotEmpty()) {
            messages.add("Manquante(s) : ${manquantes.joinToString(", ") { formatCodeCarte(it) }}")
        }
        if (messages.isNotEmpty()) {
            alerteDoublons = messages.joinToString("\n"); return
        }
        // 25/11/2026 (demande de Marco) : donne enregistrée → plus besoin des bitmaps/box en RAM
        // (visualiseur "👁 Box"), dans TOUTES les versions. Fichiers photo sur disque : en debug,
        // copiés d'abord dans la galerie publique (sauvegarderPhotoEnGalerie, récupérables via
        // USB/Photos) ; en release, ne copie rien. Dans les deux cas, le fichier du cache privé
        // est ensuite supprimé - plus besoin une fois la donne enregistrée.
        joueurApercuBoxes = -1
        for (i in 0..3) { bitmapsParMain[i]?.recycle(); bitmapsParMain[i] = null; boxesParMain[i] = emptyList() }
        fichiersPhotos.forEach { f -> sauvegarderPhotoEnGalerie(context, f); f.delete() }
        fichiersPhotos.clear()
        onEnregistrer(cartesCodes.map { codes -> codes.map { Carte.fromCode(it) } })
    }

    // ── Vérification avant changement de joueur ──────────────────────────────
    fun verifierMainAvantChangement(joueurIdx: Int): String? {
        val allCodes = cartesCodes[joueurIdx]
        if (allCodes.isEmpty()) return null  // pas encore photographié → OK

        // Cartes incomplètes (trous)
        val trous = allCodes.count { it == "?" || it.length < 2 }
        if (trous > 0)
            return "Main ${joueurs[joueurIdx]} : $trous carte(s) non saisie(s). Complétez tous les trous avant de continuer."

        // Nombre total
        if (allCodes.size != 13)
            return "Main ${joueurs[joueurIdx]} : ${allCodes.size}/13 cartes. Il faut exactement 13 cartes."

        val codes = allCodes.filter { it.length >= 2 }

        // Doublons intra-main
        val dupIntraMain = codes.groupBy { it }.filter { it.value.size > 1 }.keys
        if (dupIntraMain.isNotEmpty())
            return "Main ${joueurs[joueurIdx]} : cartes en double dans cette main : ${dupIntraMain.joinToString(", ") { formatCodeCarte(it) }}"

        // Doublons inter-mains
        val autresCodes = (0..3).filter { it != joueurIdx && cartesCodes[it].isNotEmpty() }
            .flatMap { cartesCodes[it].filter { c -> c.length >= 2 } }.toSet()
        val dupInter = codes.toSet().intersect(autresCodes)
        if (dupInter.isNotEmpty())
            return "Main ${joueurs[joueurIdx]} : cartes déjà dans une autre main : ${dupInter.joinToString(", ") { formatCodeCarte(it) }}"

        return null
    }

    // ── Caméra — CameraX intégré (aucun bouton OK système) ───────────────────
    var capturedPhotoFile by remember { mutableStateOf<File?>(null) }

    // 19/11/2026 (demande de Marco) : aperçu "photo + box détectées" façon Roboflow
    // (module isolé, cf. PhotoBoxesViewer.kt) - analysé avec le modèle YOLO11 local.
    // 20/11/2026 (demande de Marco) : une entrée PAR MAIN (pas juste la dernière photo prise) -
    // permet de revoir n'importe laquelle des 4 mains sans devoir reprendre une photo, en
    // resélectionnant simplement le joueur correspondant.
    // (boxesParMain/bitmapsParMain/joueurApercuBoxes/fichiersPhotos déclarés plus haut, avant
    // verifierEtEnregistrer() qui les référence - voir commentaire du 25/11/2026 là-bas.)
    // 20/11/2026 (demande de Marco) : occurrences par classe déjà regroupées (coins fusionnés,
    // cf. regrouperCandidatsParOccurrence) - une entrée par main, pour pouvoir comparer les 4
    // mains entre elles (doublon/manquante) une fois les 4 photos prises.
    // 21/11/2026 : c'est maintenant la vraie source de `cartesCodes` (plus `gapFill()`/
    // `analyserYolo11()` pour les modèles YOLO11 locaux) - voir `traiterPhoto()`.
    val occurrencesParMain = remember { mutableStateListOf<List<OccurrenceClasse>>(emptyList(), emptyList(), emptyList(), emptyList()) }

    fun traiterPhoto(file: File) {
        fichiersPhotos.add(file)
        val idx = joueurActif
        isAnalyzing = true
        tempsDebut = System.currentTimeMillis()
        selectedCardIdx = -1; kbValue = ""; kbSuit = ""
        scope.launch {
            val tDebut = System.currentTimeMillis()
            val (codes, conf) = withContext(Dispatchers.IO) {
                // 04/12/2026 (demande de Marco) : calibration de la rotation caméra par
                // installation - voir commentaire de loadBitmapExif(). Isolé ici en fonction
                // locale pour pouvoir tenter 2 rotations différentes lors du 1er réglage.
                // 04/12/2026 (demande de Marco) : chronos détaillés par phase (tag "BridgeChrono"),
                // même principe que lancerAnalyse() de l'écran batch - cet écran (tournoi en
                // direct, 1 photo à la fois) n'avait encore aucune mesure.
                fun detecterAvecRotation(rotationDegrees: Int): Pair<List<String>, Map<String, Float>> {
                    val bmp = loadBitmapExif(file, rotationDegrees) ?: return List(13) { "?" } to emptyMap()
                    val tPhoto = System.currentTimeMillis()
                    Log.d("BridgeChrono", "Main $idx [$modele] chargement photo (${bmp.width}x${bmp.height}, rotation=$rotationDegrees°) : ${tPhoto - tDebut}ms")
                    val resultat = when (modele) {
                        ModelePhoto.YOLO11_SMALL_V30 -> {
                            // 05/12/2026 (demande de Marco) : modèle de test YOLOv11 SMALL entraîné sur
                            // le même dataset v30 que MEDIUM_V30 (pas la rotation 90° de v31/v35,
                            // abandonnée le 29/11) - voir MODEL_FILE_SMALL_V30 pour le contexte complet.
                            val tAvantDet = System.currentTimeMillis()
                            val det = yolo11SmallV30 ?: try {
                                Yolo11Detector(context, Yolo11Detector.MODEL_FILE_SMALL_V30, inputHeight = 480).also { yolo11SmallV30 = it; yolo11Erreur = false }
                            } catch (e: Exception) { yolo11Erreur = true; null }
                            val tApresCreation = System.currentTimeMillis()
                            Log.d("BridgeChrono", "Main $idx [YOLO11_SMALL_V30] récupération détecteur (création si 1ère main) : ${tApresCreation - tAvantDet}ms")
                            if (det == null) List(13) { "?" } to emptyMap() else {
                                val (boxes, candidats) = try { det.detectBoxesEtCandidats(bmp) } catch (_: Exception) { emptyList<Yolo11Detector.CardBox>() to emptyList() }
                                boxesParMain[idx] = boxes
                                val tApresInference = System.currentTimeMillis()
                                Log.d("BridgeChrono", "Main $idx [YOLO11_SMALL_V30] inférence (detectBoxesEtCandidats, 1 seul passage) : ${tApresInference - tApresCreation}ms")
                                bitmapsParMain[idx] = bmp
                                val occ = logEtRegrouperCandidats(candidats, idx)
                                occurrencesParMain[idx] = occ
                                val resultatMain = resoudreUneMain(occ)
                                Log.d("BridgeChrono", "Main $idx [YOLO11_SMALL_V30] résolution main (resoudreUneMain) : ${System.currentTimeMillis() - tApresInference}ms")
                                resultatMain
                            }
                        }
                        ModelePhoto.YOLO11_NANO_V30 -> {
                            // 05/12/2026 (demande de Marco) : modèle de test YOLOv11 NANO entraîné sur
                            // le même dataset v30 que MEDIUM_V30/SMALL_V30 - voir MODEL_FILE_NANO_V30.
                            val tAvantDet = System.currentTimeMillis()
                            val det = yolo11NanoV30 ?: try {
                                Yolo11Detector(context, Yolo11Detector.MODEL_FILE_NANO_V30, inputHeight = 480).also { yolo11NanoV30 = it; yolo11Erreur = false }
                            } catch (e: Exception) { yolo11Erreur = true; null }
                            val tApresCreation = System.currentTimeMillis()
                            Log.d("BridgeChrono", "Main $idx [YOLO11_NANO_V30] récupération détecteur (création si 1ère main) : ${tApresCreation - tAvantDet}ms")
                            if (det == null) List(13) { "?" } to emptyMap() else {
                                val (boxes, candidats) = try { det.detectBoxesEtCandidats(bmp) } catch (_: Exception) { emptyList<Yolo11Detector.CardBox>() to emptyList() }
                                boxesParMain[idx] = boxes
                                val tApresInference = System.currentTimeMillis()
                                Log.d("BridgeChrono", "Main $idx [YOLO11_NANO_V30] inférence (detectBoxesEtCandidats, 1 seul passage) : ${tApresInference - tApresCreation}ms")
                                bitmapsParMain[idx] = bmp
                                val occ = logEtRegrouperCandidats(candidats, idx)
                                occurrencesParMain[idx] = occ
                                val resultatMain = resoudreUneMain(occ)
                                Log.d("BridgeChrono", "Main $idx [YOLO11_NANO_V30] résolution main (resoudreUneMain) : ${System.currentTimeMillis() - tApresInference}ms")
                                resultatMain
                            }
                        }
                    }
                    Log.d("BridgeChrono", "Main $idx [$modele] analyse complète (hors chargement photo) : ${System.currentTimeMillis() - tPhoto}ms")
                    return resultat
                }

                val rotationCalibree = rotationCalibreeOuNull(context)
                if (rotationCalibree != null) {
                    detecterAvecRotation(rotationCalibree)
                } else {
                    val rotationDepart = rotationInitialeDepuisExif(file)
                    val (codes1, conf1) = detecterAvecRotation(rotationDepart)
                    if (!rotationCalibrationEstMauvaise(codes1)) {
                        enregistrerRotationCalibree(context, rotationDepart)
                        codes1 to conf1
                    } else {
                        val rotationAlternative = if (rotationDepart == 0) 90 else 0
                        val (codes2, conf2) = detecterAvecRotation(rotationAlternative)
                        if (!rotationCalibrationEstMauvaise(codes2)) {
                            enregistrerRotationCalibree(context, rotationAlternative)
                            codes2 to conf2
                        } else {
                            erreurRotation = "Impossible de régler automatiquement l'orientation de la caméra sur cet appareil (2 essais, aucun satisfaisant). Reprends une photo bien éclairée, cartes bien à plat."
                            codes2 to conf2
                        }
                    }
                }
            }
            cartesCodes[idx].clear()
            cartesCodes[idx].addAll(codes)
            confidences[idx].clear()
            confidences[idx].putAll(conf)
            // 21/11/2026 (demande de Marco) : dès que les 4 mains ont des occurrences (quel que soit
            // l'ordre de photo), résolution croisée complète - remplace les 4 `cartesCodes` par le
            // résultat de l'organigramme (doublons inter-mains réglés, cartes manquantes assignées
            // quand une seule main est en déficit) - voir logcat tag BridgeAnalyseOccurrences pour
            // le détail. Tant que les 4 mains ne sont pas prêtes, chaque main garde sa résolution
            // rapide individuelle (resoudreUneMain) assignée juste au-dessus.
            if (occurrencesParMain.none { it.isEmpty() }) {
                val tAvantResolutionCroisee = System.currentTimeMillis()
                val resolution = logAnalyseOccurrencesGlobales(occurrencesParMain)
                Log.d("BridgeChrono", "Main $idx [$modele] résolution croisée des 4 mains : ${System.currentTimeMillis() - tAvantResolutionCroisee}ms")
                for (i in 0..3) {
                    cartesCodes[i].clear(); cartesCodes[i].addAll(resolution.cartesParMain[i])
                    confidences[i].clear(); confidences[i].putAll(resolution.confidencesParMain[i])
                }
                // 05/12/2026 (demande de Marco) : main "complète" à l'écran mais avec beaucoup de
                // cartes jamais réellement détectées (assignées par pure déduction) - souvent un
                // problème d'éclairage (cartes qui brillent). Seuil de 3 confirmé par Marco.
                val mainASurveiller = resolution.deductionsParMain.indexOfFirst { it >= 3 }
                if (mainASurveiller >= 0) {
                    alerteEclairage = "Vérifiez la main ${joueurs[mainASurveiller]} : ${resolution.deductionsParMain[mainASurveiller]} carte(s) n'ont pas été détectées du tout (déduites par élimination), souvent un problème d'éclairage (cartes qui brillent). Reprenez la photo si possible."
                }
            }
            autocalcules = autocalcules - idx
            if (tempsDebut > 0L) dureeMsAnalyse = System.currentTimeMillis() - tempsDebut
            Log.d("BridgeChrono", "Main $idx [$modele] TOTAL (photo → résultat affiché) : ${System.currentTimeMillis() - tDebut}ms")
            isAnalyzing = false
            val tousPresents = (0..3).flatMap { cartesCodes[it].filter { c -> c != "?" && c.length >= 2 } }.toSet()
            val restants = JeuDeCartes.toutesLesCartes.map { it.code }.filter { it !in tousPresents }
            val interros = (0..3).flatMap { i -> cartesCodes[i].indices.mapNotNull { pos -> if (cartesCodes[i][pos] == "?" || cartesCodes[i][pos].length < 2) (i to pos) else null } }
            if (restants.size == 1 && interros.size == 1) {
                val (hIdx, pos) = interros[0]
                val l = cartesCodes[hIdx].toMutableList()
                l[pos] = restants[0]
                cartesCodes[hIdx].clear()
                cartesCodes[hIdx].addAll(l)
            }
            erreursParMain = (0..3).associate { it to calculerErreursMain(it) }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            capturedPhotoFile = File.createTempFile("bridge_", ".jpg", context.cacheDir)
            cameraOuverte = true
        }
    }

    fun lancerCamera() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permissionLauncher.launch(Manifest.permission.CAMERA); return
        }
        capturedPhotoFile = File.createTempFile("bridge_", ".jpg", context.cacheDir)
        cameraOuverte = true
    }

    // 01/12/2026 (bug Huawei signalé par Marco) : sauvegarderPhotoEnGalerie() échouait
    // silencieusement sur Android <10 (ex. Huawei legacy) faute de WRITE_EXTERNAL_STORAGE
    // ("Permission Denial" côté MediaProvider) - demandée ici une seule fois à l'entrée de
    // l'écran (best effort, comme le reste du mécanisme : pas de blocage si refusée).
    val permissionStockageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionStockageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    LaunchedEffect(triggerAutoCameraPSC) { if (triggerAutoCameraPSC > 0) lancerCamera() }

    val valRow1 = listOf("A","R","D","V","10")
    val valRow2 = listOf("9","8","7","6","5","4","3","2")
    val suits   = listOf("P" to "♠", "C" to "♥", "K" to "♦", "T" to "♣")

    if (alerteDoublons != null) {
        AlertDialog(
            onDismissRequest = { alerteDoublons = null },
            title = { Text("Carte en double") },
            text  = { Text(alerteDoublons!!) },
            confirmButton = { TextButton(onClick = { alerteDoublons = null }) { Text("OK") } }
        )
    }

    if (forceNewCode != null) {
        AlertDialog(
            onDismissRequest = { forceNewCode = null },
            title = { Text("⚠ Doublon inter-mains") },
            text  = { Text("$forceAvertissement\n\nForcer quand même ?") },
            confirmButton = {
                TextButton(onClick = {
                    val code = forceNewCode!!
                    forceNewCode = null
                    appliquerCode(code)
                }) { Text("Forcer", color = Color(0xFFE65100)) }
            },
            dismissButton = {
                TextButton(onClick = { forceNewCode = null }) { Text("Annuler") }
            }
        )
    }

    if (alerteChangementJoueur != null) {
        val (msg, targetIdx) = alerteChangementJoueur!!
        AlertDialog(
            onDismissRequest = { alerteChangementJoueur = null },
            title = { Text("Correction recommandée") },
            text  = { Text(msg) },
            confirmButton = {
                TextButton(onClick = {
                    alerteChangementJoueur = null
                    joueurActif = targetIdx; selectedCardIdx = -1; kbValue = ""; kbSuit = ""
                }) { Text("Continuer quand même") }
            },
            dismissButton = {
                TextButton(onClick = { alerteChangementJoueur = null }) { Text("Corriger") }
            }
        )
    }

    if (erreurRotation != null) {
        AlertDialog(
            onDismissRequest = { erreurRotation = null },
            title = { Text("Erreur") },
            text  = { Text(erreurRotation!!) },
            confirmButton = { TextButton(onClick = { erreurRotation = null }) { Text("OK") } }
        )
    }

    if (alerteEclairage != null) {
        AlertDialog(
            onDismissRequest = { alerteEclairage = null },
            title = { Text("⚠ Vérification recommandée") },
            text  = { Text(alerteEclairage!!) },
            confirmButton = { TextButton(onClick = { alerteEclairage = null }) { Text("OK") } }
        )
    }

    if (alerteAutoCalc != null) {
        val idx = alerteAutoCalc!!
        AlertDialog(
            onDismissRequest = { alerteAutoCalc = null },
            title = { Text("⚠ Main non photographiée") },
            text  = { Text("${joueurs[idx]} a été auto-calculé(e) depuis les 3 autres mains — pas photographié(e).\n\nSi une carte a été mal détectée dans une autre main, ${joueurs[idx]} contiendra une carte incorrecte sans qu'aucune erreur soit signalée.\n\nVérifiez CHAQUE carte de ${joueurs[idx]} avant de valider.") },
            confirmButton = {
                TextButton(onClick = {
                    autocalcules = autocalcules - idx
                    alerteAutoCalc = null
                    verifierEtEnregistrer()
                }) { Text("J'ai vérifié carte par carte — Valider", color = Color(0xFFE65100)) }
            },
            dismissButton = {
                TextButton(onClick = { alerteAutoCalc = null; joueurActif = idx }) { Text("Aller vérifier") }
            }
        )
    }

    // 19/11/2026 (demande de Marco) : aperçu "photo + box détectées" (module isolé).
    // 20/11/2026 : index libre (joueurApercuBoxes), indépendant du joueur actif - permet de
    // regarder n'importe quelle main déjà photographiée via son propre bouton "👁".
    if (joueurApercuBoxes in 0..3 && bitmapsParMain[joueurApercuBoxes] != null) {
        val idxApercu = joueurApercuBoxes
        PhotoBoxesDialog(
            bitmap = bitmapsParMain[idxApercu]!!,
            boxes = boxesParMain[idxApercu],
            cartesFinales = cartesCodes[idxApercu].toList(),
            // 20/11/2026 (demande de Marco) : "comme sur le résumé" - on reprend EXACTEMENT les
            // mêmes suggestions (calculerSuggestionsDonne), filtrées à celles qui concernent
            // cette main (joueurIdx, ou texte commençant par le nom du joueur pour les messages
            // sans remplacement direct, ex. "Ouest : reprendre la photo").
            suggestions = calculerSuggestionsDonne(diagnostiquerDonne(cartesCodes), joueurs, confidences)
                .filter { it.joueurIdx == idxApercu || it.texte == joueurs[idxApercu] || it.texte.startsWith("${joueurs[idxApercu]} :") },
            onCandidatClique = { s, candidat ->
                if (s.joueurIdx != null && s.ancienneCarte != null) {
                    val liste = cartesCodes[s.joueurIdx]
                    val pos = liste.indexOf(s.ancienneCarte)
                    if (pos >= 0) liste[pos] = candidat
                }
            },
            onDismiss = { joueurApercuBoxes = -1 }
        )
    }

    Box(Modifier.fillMaxSize()) {
    EcranPleinScaffold {
        Scaffold(
            modifier  = Modifier.fillMaxSize(),
            bottomBar = {
                Column(Modifier.fillMaxWidth().background(Color(0xFF1B5E20))) {

                    // ── Actions compactes ─────────────────────────────────────
                    if (!isAnalyzing) {
                        val toutesPhotoOk = (0..3).all { cartesCodes[it].isNotEmpty() }
                        val photoDiag = if (toutesPhotoOk) diagnostiquerDonne(cartesCodes) else null
                        val photoActions = if (photoDiag != null) calculerSuggestionsDonne(photoDiag, joueurs, confidences) else emptyList()
                        if (photoActions.isNotEmpty()) {
                            Column(
                                Modifier.fillMaxWidth().heightIn(max = 170.dp).background(Color.White)
                                    .verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                photoActions.forEach { s ->
                                    AfficherSuggestion(s, 16.sp) { candidat ->
                                        if (s.joueurIdx != null && s.ancienneCarte != null) {
                                            val liste = cartesCodes[s.joueurIdx]
                                            val idx = liste.indexOf(s.ancienneCarte)
                                            if (idx >= 0) liste[idx] = candidat
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // ── Barre Retour / Enregistrer (masquée quand clavier ouvert) ──
                    if (selectedCardIdx < 0) {
                        Row(Modifier.fillMaxWidth().padding(8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            BoutonRetour(onClick = onRetour, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            if (toutesCompletes) {
                                Button(
                                    onClick = { verifierEtEnregistrer() },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1565C0))
                                ) { Text("Enregistrer la donne", fontWeight = FontWeight.Bold, color = Color.White) }
                            } else {
                                val nb = (0..3).count { mainComplete(it) }
                                Text("$nb / 4 mains complètes", color = Color.White, fontSize = 13.sp)
                            }
                        }
                    }

                    // ── Clavier de correction (tout en bas, cache Retour) ──────
                    if (selectedCardIdx >= 0) {
                        Column(Modifier.fillMaxWidth().background(Color(0xFF2E7D32)).padding(horizontal = 6.dp, vertical = 4.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                valRow1.forEach { v ->
                                    Button(
                                        onClick = { kbValue = v },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = if (kbValue == v) Color(0xFFFFD54F) else Color(0xFF37474F)),
                                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 5.dp)
                                    ) { Text(v, color = if (kbValue == v) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                            Spacer(Modifier.height(3.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                valRow2.forEach { v ->
                                    Button(
                                        onClick = { kbValue = v },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = if (kbValue == v) Color(0xFFFFD54F) else Color(0xFF37474F)),
                                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 5.dp)
                                    ) { Text(v, color = if (kbValue == v) Color.Black else Color.White, fontSize = 13.sp) }
                                }
                            }
                            Spacer(Modifier.height(3.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                suits.forEach { (code, _) ->
                                    val symColor = when (code) { "C", "K" -> Color.Red; "T" -> Color.Black; else -> Color.Black }
                                    Button(
                                        onClick = { kbSuit = code; updateCard() },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = if (kbSuit == code) Color(0xFFFFD54F) else Color.White),
                                        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 5.dp)
                                    ) { SuiteSymbol(couleur = code, color = symColor, sizeDp = 22f) }
                                }
                            }
                            Spacer(Modifier.height(3.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Button(
                                    onClick = {
                                        val candidate = if (kbValue.isNotEmpty() && kbSuit.isNotEmpty()) kbValue + kbSuit else null
                                        val current = cartesCodes[joueurActif].getOrNull(selectedCardIdx)
                                        if (candidate != null && candidate != current) updateCard()
                                        if (forceNewCode == null) {
                                            val cur = cartesCodes[joueurActif].getOrNull(selectedCardIdx)
                                            if (cur == null || cur == "?" || cur.length < 2) alerteDoublons = "Saisissez une valeur ET une couleur avant de valider."
                                            else { selectedCardIdx = -1; kbValue = ""; kbSuit = "" }
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B5E20))
                                ) { Text("Valider", fontWeight = FontWeight.Bold) }
                                if (cartesCodes[joueurActif].size >= 13) {
                                    Button(
                                        onClick = {
                                            val list = cartesCodes[joueurActif].toMutableList()
                                            if (list.size > 13) list.removeAt(selectedCardIdx) else list[selectedCardIdx] = "?"
                                            cartesCodes[joueurActif].clear()
                                            cartesCodes[joueurActif].addAll(list)
                                            selectedCardIdx = -1; kbValue = ""; kbSuit = ""
                                            erreursParMain = (0..3).associate { it to calculerErreursMain(it) }
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB71C1C))
                                    ) { Text(if (cartesCodes[joueurActif].size > 13) "Supprimer" else "→ ?", color = Color.White, fontWeight = FontWeight.Bold) }
                                }
                            }
                        }
                    }

                }
            }
        ) { innerPadding ->
            Column(
                Modifier.padding(innerPadding).fillMaxSize()
                    .background(Color(0xFF0B6623))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                if (BuildConfig.DEBUG) Text("[ Saisie photo en cours de tournoi ]", color = Color(0xFFFFEB3B), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                // ── Ligne 1 : sélecteur modèle + rotation ────────────────────
                Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        OutlinedButton(
                            onClick = { modeleMenuExpanded = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                            border = BorderStroke(1.dp, Color.White),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) { Text(when (modele) {
                                ModelePhoto.YOLO11_SMALL_V30 -> "YOLOv11s v30 🧪⚡"
                                else -> "YOLOv11n v30 ⚡"
                            }, fontSize = 12.sp) }
                        DropdownMenu(expanded = modeleMenuExpanded, onDismissRequest = { modeleMenuExpanded = false }) {
                            DropdownMenuItem(text = { Text("YOLOv11n v30 ⚡ (par défaut)") }, onClick = { modele = ModelePhoto.YOLO11_NANO_V30; modeleMenuExpanded = false })
                            DropdownMenuItem(text = { Text("YOLOv11s v30 🧪⚡ (test vitesse)") }, onClick = { modele = ModelePhoto.YOLO11_SMALL_V30; modeleMenuExpanded = false })
                        }
                    }
                    if (yolo11Erreur) Text("  ⚠ modèle manquant", color = Color(0xFFFF8F00), fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    if (dureeMsAnalyse > 0L) {
                        val s = dureeMsAnalyse / 1000
                        val d = (dureeMsAnalyse % 1000) / 100
                        Text("⏱ ${s}.${d}s", color = Color(0xFFFFD54F), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                    }
                    // ── Numéro de donne ───────────────────────────────────────
                    Text("Donne N° $numeroDonne", color = Color.White, fontWeight = FontWeight.ExtraBold,
                        fontSize = 16.sp, modifier = Modifier.padding(bottom = 0.dp),
                        textAlign = TextAlign.Center)
                    }

                // ── Ligne 3 : 4 onglets joueurs, largeur partagée ────────────
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    joueurs.forEachIndexed { idx, nom ->
                        val estActif   = joueurActif == idx
                        val estComplet = mainComplete(idx)
                        val aDesErreurs  = erreursParMain[idx]?.isNotEmpty() == true
                        val analyseOk    = erreursParMain.containsKey(idx) && erreursParMain[idx]?.isEmpty() == true
                        val estAutoCalc  = idx in autocalcules
                        Button(
                            onClick = {
                                joueurActif = idx; selectedCardIdx = -1; kbValue = ""; kbSuit = ""
                                // 05/12/2026 (demande de Marco) : si cette main était déjà complète
                                // (on relance une photo pour la refaire), l'invalider TOUT DE SUITE -
                                // sinon "Enregistrer la donne" restait affiché/cliquable avec les
                                // anciennes cartes pendant toute la prise/analyse de la nouvelle photo.
                                if (mainComplete(idx)) { cartesCodes[idx].clear(); confidences[idx].clear() }
                                lancerCamera()
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = when {
                                estActif                   -> Color(0xFFFFD54F)
                                idx == joueurAutoRempliIdx -> Color(0xFF1B5E20)
                                estAutoCalc                -> Color(0xFFE65100)  // orange = auto-calculé, non photographié
                                aDesErreurs                -> Color(0xFFB71C1C)  // rouge = erreurs détectées
                                analyseOk || estComplet    -> Color(0xFF2E7D32)  // vert = OK
                                else                       -> Color(0xFF37474F)
                            }),
                            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 3.dp)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(nom, fontSize = 11.sp, fontWeight = if (estActif) FontWeight.ExtraBold else FontWeight.Normal,
                                        color = if (estActif) Color.Black else Color.White)
                                    Spacer(Modifier.width(3.dp))
                                    Text("📷", fontSize = 10.sp)
                                }
                                Text(
                                    when {
                                        isAnalyzing && joueurActif == idx -> "⏳"
                                        idx == joueurAutoRempliIdx -> "⏳ 13/13"
                                        estAutoCalc -> "⚠ Non photo"
                                        aDesErreurs -> "⚠ ${cartesCodes[idx].count { it != "?" && it.length >= 2 }}/13"
                                        else -> "${cartesCodes[idx].count { it != "?" && it.length >= 2 }}/13"
                                    },
                                    fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    color = if (estActif) Color.Black else Color.White)
                            }
                        }
                    }
                }

                // 20/11/2026 (demande de Marco) : rangée de boutons "👁" sous NSEO, un par main,
                // visible uniquement si cette main a déjà une photo+box en mémoire - ne touche pas
                // aux boutons NSEO existants (qui continuent de relancer la caméra comme avant).
                // 21/11/2026 (demande de Marco) : en vrai bouton (comme les joueurs), plus un simple
                // texte - seul bouton "👁" restant depuis la suppression de celui à côté du modèle.
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    joueurs.forEachIndexed { idx, _ ->
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            if (boxesParMain[idx].isNotEmpty() && bitmapsParMain[idx] != null) {
                                Button(
                                    onClick = { joueurApercuBoxes = idx },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0277BD)),
                                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 3.dp)
                                ) {
                                    Text("👁 Box", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }


                // ── Diagnostic global (suspects uniquement — actions dans bottomBar) ──
                val toutesPhotographiees = (0..3).all { cartesCodes[it].isNotEmpty() }
                val diagGlobal      = if (toutesPhotographiees) diagnostiquerDonne(cartesCodes) else null
                val suspectsParMain = if (diagGlobal != null) calculerSuspectsDonne(diagGlobal, cartesCodes, confidences) else List(4) { emptySet<Int>() }
                // 26/08/2026 : "erreursDoublonPhoto"/"isErreur" supprimé - même bug que côté batch,
                // marquait les 2 occurrences d'un doublon inter-mains en orange sans tenir compte
                // de la confiance. "suspectsParMain"/"isSuspect" fait déjà tout correctement.

                // ── Avertissement main auto-calculée ─────────────────────────
                if (joueurActif in autocalcules) {
                    Card(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFE65100))) {
                        Text(
                            "⚠ ${joueurs[joueurActif]} non photographié — calculé depuis les 3 autres mains.\nUne détection erronée dans une autre main produirait une carte incorrecte ici. Vérifiez CHAQUE carte.",
                            color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                }

                // ── Zone scrollable : les 4 joueurs ──────────────────────────
                Column(Modifier.weight(1f).verticalScroll(scrollState)) {
                    joueurs.forEachIndexed { idx, nom ->
                        val estActif   = joueurActif == idx
                        val estComplet = mainComplete(idx)
                        val codes      = cartesCodes[idx]

                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            HorizontalDivider(Modifier.weight(1f),
                                color = when { estActif -> Color.Yellow; estComplet -> Color(0xFF80CBC4); else -> Color.White },
                                thickness = if (estActif) 2.dp else 1.dp)
                            Text("  $nom (${codes.count { it != "?" && it.length >= 2 }}/13)  ",
                                color = when { estActif -> Color.Yellow; estComplet -> Color(0xFF80CBC4); else -> Color.White },
                                fontWeight = if (estActif) FontWeight.ExtraBold else FontWeight.Normal,
                                fontSize = 13.sp)
                            HorizontalDivider(Modifier.weight(1f),
                                color = when { estActif -> Color.Yellow; estComplet -> Color(0xFF80CBC4); else -> Color.White },
                                thickness = if (estActif) 2.dp else 1.dp)
                        }

                        // Cartes — 13 par ligne (+ ligne 2 si main > 13)
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val cardW = maxWidth.value / 13f
                            val cardH = cardW * 2.2f
                            Column(Modifier.fillMaxWidth()) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                    for (i in 0 until minOf(13, codes.size)) {
                                        val code = codes.getOrNull(i)
                                        CardSlotPhoto(
                                            code = code,
                                            isSelected = estActif && i == selectedCardIdx,
                                            isSuspect  = suspectsParMain[idx].contains(i),
                                            onClick = {
                                                if (joueurActif != idx) { joueurActif = idx; selectedCardIdx = -1; kbValue = ""; kbSuit = "" }
                                                if (selectedCardIdx == i && joueurActif == idx) {
                                                    selectedCardIdx = -1; kbValue = ""; kbSuit = ""
                                                } else {
                                                    selectedCardIdx = i
                                                    kbValue = if (code != null && code != "?" && code.length >= 2) code.dropLast(1) else ""
                                                    kbSuit  = if (code != null && code != "?" && code.length >= 1) code.last().toString().takeIf { it in listOf("P","C","K","T") } ?: "" else ""
                                                }
                                            },
                                            widthDp = cardW, heightDp = cardH
                                        )
                                    }
                                }
                                if (codes.size > 13) {
                                    Spacer(Modifier.height(2.dp))
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                        for (i in 13 until codes.size) {
                                            val code = codes.getOrNull(i)
                                            CardSlotPhoto(
                                                code = code,
                                                isSelected = estActif && i == selectedCardIdx,
                                                isSuspect  = suspectsParMain[idx].contains(i),
                                                    onClick = {
                                                    if (joueurActif != idx) { joueurActif = idx; selectedCardIdx = -1; kbValue = ""; kbSuit = "" }
                                                    if (selectedCardIdx == i && joueurActif == idx) {
                                                        selectedCardIdx = -1; kbValue = ""; kbSuit = ""
                                                    } else {
                                                        selectedCardIdx = i
                                                        kbValue = if (code != null && code != "?" && code.length >= 2) code.dropLast(1) else ""
                                                        kbSuit  = if (code != null && code != "?" && code.length >= 1) code.last().toString().takeIf { it in listOf("P","C","K","T") } ?: "" else ""
                                                    }
                                                },
                                                widthDp = cardW, heightDp = cardH
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
        }
    }
    if (cameraOuverte) {
        val f = capturedPhotoFile
        if (f != null) {
            key(f.absolutePath) {
                CameraPreviewScreen(
                    outputFile   = f,
                    label        = joueurs[joueurActif],
                    onPhotoPrise = {
                        val file = capturedPhotoFile
                        cameraOuverte = false
                        if (file != null) {
                            traiterPhoto(file)
                            // 28/11/2026 (demande de Marco) : rafale démarrable depuis n'importe
                            // lequel des 4 boutons N/E/S/O - enchaîne cycliquement sur le joueur
                            // suivant tant qu'il n'a pas déjà de résultat (comme l'écran batch).
                            // S'arrête tout seul si le suivant a déjà une main (reprise ponctuelle
                            // d'une seule photo après coup, ou tour complet revenu à son point de
                            // départ).
                            val suivant = (joueurActif + 1) % 4
                            if (cartesCodes[suivant].isEmpty()) {
                                joueurActif = suivant
                                triggerAutoCameraPSC++
                            }
                        }
                    },
                    onAnnulee = { cameraOuverte = false }
                )
            }
        }
    }
    } // Box
}

// Slot carte photo — style identique à la saisie manuelle (valeur + symbole)
// ─────────────────────────────────────────────────────────────────────────────
@Composable
internal fun CardSlotPhoto(
    code: String?,
    isSelected: Boolean,
    onClick: () -> Unit,
    widthDp: Float,
    heightDp: Float,
    isSuspect: Boolean = false,
    isAutoCorrige: Boolean = false,
    isErreur: Boolean = false
) {
    val isHole = code == null || code == "?" || code.length < 2
    val cardShape = RoundedCornerShape(topStart = 6.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 6.dp)
    Box(
        modifier = Modifier
            .width(widthDp.dp).height(heightDp.dp)
            .clip(cardShape)
            .background(when {
                code == null  -> Color(0xFFF0F0F0)
                isHole        -> Color(0xFFE8E8E8)
                isErreur      -> Color(0xFFFF8F00)
                isAutoCorrige -> Color(0xFFFF8F00)
                isSuspect     -> Color(0xFFFF8A65)
                else          -> Color(0xFFFFF9E6)
            })
            .then(if (isSelected) Modifier.border(2.dp, Color.Yellow, cardShape) else Modifier.border(1.dp, Color(0xFFBBBBBB), cardShape))
            .clickable(enabled = code != null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (code != null) {
            if (isHole) {
                Text("?", color = Color.LightGray, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            } else {
                val valeur   = code.dropLast(1)
                val couleur  = code.last().toString()
                val symColor = when (couleur) { "C", "K" -> Color(0xFFB71C1C); else -> Color.Black }
                Column(
                    modifier = Modifier.padding(horizontal = 1.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(valeur, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp, color = Color.Black)
                    SuiteSymbol(couleur = couleur, color = symColor, sizeDp = 18f)
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Mode MANUEL — inchangé
// ─────────────────────────────────────────────────────────────────────────────
@Composable
private fun ManuelSaisieContent(
    numeroDonne: Int,
    blocs: SnapshotStateList<SnapshotStateList<Carte?>>,
    selectedHands: List<SnapshotStateList<Carte>>,
    onRetour: () -> Unit,
    onEnregistrer: (List<List<Carte>>) -> Unit
) {
    val joueurs = listOf("Nord","Est","Sud","Ouest")
    var joueurActif by remember { mutableStateOf(0) }

    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val horizontalPaddingDp = 8
    val spacingDp = 4
    val cardsInRow = 7
    val cardWidthDp  = ((screenWidthDp - 2 * horizontalPaddingDp - (cardsInRow - 1) * spacingDp) / cardsInRow.toFloat()).coerceAtLeast(36f)
    val cardHeightDp = cardWidthDp * 1.12f
    // Cartes de main : même style que l'écran photo (13 cartes sur 1 ligne)
    val handCardWidthDp  = ((screenWidthDp - 2 * horizontalPaddingDp) / 13f).coerceAtLeast(20f)
    val handCardHeightDp = handCardWidthDp * 2.2f

    fun couleurSymbole(codeCouleur: String) = when (codeCouleur) {
        "P","T" -> Color.Black; "C","K" -> Color(0xFFB71C1C); else -> Color.Black
    }

    fun returnCardToBloc(carte: Carte) = returnCardToBlocFn(carte, blocs)
    fun trierMain(main: MutableList<Carte>) = trierMainFn(main)

    val toutesCompletes = selectedHands.all { it.size == 13 }
    var alerteIdx      by remember { mutableStateOf(-1) }
    var prochainJoueur by remember { mutableStateOf(-1) }

    if (alerteIdx >= 0) {
        val nomAlerte = joueurs[alerteIdx]
        val nbAlerte  = selectedHands[alerteIdx].size
        AlertDialog(
            onDismissRequest = { alerteIdx = -1; prochainJoueur = -1 },
            title = { Text("Main incomplète") },
            text  = { Text("$nomAlerte n'a que $nbAlerte/13 cartes. Continuer quand même ?") },
            confirmButton = {
                TextButton(onClick = {
                    alerteIdx = -1
                    if (prochainJoueur >= 0) { joueurActif = prochainJoueur; prochainJoueur = -1 }
                }) { Text("Continuer") }
            },
            dismissButton = {
                TextButton(onClick = { alerteIdx = -1; prochainJoueur = -1 }) { Text("Corriger") }
            }
        )
    }

    EcranPleinScaffold {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            bottomBar = {
                Row(Modifier.fillMaxWidth().background(Color(0xFF0B6623)).padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(60.dp))
                    Button(onClick = { onEnregistrer(selectedHands.map { it.toList() }) },
                        enabled = toutesCompletes) { Text("Enregistrer") }
                    BoutonRetour(onClick = onRetour, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), size = 52.dp)
                }
            }
        ) { innerPadding ->
            Column(
                Modifier.padding(innerPadding).fillMaxSize()
                    .background(Color(0xFF0B6623))
                    .padding(horizontal = horizontalPaddingDp.dp, vertical = 8.dp)
            ) {
                if (BuildConfig.DEBUG) Text("[ Saisie manuelle donne ]", color = Color(0xFFFFEB3B), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Text("Donne N° $numeroDonne", color = Color.White, fontWeight = FontWeight.ExtraBold,
                    fontSize = 18.sp, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    textAlign = TextAlign.Center)

                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    joueurs.forEachIndexed { idx, nom ->
                        val estActif = joueurActif == idx
                        val nbCartes = selectedHands[idx].size
                        Button(
                            onClick = {
                                if (idx == joueurActif) return@Button
                                if (selectedHands[joueurActif].size < 13 && selectedHands[joueurActif].isNotEmpty()) {
                                    alerteIdx = joueurActif; prochainJoueur = idx
                                } else {
                                    if (idx == 3 && selectedHands[3].isEmpty()) {
                                        val restantes = blocs.flatten().filterNotNull()
                                        if (restantes.size == 13) {
                                            selectedHands[3].addAll(restantes)
                                            blocs.forEach { bloc -> repeat(bloc.size) { i -> bloc[i] = null } }
                                        }
                                    }
                                    joueurActif = idx
                                }
                            },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = if (estActif) Color(0xFFFFD54F) else Color(0xFF37474F)),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(nom, fontSize = 12.sp,
                                    fontWeight = if (estActif) FontWeight.ExtraBold else FontWeight.Normal,
                                    color = if (estActif) Color.Black else Color.White)
                                Text("$nbCartes/13", fontSize = 10.sp,
                                    color = if (estActif) Color.Black else Color(0xFFB0BEC5))
                            }
                        }
                    }
                }

                val toutesDistribuees = blocs.all { bloc -> bloc.all { it == null } }
                val hauteurMains = ((handCardHeightDp + 32f) * 2).dp
                val scrollStateMains = rememberScrollState()
                val density = LocalDensity.current

                LaunchedEffect(joueurActif) {
                    val hauteurParJoueurPx = with(density) { (handCardHeightDp + 32f).dp.roundToPx() }
                    scrollStateMains.animateScrollTo(joueurActif * hauteurParJoueurPx)
                }

                Column(
                    modifier = Modifier
                        .then(if (toutesDistribuees) Modifier.weight(1f) else Modifier.height(hauteurMains))
                        .verticalScroll(scrollStateMains)
                ) {
                    joueurs.forEachIndexed { idx, nom ->
                        val estActif = joueurActif == idx
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            HorizontalDivider(Modifier.weight(1f), color = if (estActif) Color.Yellow else Color.White, thickness = if (estActif) 2.dp else 1.dp)
                            Text("  $nom (${selectedHands[idx].size}/13)  ",
                                color = if (estActif) Color.Yellow else Color.White,
                                fontWeight = if (estActif) FontWeight.ExtraBold else FontWeight.Normal,
                                fontSize = 14.sp)
                            HorizontalDivider(Modifier.weight(1f), color = if (estActif) Color.Yellow else Color.White, thickness = if (estActif) 2.dp else 1.dp)
                        }
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val cardW = maxWidth.value / 13f
                            val cardH = cardW * 2.2f
                            Row(Modifier.fillMaxWidth()) {
                                for (i in 0 until 13) {
                                    val carte = selectedHands[idx].getOrNull(i)
                                    val code = if (carte != null) "${carte.valeur}${carte.couleur}" else null
                                    CardSlotPhoto(
                                        code = code,
                                        isSelected = false,
                                        onClick = {
                                            if (carte != null) {
                                                selectedHands[idx].remove(carte)
                                                returnCardToBloc(carte)
                                                joueurActif = idx
                                            }
                                        },
                                        widthDp = cardW,
                                        heightDp = cardH
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }

                if (!toutesDistribuees) {
                    HorizontalDivider(color = Color(0xFFFFD54F), thickness = 2.dp)
                    Spacer(Modifier.height(4.dp))
                }

                if (!toutesDistribuees) Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    blocs.forEachIndexed { _, bloc ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacingDp.dp), verticalAlignment = Alignment.CenterVertically) {
                            for (pos in 0 until 7) {
                                val carte = bloc.getOrNull(pos)
                                CardSlot(carte, cardWidthDp, cardHeightDp, {
                                    if (carte == null || selectedHands[joueurActif].size >= 13) return@CardSlot
                                    bloc[pos] = null
                                    selectedHands[joueurActif].add(carte)
                                    trierMain(selectedHands[joueurActif])
                                }, if (carte != null) couleurSymbole(carte.couleur) else Color.Transparent)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacingDp.dp), verticalAlignment = Alignment.CenterVertically) {
                            for (pos in 7 until 13) {
                                val carte = bloc.getOrNull(pos)
                                CardSlot(carte, cardWidthDp, cardHeightDp, {
                                    if (carte == null || selectedHands[joueurActif].size >= 13) return@CardSlot
                                    bloc[pos] = null
                                    selectedHands[joueurActif].add(carte)
                                    trierMain(selectedHands[joueurActif])
                                }, if (carte != null) couleurSymbole(carte.couleur) else Color.Transparent)
                            }
                            Spacer(Modifier.width(cardWidthDp.dp).height(cardHeightDp.dp))
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Composables partagés
// ─────────────────────────────────────────────────────────────────────────────

@Composable
fun HandPreview(
    hand: List<Carte>, cardWidthDp: Float = 0f, cardHeightDp: Float = 0f,
    couleurSymbole: (String) -> Color = { Color.Black }, spacingDp: Int = 2,
    onCardClick: (Carte) -> Unit = {}
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val spacing = spacingDp.dp
        val cw = (maxWidth - spacing * 12) / 13
        val ch = cw * 2.2f
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
            for (i in 0..12) {
                val c = hand.getOrNull(i)
                CarteUnifiee(
                    carte = c,
                    largeur = cw,
                    hauteur = ch,
                    shape = RoundedCornerShape(4.dp),
                    valeurSizeSp = (cw.value * 0.48f).coerceIn(9f, 20f),
                    symbolSizeDp = (cw.value * 0.45f).coerceIn(9f, 18f),
                    onClick = if (c != null) { { onCardClick(c) } } else null
                )
            }
        }
    }
}

@Composable
private fun CardSlot(carte: Carte?, widthDp: Float, heightDp: Float, onClick: () -> Unit, symbolColor: Color) {
    Box(
        modifier = Modifier.width(widthDp.dp).height(heightDp.dp).clip(RoundedCornerShape(10.dp))
            .background(if (carte == null) Color(0xFFF5F5F5) else Color(0xFFFFF9E6))
            .clickable(enabled = carte != null) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (carte != null) {
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.weight(1f))
                Text(carte.valeur, fontWeight = FontWeight.Black,
                    fontSize = (widthDp * 0.42f).coerceIn(12f, 20f).sp, color = Color.Black)
                Spacer(Modifier.weight(0.2f))
                SuiteSymbol(couleur = carte.couleur, color = symbolColor,
                    sizeDp = (widthDp * 0.40f).coerceIn(11f, 18f))
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Lecture seule
// ─────────────────────────────────────────────────────────────────────────────
@Composable
fun AffichageMainsLectureScreen(numeroDonne: Int, mains: List<List<Carte>>, onRetour: () -> Unit) {
    val joueurs = listOf("Nord","Est","Sud","Ouest")

    EcranPleinScaffold {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            bottomBar = {
                Row(Modifier.fillMaxWidth().background(Color(0xFF0B6623)).padding(8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly) {
                    Button(onClick = onRetour) { Text("OK") }
                }
            }
        ) { padding ->
            Column(Modifier.padding(padding).fillMaxSize().background(Color(0xFF0B6623)).padding(8.dp)) {
                if (BuildConfig.DEBUG) Text("[ Visionnage mains enregistrées ]", color = Color(0xFFFFEB3B), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    BoutonRetour(onClick = onRetour, modifier = Modifier.padding(4.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text("Donne N° $numeroDonne", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
                    }
                    Spacer(Modifier.size(56.dp))
                }
                val ordreC = mapOf("P" to 0, "C" to 1, "T" to 2, "K" to 3)
                val ordreV = mapOf("A" to 0,"R" to 1,"D" to 2,"V" to 3,"10" to 4,"9" to 5,"8" to 6,"7" to 7,"6" to 8,"5" to 9,"4" to 10,"3" to 11,"2" to 12)
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (i in 0..3) {
                        Text("Main de ${joueurs[i]}", color = Color.White, fontWeight = FontWeight.Bold,
                            fontSize = 18.sp, modifier = Modifier.padding(vertical = 8.dp))
                        val mainTriee = (mains.getOrNull(i) ?: emptyList())
                            .sortedWith(compareBy({ ordreC[it.couleur] ?: 99 }, { ordreV[it.valeur] ?: 99 }))
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val cardW = maxWidth.value / 13f
                            val cardH = cardW * 2.2f
                            Row(Modifier.fillMaxWidth()) {
                                for (j in 0 until 13) {
                                    val carte = mainTriee.getOrNull(j)
                                    val code = if (carte != null) "${carte.valeur}${carte.couleur}" else null
                                    CardSlotPhoto(code = code, isSelected = false, onClick = {}, widthDp = cardW, heightDp = cardH)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
