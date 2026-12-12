// ÉCRAN : Mouvement — saisie du résultat de la donne en cours
package app.resultatsbridge.screens

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import app.resultatsbridge.client.BoxDetecte
import app.resultatsbridge.client.EncheresDetector
import app.resultatsbridge.client.ReconstructionEncheres
import app.resultatsbridge.client.ResultatReconstruction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.resultatsbridge.common.model.Carte
import app.resultatsbridge.common.model.ContratInfo
import app.resultatsbridge.common.model.DonneDataAEnregistrer
import app.resultatsbridge.common.model.Equipe
import app.resultatsbridge.common.model.Mouvement
import app.resultatsbridge.common.model.ResultatInfo
import app.resultatsbridge.common.model.Tour
import app.resultatsbridge.common.model.TournoiConfig
import app.resultatsbridge.common.ui.components.BoutonRetour
import app.resultatsbridge.common.ui.components.DropdownMenuCouleur
import app.resultatsbridge.common.ui.components.DropdownMenuDeclarant
import app.resultatsbridge.common.ui.components.DropdownMenuEntameCarte
import app.resultatsbridge.common.ui.components.DropdownMenuEntameCouleur
import app.resultatsbridge.common.ui.components.DropdownMenuInsulte
import app.resultatsbridge.common.ui.components.DropdownMenuNiveau
import app.resultatsbridge.common.ui.components.TextSuites
import app.resultatsbridge.common.ui.components.DropdownMenuPlis
import app.resultatsbridge.common.ui.components.DropdownMenuSigne
import app.resultatsbridge.common.utils.calculerPoints

fun normaliserAnnonce(texte: String): String {
    return texte
        .replace("♠", "P")
        .replace("♥", "C")
        .replace("♦", "K")
        .replace("♣", "T")
}

@Composable
fun MouvementScreen(
    equipe: Equipe,
    date: String,
    idTournoi: Int,
    mouvement: Mouvement,
    contratFinal: ContratInfo?,
    aCliqueAfficherMains: MutableState<Boolean>,
    visiteMainsEffectuee: MutableState<Boolean>,
    // Int = version d'écran enchères à ouvrir (1 = ancienne maquette tableau, 2 = nouvelle
    // maquette cartons, 3 = cartons + rotation auto) - 3 boutons côte à côte pour comparer les
    // 3 en situation réelle de jeu (demande de Marco du 30/11/2026).
    onEditEncheres: (Int) -> Unit,
    onDonneSuivante: () -> Unit,
    // 01/12/2026 (demande de Marco) : les boutons Manuel/Photo ne sont plus jamais remplacés par
    // un bouton "Vérification" - ils restent toujours les 2 mêmes boutons (plus simple et plus
    // fiable que l'ancien "bouton unique selon mainsDejaJoueesAilleurs", qui menait en fait vers
    // le même écran de saisie vide dès qu'une équipe précédente avait validé le contrat SANS
    // avoir eu le temps de photographier les cartes). Le paramètre transporte maintenant les
    // mains déjà connues (si une équipe précédente les a réellement saisies) pour PRÉ-REMPLIR
    // l'écran de saisie manuel/photo qui s'ouvre - toujours modifiable ensuite, ce n'est qu'un
    // point de départ.
    onAfficherMains: (List<List<Carte>>?) -> Unit,
    onAfficherMainsPhoto: (List<List<Carte>>?) -> Unit = {},
    onMajContrat: (ContratInfo) -> Unit,
    // 08/12/2026 (demande de Marco), étendu le 12/12/2026 : appelé à CHAQUE fin d'analyse auto des
    // 4 photos d'enchères, lecture unique/légale comprise (avant, seul le cas ambigu/échec était
    // remonté - demande de Marco : "je ne peux pas voir le tableau après les photos" dans le cas
    // normal). Charge à ClientActivity.kt de décider s'il faut aussi naviguer vers
    // VERIFICATION_ENCHERES_PHOTO (ambigu/échec) ou juste mémoriser le résultat pour le bouton
    // "👁" (lecture unique, retour direct à la saisie du contrat).
    onAnalyseEncheresAmbigue: (ResultatReconstruction) -> Unit = {},
    // 12/12/2026 (demande de Marco) : bouton "👁" à côté du contrat affiché, pour rouvrir le
    // tableau des enchères même quand l'analyse a été directe (lecture unique). N'apparaît que si
    // un résultat d'analyse existe encore pour la donne en cours (encheresDisponibles).
    encheresDisponibles: Boolean = false,
    onVoirEncheres: () -> Unit = {},
    // 10/12/2026 : état remonté dans ClientActivity.kt (survit à la navigation vers
    // VERIFICATION_ENCHERES_PHOTO, contrairement à un état local qui serait démonté avec cet écran).
    photosEncheresDebug: List<Triple<String, Bitmap, List<EncheresDetector.Detection>>> = emptyList(),
    onPhotosEncheresAnalysees: (List<Triple<String, Bitmap, List<EncheresDetector.Detection>>>) -> Unit = {},
    onOuvrirPhotosEncheresDebug: () -> Unit = {},
    onEnregistrerDonne: (DonneDataAEnregistrer) -> Unit,
    mainsSelectionnees: State<List<List<Carte>>?>,
    onVerifierMains: (Int) -> Unit,
    // 24/11/2026 (bug signalé par Marco, tournoi par4equ2t21d) : contrairement aux autres types
    // de tournoi, ici les donnes circulent entre les 2 tables AU SEIN DU MÊME mouvement - donc
    // `mouvement` (chargé une seule fois en début de mouvement) peut être périmé dès qu'une autre
    // table enregistre une donne pendant qu'on joue le même mouvement. Vérification fraîche
    // ciblée, appelée juste avant d'ouvrir la saisie manuelle/photo pour pré-remplir les cartes
    // déjà connues (remplace l'ancien verifierMainsDejaJouees qui ne renvoyait qu'un booléen).
    recupererMainsExistantes: suspend (Int) -> List<List<Carte>>? = { null },
    modeJeu: String = "rapide",
    typeTournoi: String = "",
    onQuitter: () -> Unit = {},
    codeArbitre: String? = null
) {
    val afficherEncheres = modeJeu != "rapide"
    val afficherMains    = modeJeu == "encheres_mains"

    val indexDonneAJouer = mouvement.indexDonneAJouer
        .coerceIn(0, (mouvement.donnes.size - 1).coerceAtLeast(0))
    val donneEnCours       = mouvement.donnes.getOrNull(indexDonneAJouer)
    val numeroDonneEnCours = donneEnCours?.numero
    if (mouvement.indexDonneAJouer != indexDonneAJouer) {
        Log.w("MouvementScreen", "⚠️ indexDonneAJouer=${mouvement.indexDonneAJouer} hors limites → clampé à $indexDonneAJouer")
    }
    Log.i("MouvementScreen", "indexDonneAJouer : $indexDonneAJouer , donneEnCours?.numero : $numeroDonneEnCours | modeJeu=$modeJeu")

    val scrollState = rememberScrollState()
    val scope       = rememberCoroutineScope()
    val context     = LocalContext.current

    // 06/12/2026 (demande de Marco) : collecte de photos des cartons d'enchères pendant les
    // vrais tournois, pour alimenter le dataset Roboflow "Enchères". Rafale de 4 photos dans
    // l'ordre réel de parole (donneur puis suivants, même fonction ordreEncheresDepuisDonneur
    // que EncheresParJoueurScreen.kt), puis retour direct à cet écran - indépendant de la saisie
    // manuelle du contrat.
    // 08/12/2026 (demande de Marco) : une fois les 4 photos prises, analyse automatique
    // (EncheresDetector + ReconstructionEncheres) - si une seule lecture légale est trouvée, le
    // contrat est rempli directement (onMajContrat) ; sinon onAnalyseEncheresAmbigue signale le
    // résultat incertain pour vérification manuelle (voir VerificationEncheresPhotoScreen.kt).
    var photoEncheresOuverte      by remember { mutableStateOf(false) }
    var indexJoueurPhotoEncheres  by remember { mutableStateOf(0) }
    var fichierPhotoEncheres      by remember { mutableStateOf<File?>(null) }
    var analyseEncheresEnCours    by remember { mutableStateOf(false) }
    val bitmapsPhotosEncheres     = remember { mutableStateListOf<Pair<String, Bitmap>>() }
    var encheresDetector          by remember { mutableStateOf<EncheresDetector?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            encheresDetector?.close()
        }
    }
    val ordreJoueursEncheres = remember(donneEnCours?.donneur) {
        ordreEncheresDepuisDonneur(donneEnCours?.donneur ?: "N")
    }
    val nomsCompletsEncheres = mapOf("N" to "Nord", "E" to "Est", "S" to "Sud", "O" to "Ouest")

    // Décodage redimensionné (le modèle redimensionne de toute façon à 640x480, pas besoin de
    // garder la pleine résolution capteur en mémoire pour les 4 photos à la fois).
    // 10/12/2026 (précision de Marco) : contrairement au dataset cartes (toutes les photos
    // tournées de 90° par Marco avant import, d'où la calibration par téléphone dans
    // AffichageMainsScreen.kt), le dataset "Enchères" a été transmis à Roboflow TEL QUEL, sans
    // aucune rotation manuelle - la version a donc été générée avec les photos dans leur
    // orientation EXIF d'origine. Il faut donc une rotation EXIF standard (pas la calibration
    // cards) : orientation=6 → 90°, 3 → 180°, 8 → 270°, sinon 0° - exactement ce que fait
    // l'auto-orient de Roboflow à l'upload.
    fun decoderBitmapRedimensionne(file: File, maxDim: Int = 960): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var inSampleSize = 1
        while (bounds.outWidth / inSampleSize > maxDim || bounds.outHeight / inSampleSize > maxDim) {
            inSampleSize *= 2
        }
        val options = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }
        val degres = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
        Log.i("EncheresPhoto", "EXIF orientation=$orientation → rotation $degres°")
        if (degres == 0) return bmp
        val matrix = Matrix().apply { postRotate(degres.toFloat()) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
    }

    // Contrairement aux photos de mains (debug uniquement, voir sauvegarderPhotoEnGalerie dans
    // AffichageMainsScreen.kt), ces photos doivent être conservées en RELEASE aussi : c'est le
    // but même de la fonctionnalité (collecter de vraies photos pendant de vrais tournois joués
    // avec l'APK publié, pas seulement pendant les tests de développement).
    fun sauvegarderPhotoEncheresEnGalerie(file: File, nomFichier: String) {
        try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, nomFichier)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ResultatsBridge/Encheres")
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
            }
        } catch (_: Exception) { /* ignoré volontairement : une photo ratée ne doit pas bloquer le tournoi */ }
        file.delete()
    }

    val permLauncherPhotoEncheres = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            // 10/12/2026 : bug trouvé via les logs (Marco : "colonne OUEST vide" + "N" en double) -
            // une rafale annulée/ratée en cours de route (ex. "Annuler") laissait les photos déjà
            // prises dans bitmapsPhotosEncheres ; la rafale suivante s'ajoutait à la suite au lieu
            // de repartir de zéro, décalant tous les sièges d'une position.
            bitmapsPhotosEncheres.forEach { (_, bmp) -> bmp.recycle() }
            bitmapsPhotosEncheres.clear()
            indexJoueurPhotoEncheres = 0
            fichierPhotoEncheres = File.createTempFile("bridge_encheres_", ".jpg", context.cacheDir)
            photoEncheresOuverte = true
        }
    }
    // Même correctif que PhotoSaisieContent/AffichageMainsScreen (bug Huawei WRITE_EXTERNAL_STORAGE).
    val permissionStockageLauncherEncheres = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT <= 28 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionStockageLauncherEncheres.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    fun lancerPhotosEncheres() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permLauncherPhotoEncheres.launch(Manifest.permission.CAMERA); return
        }
        bitmapsPhotosEncheres.forEach { (_, bmp) -> bmp.recycle() }
        bitmapsPhotosEncheres.clear()
        indexJoueurPhotoEncheres = 0
        fichierPhotoEncheres = File.createTempFile("bridge_encheres_", ".jpg", context.cacheDir)
        photoEncheresOuverte = true
    }

    val aCliqueSurSigne         = remember { mutableStateOf(false) }
    val aCliqueSurPlis          = remember { mutableStateOf(false) }
    val aCliqueSurEntameCarte   = remember { mutableStateOf(false) }
    val aCliqueSurEntameCouleur = remember { mutableStateOf(false) }

    val aCliqueAfficherResultats = remember(contratFinal) {
        mutableStateOf(
            contratFinal != null &&
                    contratFinal.entameCarte.isNotEmpty() &&
                    contratFinal.entameCouleur.isNotEmpty()
        )
    }

    val contratState = remember(key1 = contratFinal) {
        mutableStateOf(
            contratFinal ?: ContratInfo(
                niveau = 0, couleur = "", insulte = "",
                declarant = "", entameCarte = "", entameCouleur = ""
            )
        )
    }

    val resultat = remember(contratFinal) {
        mutableStateOf(
            ResultatInfo(
                signe = contratFinal?.signe ?: "=",
                plis = contratFinal?.plis ?: 0,
                points = contratFinal?.points ?: 0
            )
        )
    }

    Log.i("MouvementScreen", "État actuel - Signe cliqué: ${aCliqueSurSigne.value}, " +
            "aCliqueSurPlis: ${aCliqueSurPlis.value}, " +
            "aCliqueSurEntameCouleur: ${aCliqueSurEntameCouleur.value}, " +
            "aCliqueSurEntameCarte: ${aCliqueSurEntameCarte.value}, " +
            "aCliqueAfficherMains: ${aCliqueAfficherMains.value}, " +
            "VisiteMains: $visiteMainsEffectuee")

    val fondActif   = MaterialTheme.colorScheme.surface
    val fondInactif = Color(0xFFAAAAAA)

    // Aucun verrouillage : le joueur peut toujours corriger contrat, entame et résultat

    val contratComplet by remember {
        derivedStateOf {
            contratState.value.niveau != 0 &&
                    contratState.value.couleur.isNotEmpty() &&
                    contratState.value.declarant.isNotEmpty()
        }
    }

    var showAlerteMainsManquantes by remember { mutableStateOf(false) }
    var showDialogQuitter         by remember { mutableStateOf(false) }
    var showConfirmDialog         by remember { mutableStateOf(false) }
    var showDialogArbitre         by remember { mutableStateOf(false) }
    var codeArbitreSaisi          by remember { mutableStateOf("") }
    var erreurCodeArbitre         by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(
        aCliqueSurEntameCarte.value, aCliqueSurEntameCouleur.value,
        aCliqueAfficherMains.value, visiteMainsEffectuee, aCliqueAfficherResultats.value
    ) {
        if (aCliqueSurEntameCarte.value || aCliqueSurEntameCouleur.value || visiteMainsEffectuee.value ||
            aCliqueAfficherResultats.value
        ) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    val executerEnvoi = {
        Log.i("MouvementScreen", "📤 ENVOI : Signe=${resultat.value.signe}, Plis=${resultat.value.plis}")
        Log.i("MouvementScreen", "📤 contratFinal=${contratFinal?.niveau}${contratFinal?.couleur} historique=${contratFinal?.historique?.size ?: "null"} éléments")
        Log.i("MouvementScreen", "📤 contratState historique=${contratState.value.historique?.size ?: "null"} éléments")
        Log.i("MouvementScreen", "📤 contratState historique contenu=${contratState.value.historique}")
        val historiqueNormalise =
            contratState.value.historique
                ?.map { Tour(it.joueur, normaliserAnnonce(it.annonce)) }
                ?: emptyList()
        Log.i("MouvementScreen", "📤 historiqueNormalise=${historiqueNormalise.size} éléments : $historiqueNormalise")
        val contratNormalise     = normaliserAnnonce("${contratState.value.niveau}${contratState.value.couleur}${contratState.value.insulte}")
        val carteEntameNormalise = normaliserAnnonce("${contratState.value.entameCarte}${contratState.value.entameCouleur}")
        onEnregistrerDonne(
            DonneDataAEnregistrer(
                contrat = contratNormalise,
                declarant = contratState.value.declarant,
                signe = resultat.value.signe,
                points = resultat.value.points,
                plis = resultat.value.plis,
                carteEntame = carteEntameNormalise,
                numeroDonne = donneEnCours?.numero ?: 0,
                indexDonneJouee = indexDonneAJouer,
                mvntNumero = mouvement.mvntNumero,
                equipeNS = mouvement.equipeNS,
                equipeEO = mouvement.equipeEO,
                numeroTable = mouvement.tableNumero,
                historique = historiqueNormalise,
                mains = null
            )
        )
    }

    val entameDisponible = contratState.value.entameCarte.isNotEmpty() && contratState.value.entameCouleur.isNotEmpty()
    // 12/12/2026 (demande de Marco) : si les mains de cette donne sont déjà connues (saisies
    // par une équipe précédente), le bouton Valider doit apparaître dès que les résultats sont
    // affichés, en plus des boutons "Mains manuel"/"Mains photo" - pas besoin d'y cliquer pour
    // pouvoir valider. Mais il faut quand même d'abord avoir cliqué "Résultats ?".
    val mainsDejaConnues = donneEnCours?.mains?.let { it.size == 4 && it.all { m -> m.size == 13 } } == true
    val donneButtonVisible = when (modeJeu) {
        "encheres_mains" -> aCliqueAfficherResultats.value && (visiteMainsEffectuee.value || mainsDejaConnues)
        else             -> aCliqueAfficherResultats.value && entameDisponible
    }

    if (showDialogQuitter) {
        AlertDialog(
            onDismissRequest = { showDialogQuitter = false },
            title   = { Text("Quitter la saisie ?") },
            text    = { Text("Vous allez revenir au choix d'équipe. La saisie en cours sera perdue.") },
            confirmButton = {
                TextButton(onClick = { showDialogQuitter = false; onQuitter() }) {
                    Text("Retour au choix d'équipe")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialogQuitter = false }) { Text("Annuler") }
            }
        )
    }

    if (showDialogArbitre) {
        AlertDialog(
            onDismissRequest = {
                showDialogArbitre = false; codeArbitreSaisi = ""; erreurCodeArbitre = null
            },
            title = { Text("Appeler l'arbitre", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Cette donne sera marquée en erreur : chaque équipe recevra sa " +
                                "moyenne individuelle au lieu d'un score réel. Vous allez pouvoir jouer " +
                                "la donne suivante. Code arbitre requis pour confirmer."
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = codeArbitreSaisi,
                        onValueChange = { codeArbitreSaisi = it; erreurCodeArbitre = null },
                        label = { Text("Code arbitre") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    erreurCodeArbitre?.let {
                        Text(it, color = Color.Red, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (codeArbitre != null && codeArbitreSaisi == codeArbitre) {
                        showDialogArbitre = false
                        codeArbitreSaisi = ""
                        onEnregistrerDonne(
                            DonneDataAEnregistrer(
                                contrat = "0",
                                declarant = "",
                                signe = "=",
                                points = 0,
                                plis = 0,
                                carteEntame = "",
                                numeroDonne = donneEnCours?.numero ?: 0,
                                indexDonneJouee = indexDonneAJouer,
                                mvntNumero = mouvement.mvntNumero,
                                equipeNS = mouvement.equipeNS,
                                equipeEO = mouvement.equipeEO,
                                numeroTable = mouvement.tableNumero,
                                historique = emptyList(),
                                mains = null,
                                enErreurArbitre = true
                            )
                        )
                    } else {
                        erreurCodeArbitre = "Code incorrect"
                    }
                }) { Text("Confirmer") }
            },
            dismissButton = {
                androidx.compose.material3.OutlinedButton(onClick = {
                    showDialogArbitre = false; codeArbitreSaisi = ""; erreurCodeArbitre = null
                }) { Text("Annuler") }
            }
        )
    }

    if (showAlerteMainsManquantes) {
        AlertDialog(
            onDismissRequest = { showAlerteMainsManquantes = false },
            title   = { Text("Mains non saisies") },
            text    = { Text("Vous n'avez pas enregistré les mains pour cette donne. Voulez-vous continuer sans les mains ou retourner les saisir ?") },
            confirmButton = {
                TextButton(onClick = { showAlerteMainsManquantes = false; executerEnvoi() }) { Text("Continuer sans mains") }
            },
            dismissButton = {
                TextButton(onClick = { showAlerteMainsManquantes = false }) { Text("Saisir les mains") }
            }
        )
    }

    if (showConfirmDialog) {
        val c = contratState.value
        val r = resultat.value
        // 25/10/2026 : Contrat/Résultat/Points raccourcis et agrandis sur les parties
        // qui comptent (demande Marco) - le reste (labels "Contrat :", "par", etc.)
        // garde une taille normale pour faire ressortir l'essentiel.
        val resultatCourt = if (r.signe == "=") "=" else "${r.signe}${r.plis}"
        val campGagnantDialog = if (c.declarant.isEmpty() || r.points == 9999) ""
        else if (r.signe == "-") { if (c.declarant == "Nord" || c.declarant == "Sud") "EO" else "NS" }
        else { if (c.declarant == "Nord" || c.declarant == "Sud") "NS" else "EO" }
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = { Text("Vérifier avant de valider", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Donne N° ${donneEnCours?.numero ?: "?"}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    HorizontalDivider()
                    if (c.niveau == 0) {
                        Text("Contrat : Passe Général", fontSize = 14.sp)
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Contrat : ", fontSize = 14.sp)
                            Text("${c.niveau}", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                            TextSuites(
                                text = "${c.couleur}${if (c.insulte.isNotEmpty()) " ${c.insulte}" else ""}",
                                fontSize = 22.sp,
                                symbolFontSize = 22.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(" par ", fontSize = 14.sp)
                            Text(c.declarant, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Résultat : ", fontSize = 14.sp)
                        Text(resultatCourt, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                    if (c.entameCarte.isNotEmpty()) TextSuites("Entame : ${c.entameCarte}${c.entameCouleur}", fontSize = 14.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Points ", fontSize = 14.sp)
                        Text(campGagnantDialog, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(" : ", fontSize = 14.sp)
                        Text(if (r.points == 9999) "—" else r.points.toString(), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    showConfirmDialog = false
                    val mainsAbsentes = afficherMains && donneEnCours?.mains == null && mainsSelectionnees.value == null
                    if (mainsAbsentes) showAlerteMainsManquantes = true else executerEnvoi()
                }) { Text("✅ Confirmer") }
            },
            dismissButton = {
                androidx.compose.material3.OutlinedButton(
                    onClick = { showConfirmDialog = false }
                ) { Text("✏️ Corriger") }
            }
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize()) {

        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(scrollState).padding(2.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Card(
                modifier  = Modifier.fillMaxWidth(),
                colors    = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    // Saut Mitchell : mvntNumero > nbreTables/2 ET nbreTables pair
                    val aSaute = TournoiConfig.NBRE_TABLES > 0 &&
                            TournoiConfig.NBRE_TABLES % 2 == 0 &&
                            mouvement.mvntNumero > TournoiConfig.NBRE_TABLES / 2

                    // 25/10/2026 : même technique de mesure réelle + échelle que la ligne
                    // "Donne N°/Donneur/Vulnérable" plus bas, pour rester sur une seule ligne
                    // quel que soit le nombre de chiffres (table, équipes, donnes partagées).
                    val tailleLabelGros  = 16f
                    val tailleNumeroGros = 32f
                    val colorPrimaire  = MaterialTheme.colorScheme.primary
                    val colorOnSurface = MaterialTheme.colorScheme.onSurface
                    val colorVariant   = MaterialTheme.colorScheme.onSurfaceVariant

                    fun texteRondeTable(echelle: Float) = buildAnnotatedString {
                        withStyle(SpanStyle(fontSize = (tailleLabelGros * echelle).sp, fontWeight = FontWeight.Bold, color = colorPrimaire)) {
                            append("Ronde ${mouvement.mvntNumero}")
                        }
                        withStyle(SpanStyle(fontSize = (tailleLabelGros * echelle).sp, color = colorOnSurface)) {
                            append("   Table ")
                        }
                        withStyle(SpanStyle(fontSize = (tailleNumeroGros * echelle).sp, fontWeight = FontWeight.Bold, color = if (aSaute) Color.Red else colorPrimaire)) {
                            append("${mouvement.tableNumero}")
                        }
                        withStyle(SpanStyle(fontSize = (tailleLabelGros * echelle).sp, color = colorOnSurface)) {
                            append("   Éq. ")
                        }
                        withStyle(SpanStyle(fontSize = (tailleNumeroGros * echelle).sp, fontWeight = FontWeight.Bold, color = colorPrimaire)) {
                            append("${mouvement.equipeNS}")
                        }
                        withStyle(SpanStyle(fontSize = (tailleLabelGros * echelle).sp, color = colorOnSurface)) {
                            append(" NS")
                        }
                        withStyle(SpanStyle(fontSize = (tailleLabelGros * echelle).sp, color = colorOnSurface)) {
                            append(" -  Éq. ")
                        }
                        withStyle(SpanStyle(fontSize = (tailleNumeroGros * echelle).sp, fontWeight = FontWeight.Bold, color = colorPrimaire)) {
                            append("${mouvement.equipeEO}")
                        }
                        withStyle(SpanStyle(fontSize = (tailleLabelGros * echelle).sp, color = colorOnSurface)) {
                            append(" EO")
                        }
                    }

                    val densiteRonde  = LocalDensity.current
                    val mesureurRonde = rememberTextMeasurer()
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val largeurDispoPx   = with(densiteRonde) { maxWidth.toPx() }
                        val largeurMesureePx = mesureurRonde.measure(texteRondeTable(1f)).size.width
                        val echelleRonde     = (largeurDispoPx / largeurMesureePx).coerceAtMost(1f)
                        Text(
                            text      = texteRondeTable(echelleRonde),
                            modifier  = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                            maxLines  = 1
                        )
                    }

                    val tailleNumeroDonnes = 28f

                    // 29/10/2026 (demande de Marco) : avec 7 donnes (dont des
                    // numéros à 2 chiffres), forcer une seule ligne en réduisant
                    // l'échelle pouvait rendre le texte illisible, voire tronqué.
                    // Retour à un texte normal, de taille fixe, qui passe sur une
                    // 2e ligne tout seul si la place manque (maxLines=2) — on est
                    // ainsi certain de toujours voir les 7 numéros, lisibles.
                    val texteDonnesListe = buildAnnotatedString {
                        withStyle(SpanStyle(fontSize = tailleLabelGros.sp, color = colorVariant)) {
                            append("Donnes : N° ")
                        }
                        mouvement.donnes.forEachIndexed { index, donne ->
                            if (index > 0) {
                                withStyle(SpanStyle(fontSize = tailleNumeroDonnes.sp, fontWeight = FontWeight.Bold, color = colorVariant)) {
                                    append(", ")
                                }
                            }
                            withStyle(SpanStyle(fontSize = tailleNumeroDonnes.sp, fontWeight = FontWeight.Bold, color = colorVariant)) {
                                append("${donne.numero}")
                            }
                        }
                    }
                    Text(
                        text      = texteDonnesListe,
                        modifier  = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                        maxLines  = 2
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    // ── Alerte partage de donnes T1/TN en MitchellGuéridon sans relais ─────
                    val nbreTables = TournoiConfig.NBRE_TABLES
                    val estGueridon = typeTournoi == "MitchellGueridon"
                    val sansRelais = TournoiConfig.EQUIPE_RELAIS == null
                    if (estGueridon && sansRelais && nbreTables > 0 &&
                        (mouvement.tableNumero == 1 || mouvement.tableNumero == nbreTables)
                    ) {
                        val numeros = mouvement.donnes.map { it.numero }
                        val tablePartenaire = if (mouvement.tableNumero == 1) nbreTables else 1
                        val listeDonnes = numeros.joinToString(", ") { "N°$it" }
                        Surface(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            color = Color(0xFFFFF9C4),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = Color(0xFFFF8F00),
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = " ! Donnes $listeDonnes partagées avec table $tablePartenaire",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFFC0202),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    if (donneEnCours != null) {
                        // 25/10/2026 : taille calculée par mesure réelle du texte, pas devinée
                        // (demande de Marco) - on construit le texte à une taille de référence
                        // (tailleLabel/tailleNumero/tailleValeur ci-dessous, mêmes proportions
                        // que les styles Material d'origine), on mesure sa largeur réelle avec
                        // TextMeasurer, puis on calcule l'échelle exacte qui le fait tenir dans
                        // la largeur disponible (BoxWithConstraints) - jamais plus, jamais moins
                        // que nécessaire, quel que soit le nombre de chiffres de la donne (2 vs
                        // 29) ou la longueur de Donneur/Vulnérable (S vs EO). La différence de
                        // taille label/numéro/valeur reste toujours dans les mêmes proportions
                        // puisque les 3 tailles de référence sont multipliées par la même échelle.
                        val tailleLabelRef  = 14f
                        val tailleNumeroRef = 30f
                        val tailleValeurRef = 26f

                        fun texteDonne(echelle: Float) = buildAnnotatedString {
                            withStyle(SpanStyle(fontSize = (tailleLabelRef * echelle).sp, fontWeight = FontWeight.Bold, color = Color(0xFFFC0202))) {
                                append("Donne N°")
                            }
                            withStyle(SpanStyle(fontSize = (tailleNumeroRef * echelle).sp, fontWeight = FontWeight.Bold, color = Color(0xFFFC0202))) {
                                append("${donneEnCours.numero} ")
                            }
                            withStyle(SpanStyle(fontSize = (tailleLabelRef * echelle).sp)) {
                                append("Donneur:")
                            }
                            withStyle(SpanStyle(fontSize = (tailleValeurRef * echelle).sp, fontWeight = FontWeight.Bold)) {
                                append(" ${donneEnCours.donneur} ")
                            }
                            withStyle(SpanStyle(fontSize = (tailleLabelRef * echelle).sp)) {
                                append("Vulnérable:")
                            }
                            withStyle(SpanStyle(fontSize = (tailleValeurRef * echelle).sp, fontWeight = FontWeight.Bold)) {
                                append(" ${donneEnCours.vulnerable}")
                            }
                        }

                        val density      = LocalDensity.current
                        val textMeasurer = rememberTextMeasurer()
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val largeurDispoPx    = with(density) { maxWidth.toPx() }
                            val largeurMesureePx  = textMeasurer.measure(texteDonne(1f)).size.width
                            val echelle           = (largeurDispoPx / largeurMesureePx).coerceAtMost(1f)
                            Text(
                                text      = texteDonne(echelle),
                                modifier  = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                                maxLines  = 1
                            )
                        }
                    } else {
                        Text(text = "⚠️ Donne introuvable (index=${mouvement.indexDonneAJouer}/${mouvement.donnes.size})", style = MaterialTheme.typography.bodySmall, color = Color.Red, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    }
                }
            }

            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val contrat         = contratState.value
                val contratEstSaisi = (contrat.niveau != 0) || !(contrat.historique.isNullOrEmpty())

                if (afficherEncheres) {
                    // 04/12/2026 (demande de Marco) : les 3 maquettes comparées en situation
                    // réelle - v2 (cartons) et v3 (cartons + rotation auto) désactivées : v3
                    // s'est révélée impraticable à remplir pendant le jeu, v2 perturbe quand
                    // l'orientation de l'écran est opposée à la position réelle du marqueur à
                    // table. Code de EncheresCartonScreen.kt/EncheresCartonAutoScreen.kt
                    // volontairement conservé (pas supprimé) si le sujet revient un jour -
                    // simplement plus accessible depuis cet écran. Seule v1 (ancien tableau,
                    // EncheresParJoueurScreen.kt) reste utilisée.
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onEditEncheres(1) }, modifier = Modifier.weight(1f)) {
                            Text("✏️ Enchères")
                        }
                        // 06/12/2026 (demande de Marco) : bouton séparé, indépendant de la saisie
                        // manuelle du contrat - juste la collecte de photos pour le dataset.
                        Button(
                            onClick = { lancerPhotosEncheres() },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B5E20))
                        ) {
                            Text("📷  Photos enchères", textAlign = TextAlign.Center, fontSize = 13.sp, maxLines = 1)
                        }
                    }
                    if (analyseEncheresEnCours) {
                        Text(
                            text = "Analyse des enchères en cours…",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            textAlign = TextAlign.Center
                        )
                    }
                }
                if (!contratEstSaisi && !afficherEncheres) {
                    Text(
                        text = "Inscrire le contrat final ici :",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                        textAlign = TextAlign.Center
                    )
                } else if (contratEstSaisi) {
                    val symCouleur = when (contrat.couleur.uppercase()) {
                        "PIQUE", "P"        -> "♠"
                        "COEUR", "C"        -> "♥"
                        "CARREAU", "K"      -> "♦"
                        "TREFLE", "TRÈFLE", "T" -> "♣"
                        else                -> contrat.couleur  // SA ou déjà symbole
                    }
                    val libelle = if (contrat.niveau == 0) "Passe Général"
                    else "${contrat.niveau}$symCouleur" +
                            (if (contrat.insulte == "X") " X" else if (contrat.insulte == "XX") " XX" else "") +
                            " par ${contrat.declarant}"
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextSuites(
                            text = "Contrat : $libelle",
                            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        // 12/12/2026 (demande de Marco) : revoir le tableau des enchères même
                        // après une analyse directe (lecture unique), qui ne l'affichait jamais.
                        // 3ème passe le même jour : regroupé dans un bouton, même style que
                        // "Tout ressaisir manuellement" sur VerificationEncheresPhotoScreen.kt.
                        if (encheresDisponibles) {
                            Surface(
                                onClick = onVoirEncheres,
                                color = Color(0xFF00897B),
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier.padding(start = 10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(text = "👁", fontSize = 20.sp, color = Color.White)
                                    Text(
                                        text = "Les enchères",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        modifier = Modifier.padding(start = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Column(modifier = Modifier.width(52.dp)) {
                            Text("Niveau", style = MaterialTheme.typography.labelSmall)
                            Box(modifier = Modifier.width(52.dp).height(44.dp)) {
                                DropdownMenuNiveau(
                                    selected = contratState.value.niveau,
                                    onSelect = {
                                        contratState.value = contratState.value.copy(niveau = it)
                                    },
                                    isEnabled = true,
                                    backgroundColor = fondActif
                                )
                            }
                        }
                        Column(modifier = Modifier.width(58.dp)) {
                            Text("Couleur", style = MaterialTheme.typography.labelSmall)
                            Box(modifier = Modifier.width(58.dp).height(44.dp)) {
                                DropdownMenuCouleur(
                                    selected = contratState.value.couleur,
                                    onSelect = {
                                        contratState.value = contratState.value.copy(couleur = it)
                                    },
                                    isEnabled = true,
                                    backgroundColor = fondActif
                                )
                            }
                        }
                        Column(modifier = Modifier.width(58.dp)) {
                            Text("Insulte", style = MaterialTheme.typography.labelSmall)
                            Box(modifier = Modifier.width(58.dp).height(44.dp)) {
                                DropdownMenuInsulte(
                                    selected = contratState.value.insulte,
                                    onSelect = {
                                        contratState.value = contratState.value.copy(insulte = it)
                                    },
                                    isEnabled = true,
                                    backgroundColor = fondActif
                                )
                            }
                        }
                        Column(modifier = Modifier.width(74.dp)) {
                            Text("Déclarant", style = MaterialTheme.typography.labelSmall)
                            Box(modifier = Modifier.width(74.dp).height(44.dp)) {
                                DropdownMenuDeclarant(
                                    selected = contratState.value.declarant,
                                    onSelect = {
                                        contratState.value = contratState.value.copy(declarant = it)
                                    },
                                    isEnabled = true,
                                    backgroundColor = fondActif
                                )
                            }
                        }
                    }
                }

                if (contratComplet) {
                    Spacer(Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "Carte d'Entame :", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(end = 12.dp))
                        Column(modifier = Modifier.padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Carte", style = MaterialTheme.typography.labelSmall)
                            Box(modifier = Modifier.width(66.dp).height(48.dp)) {
                                DropdownMenuEntameCarte(
                                    selected = contratState.value.entameCarte,
                                    onSelect = {
                                        aCliqueSurEntameCarte.value = true; contratState.value =
                                        contratState.value.copy(entameCarte = it)
                                    },
                                    isEnabled = true,
                                    backgroundColor = fondActif
                                )
                            }
                        }
                        Column(modifier = Modifier.padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Couleur", style = MaterialTheme.typography.labelSmall)
                            Box(modifier = Modifier.width(66.dp).height(48.dp)) {
                                DropdownMenuEntameCouleur(
                                    selected = contratState.value.entameCouleur,
                                    onSelect = {
                                        aCliqueSurEntameCouleur.value = true; contratState.value =
                                        contratState.value.copy(entameCouleur = it)
                                    },
                                    isEnabled = true,
                                    backgroundColor = fondActif
                                )
                            }
                        }
                    }

                    val entameComplete = contratState.value.entameCarte.isNotEmpty() && contratState.value.entameCouleur.isNotEmpty()

                    if (entameComplete) {
                        Spacer(Modifier.height(6.dp))
                        if (!aCliqueAfficherResultats.value) {
                            Button(onClick = { aCliqueAfficherResultats.value = true }, modifier = Modifier.fillMaxWidth()) { Text("Résultats ?") }
                        } else {
                            val incoherent  = (resultat.value.signe == "=" && resultat.value.plis != 0) || (resultat.value.signe != "=" && resultat.value.plis == 0)
                            val pointsColor = if (incoherent) Color.Red else MaterialTheme.colorScheme.primary
                            val pointsText  = if (resultat.value.points == 9999) "" else resultat.value.points.toString()

                            Text("Ajustez le Résultat ci-dessous:", style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(8.dp))

                            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Box(modifier = Modifier.width(60.dp).height(44.dp)) {
                                        DropdownMenuSigne(
                                            selected = resultat.value.signe,
                                            plis = resultat.value.plis,
                                            onSelect = {
                                                aCliqueSurSigne.value = true; resultat.value =
                                                resultat.value.copy(signe = it)
                                            },
                                            isEnabled = true,
                                            backgroundColor = fondActif
                                        )
                                    }
                                    Box(modifier = Modifier.width(60.dp).height(44.dp)) {
                                        DropdownMenuPlis(
                                            selected = resultat.value.plis,
                                            niveauContrat = contratState.value.niveau,
                                            signe = resultat.value.signe,
                                            onSelect = {
                                                aCliqueSurPlis.value = true; resultat.value =
                                                resultat.value.copy(plis = it)
                                            },
                                            isEnabled = true,
                                            backgroundColor = fondActif
                                        )
                                    }
                                    val campGagnant = remember(resultat.value.signe, contratState.value.declarant) {
                                        val d = contratState.value.declarant; val s = resultat.value.signe
                                        if (d.isEmpty() || resultat.value.points == 9999) ""
                                        else if (s == "-") { if (d == "Nord" || d == "Sud") "E/O" else "N/S" }
                                        else { if (d == "Nord" || d == "Sud") "N/S" else "E/O" }
                                    }
                                    Box(modifier = Modifier.width(84.dp).height(44.dp).background(color = fondInactif, shape = RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                                        Text(campGagnant, style = MaterialTheme.typography.titleMedium, color = Color.Black)
                                    }
                                    Box(modifier = Modifier.width(140.dp).height(44.dp).background(color = fondInactif, shape = RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                                        Text(pointsText, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = pointsColor)
                                    }
                                }
                            }

                            LaunchedEffect(
                                contratState.value.niveau, contratState.value.couleur,
                                contratState.value.insulte, contratState.value.declarant,
                                contratState.value.entameCarte, contratState.value.entameCouleur,
                                resultat.value.signe, resultat.value.plis
                            ) {
                                val signe      = resultat.value.signe
                                val plis       = resultat.value.plis
                                val niveau     = contratState.value.niveau
                                val couleur    = contratState.value.couleur
                                val insulte    = contratState.value.insulte
                                val declarant  = contratState.value.declarant
                                val vulnerable = donneEnCours?.vulnerable ?: "Pers"
                                val pts = if (niveau > 0 && couleur.isNotEmpty() && declarant.isNotEmpty() &&
                                    ((signe == "=" && plis == 0) || (signe != "=" && plis != 0))
                                ) calculerPoints(
                                    insulte,
                                    couleur,
                                    vulnerable,
                                    declarant,
                                    niveau,
                                    signe,
                                    plis
                                )
                                else 9999
                                resultat.value = resultat.value.copy(points = pts)

                                val historiqueAConserver = contratFinal?.historique
                                    ?: contratState.value.historique

                                onMajContrat(contratState.value.copy(
                                    signe      = signe,
                                    plis       = plis,
                                    points     = pts,
                                    historique = historiqueAConserver
                                ))
                            }
                        }
                    }
                }
            }
        }

        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 12/12/2026 (demande de Marco) : boutons "Mains manuel"/"Mains photo" et bouton
            // Valider sortis de la zone qui défile - toujours visibles ensemble dans la barre
            // fixe en bas, sans avoir besoin de scroller (notamment quand les mains sont déjà
            // connues : les 2 boutons mains restent affichés en même temps que Valider).
            if (contratComplet && entameDisponible && aCliqueAfficherResultats.value &&
                afficherMains && !aCliqueAfficherMains.value
            ) {
                val saveContrat = {
                    val contratActuel = (contratFinal ?: contratState.value).copy(
                        niveau = contratState.value.niveau, couleur = contratState.value.couleur,
                        declarant = contratState.value.declarant, insulte = contratState.value.insulte,
                        entameCarte = contratState.value.entameCarte, entameCouleur = contratState.value.entameCouleur,
                        historique = (contratFinal?.historique ?: contratState.value.historique),
                        signe = resultat.value.signe, plis = resultat.value.plis, points = resultat.value.points
                    )
                    onMajContrat(contratActuel)
                    aCliqueAfficherMains.value = true
                }
                // 01/12/2026 (demande de Marco) : toujours les 2 mêmes boutons, jamais
                // remplacés par un bouton "Vérification" - au clic, on récupère les
                // mains déjà connues (si une équipe précédente a vraiment réussi à les
                // saisir) pour pré-remplir l'écran qui s'ouvre, qui reste de toute façon
                // toujours modifiable.
                val mainsConnuesLocal = donneEnCours?.mains
                    ?.takeIf { it.size == 4 && it.all { m -> m.size == 13 } }
                    ?.map { codes -> codes.map { Carte.fromCode(it) } }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(modifier = Modifier.weight(1f), onClick = {
                        saveContrat()
                        scope.launch {
                            val mains = mainsConnuesLocal
                                ?: numeroDonneEnCours?.let { recupererMainsExistantes(it) }
                            onAfficherMains(mains)
                        }
                    }) {
                        Text("✏️ Mains manuel", textAlign = TextAlign.Center, fontSize = 13.sp, maxLines = 1)
                    }
                    Button(modifier = Modifier.weight(1f), onClick = {
                        saveContrat()
                        scope.launch {
                            val mains = mainsConnuesLocal
                                ?: numeroDonneEnCours?.let { recupererMainsExistantes(it) }
                            onAfficherMainsPhoto(mains)
                        }
                    }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B5E20))) {
                        Text("📷 Mains photo", textAlign = TextAlign.Center, fontSize = 13.sp, maxLines = 1)
                    }
                }
            }
            if (donneButtonVisible) {
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    // 24/11/2026 (bug signalé par Marco) : un résultat incohérent (ex. "+0")
                    // tombe sur le sentinel points=9999 et s'affichait déjà en rouge, mais
                    // rien n'empêchait de Valider quand même - désormais bloqué ici.
                    enabled = resultat.value.points != 9999,
                    onClick = {
                        showConfirmDialog = true
                    }
                ) { Text("Valider") }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (afficherMains && donneEnCours != null) {
                    Surface(modifier = Modifier.weight(1f), color = Color(0xFF2196F3).copy(alpha = 0.1f), shape = RoundedCornerShape(8.dp)) {
                        Button(
                            onClick = { onVerifierMains(donneEnCours.numero) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF6B6B))
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(imageVector = Icons.Default.Warning, contentDescription = "Attention", tint = Color.Yellow, modifier = Modifier.size(16.dp))
                                    Text(text = "Vérifier les mains", fontSize = 11.sp, maxLines = 1)
                                }
                                Text(text = "(seulement si erreur)", fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 1)
                            }
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                if (codeArbitre != null) {
                    Surface(modifier = Modifier.weight(1f), color = Color(0xFFFF6B6B).copy(alpha = 0.1f), shape = RoundedCornerShape(8.dp)) {
                        Button(
                            onClick = { showDialogArbitre = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF6B6B))
                        ) {
                            Text(text = "🧑‍⚖️ Arbitre \n (donne non jouable)", fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 2)
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                BoutonRetour(
                    onClick = { showDialogQuitter = true },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    size = 40.dp
                )
            }
        }
    }

    // Overlay CameraX — rafale des 4 photos d'enchères, indépendante de la saisie du contrat.
    if (photoEncheresOuverte) {
        val f = fichierPhotoEncheres
        val numeroDonneActuel = donneEnCours?.numero
        if (f != null && numeroDonneActuel != null) {
            key(f.absolutePath) {
                val joueurActuel = ordreJoueursEncheres[indexJoueurPhotoEncheres]
                CameraPreviewScreen(
                    outputFile = f,
                    label = nomsCompletsEncheres[joueurActuel] ?: joueurActuel,
                    onPhotoPrise = {
                        val ordre = indexJoueurPhotoEncheres + 1
                        // Décodage AVANT sauvegarderPhotoEncheresEnGalerie : cette fonction
                        // supprime le fichier temporaire une fois copié dans la galerie.
                        decoderBitmapRedimensionne(f)?.let { bitmapsPhotosEncheres.add(joueurActuel to it) }
                        sauvegarderPhotoEncheresEnGalerie(
                            f,
                            "encheres_t${idTournoi}_d${numeroDonneActuel}_$ordre$joueurActuel.jpg"
                        )
                        if (indexJoueurPhotoEncheres >= 3) {
                            photoEncheresOuverte = false
                            fichierPhotoEncheres = null
                            val photosCapturees = bitmapsPhotosEncheres.toList()
                            bitmapsPhotosEncheres.clear()
                            analyseEncheresEnCours = true
                            scope.launch(Dispatchers.Default) {
                                if (encheresDetector == null) encheresDetector = EncheresDetector(context)
                                val detector = encheresDetector!!
                                val parPhoto = linkedMapOf<Int, Pair<String, List<BoxDetecte>>>()
                                // 08/12/2026 (demande de Marco, résultat "pas bon" en test réel) :
                                // on GARDE les bitmaps + détections brutes (plus de recycle() ici)
                                // pour pouvoir les afficher avec les box dessinées dessus - voir
                                // EncheresPhotosDebugDialog.kt et le bouton "🔍" plus bas.
                                val photosAvecDetections = mutableListOf<Triple<String, Bitmap, List<EncheresDetector.Detection>>>()
                                photosCapturees.forEachIndexed { index, (seat, bmp) ->
                                    // 12/12/2026 (Marco) : la reconstruction utilise les détections
                                    // FILTRÉES (taille + NMS), l'écran "🔍 box détectées" doit lui
                                    // montrer les détections BRUTES, pour vérifier visuellement
                                    // l'analyse - voir EncheresDetector.detecterTout().
                                    val (detections, detectionsBrutes) = detector.detecterTout(bmp)
                                    photosAvecDetections.add(Triple(seat, bmp, detectionsBrutes))
                                    parPhoto[index + 1] = seat to detections.map {
                                        BoxDetecte(it.label, it.cx, it.cy, it.confidence)
                                    }
                                }
                                val resultat = ReconstructionEncheres.resoudre(parPhoto)
                                withContext(Dispatchers.Main) {
                                    analyseEncheresEnCours = false
                                    onPhotosEncheresAnalysees(photosAvecDetections)
                                    when (resultat) {
                                        is ResultatReconstruction.Unique ->
                                            onMajContrat(construireContratInfo(resultat.annonces))
                                        else -> {}
                                    }
                                    // Mémorisé dans tous les cas (y compris lecture unique) pour
                                    // le bouton "👁" - ClientActivity.kt décide s'il faut aussi
                                    // naviguer vers l'écran de vérification.
                                    onAnalyseEncheresAmbigue(resultat)
                                }
                            }
                        } else {
                            indexJoueurPhotoEncheres++
                            fichierPhotoEncheres = File.createTempFile("bridge_encheres_", ".jpg", context.cacheDir)
                        }
                    },
                    onAnnulee = { photoEncheresOuverte = false; fichierPhotoEncheres = null }
                )
            }
        }
    }

    }
}
