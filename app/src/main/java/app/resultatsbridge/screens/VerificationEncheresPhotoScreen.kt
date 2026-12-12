// ÉCRAN : vérification de l'enchère reconstruite automatiquement à partir des 4 photos des
// cartons (bouton "📷 Photos enchères" de MouvementScreen.kt) - affiché uniquement quand
// l'analyse n'a pas pu conclure à une lecture unique et légale (plusieurs lectures possibles,
// ou aucune ne respecte les règles du bridge, typiquement un carton mal positionné ou mal
// détecté). Révisé le 10/12/2026 (demande de Marco) : tableau avec les symboles personnalisés
// de l'appli (carrés PASS/X/XX comme les vrais cartons, suites ♣♦♥♠ en icônes - mêmes
// composants que EncheresCartonScreen.kt/Encheresparjoueurscreen.kt), donneur repéré au-dessus
// de sa colonne, contrat final affiché, et correction directe sur place : on touche la case à
// changer, on choisit le niveau (1-7) puis la couleur/X/XX, "Valider" applique et revérifie
// IMMÉDIATEMENT la cohérence (lève le "?" si l'incohérence disparaît) - sans repasser par la
// ressaisie complète (qui reste disponible en secours via "Corriger manuellement").
package app.resultatsbridge.screens

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.resultatsbridge.client.EncheresDetector
import app.resultatsbridge.client.ReconstructionEncheres
import app.resultatsbridge.client.ResultatReconstruction
import app.resultatsbridge.common.model.AnnonceJoueur
import app.resultatsbridge.common.model.ContratInfo
import app.resultatsbridge.common.ui.components.BoutonRetour
import app.resultatsbridge.common.ui.components.SuiteStyle
import app.resultatsbridge.common.ui.components.SymboleSuite

// Couleur et épaisseur des traits du quadrillage - noir franc mais fin (12/12/2026, 2ème passe
// demandée par Marco : la 1ère version, plus épaisse et bleu-gris, faisait un "double trait" trop
// épais aux cases qui se touchent - gardé fin mais bien noir pour rester visible).
private val GRILLE_COULEUR = Color.Black
private val GRILLE_EPAISSEUR = 1.dp

// Hauteur fixe de toutes les cases du tableau (12/12/2026, demande de Marco : les cartons PASS/
// X/XX et les annonces chiffrées ont des tailles de police/icône différentes, ce qui donnait des
// cases de hauteurs différentes selon le contenu - on fige une hauteur commune (2ème passe :
// remontée, la 1ère était trop basse) pour que toutes les lignes du tableau restent identiques.
private val HAUTEUR_CELLULE = 40.dp

private data class CelluleTableau(val indexChrono: Int, val annonce: String, val litigieuse: Boolean)

// 12/12/2026 (demande de Marco) : cliquer sur une case VIDE doit permettre d'ajouter une annonce
// manquante (ex. un carton jamais détecté, même pas en "?" - signal nul plutôt que faible), en
// plus de la correction d'une annonce déjà reconnue. Deux modes de sélection possibles.
private sealed class SelectionCellule {
    data class Edition(val indexChrono: Int) : SelectionCellule()
    data class Ajout(val joueur: String, val tour: Int) : SelectionCellule()
}

private fun construireColonnes(
    annonces: List<AnnonceJoueur>,
    positionsLitigieuses: Set<Int>
): Map<String, List<CelluleTableau>> {
    val result = linkedMapOf<String, MutableList<CelluleTableau>>()
    annonces.forEachIndexed { index, a ->
        // 12/12/2026 (demande de Marco, "même visuel, plus simple") : une détection gardée malgré
        // une confiance trop faible (a.incertaine) affiche le même "?" rouge qu'une incohérence
        // bridge - une seule cause ne doit pas écraser l'autre si les deux s'appliquent.
        result.getOrPut(a.joueur) { mutableListOf() }
            .add(CelluleTableau(index, a.annonce, (index in positionsLitigieuses) || a.incertaine))
    }
    return result
}

// 12/12/2026 (demande de Marco : "le tableau visuel commence par Nord mais le tableau logique
// commence par le donneur") - les colonnes du tableau sont toujours dans l'ordre fixe N/E/S/O,
// mais la 1ère LIGNE ne correspond au 1er tour complet que si le donneur est Nord. Pour tout
// autre donneur, les sièges qui précèdent le donneur dans l'ordre N/E/S/O n'ont pas encore
// parlé sur la 1ère ligne (case vide) - leur 1ère annonce n'apparaît qu'à la ligne 2.
private fun decalageInitial(donneur: String, joueur: String): Int {
    val ordre = listOf("N", "E", "S", "O")
    val d = ordre.indexOf(donneur.uppercase()).coerceAtLeast(0)
    val p = ordre.indexOf(joueur)
    return if (p < d) 1 else 0
}

@Composable
fun VerificationEncheresPhotoScreen(
    resultat: ResultatReconstruction,
    donneur: String,
    vulnerable: String = "P",
    onEnregistrer: (ContratInfo?) -> Unit,
    onCorrigerManuellement: () -> Unit,
    onRetour: () -> Unit,
    photosEncheresDebug: List<Triple<String, Bitmap, List<EncheresDetector.Detection>>> = emptyList(),
    onOuvrirPhotosEncheresDebug: () -> Unit = {}
) {
    val annoncesInitiales = when (resultat) {
        is ResultatReconstruction.Ambigu -> resultat.meilleureEstimation
        is ResultatReconstruction.Echec -> resultat.meilleureEstimation
        is ResultatReconstruction.Unique -> resultat.annonces
    }
    // État modifiable par la correction manuelle - initialisé une seule fois depuis le résultat
    // de l'analyse (remember sans clé : la 1ère composition de cet écran pour cette donne).
    val annoncesEdit = remember { mutableStateListOf<AnnonceJoueur>().also { it.addAll(annoncesInitiales) } }
    val (invalides, suspects) = ReconstructionEncheres.verifierCoherence(annoncesEdit)
    val positionsLitigieuses = invalides + suspects

    var selection by remember { mutableStateOf<SelectionCellule?>(null) }
    var niveauChoisi by remember { mutableStateOf<Int?>(null) }
    var typeChoisi by remember { mutableStateOf<String?>(null) } // "T","K","C","P","SA","X","XX","PA"

    val ordreAffichage = listOf("N", "E", "S", "O")
    val nomsComplets = mapOf("N" to "Nord", "E" to "Est", "S" to "Sud", "O" to "Ouest")
    val colonnes = construireColonnes(annoncesEdit, positionsLitigieuses)
    val nbToursDonnees = ordreAffichage.maxOfOrNull { (colonnes[it]?.size ?: 0) + decalageInitial(donneur, it) } ?: 0
    // 12/12/2026 (demande de Marco) : si la dernière annonce saisie n'est pas déjà suivie de 3
    // passes (ou n'est pas elle-même la 4ème passe d'un "chapeau"), l'enchère est incomplète -
    // le tableau se rallonge automatiquement de 3 cases vides/cliquables pour les 3 prochains
    // joueurs de la rotation, afin de pouvoir saisir les passes manquantes sans repasser par
    // "Corriger manuellement".
    val nbPassesFinales = annoncesEdit.asReversed().takeWhile { it.annonce == "Passe" }.size
    val incomplet = annoncesEdit.isNotEmpty() && nbPassesFinales < 3
    val nbTours = if (incomplet) {
        val ordre = listOf("N", "E", "S", "O")
        val d = ordre.indexOf(donneur.uppercase()).coerceAtLeast(0)
        val dernierIdxVirtuel = annoncesEdit.size + 2
        val joueurVirtuel = ordre[(d + dernierIdxVirtuel) % 4]
        val tourVirtuel = dernierIdxVirtuel / 4 + decalageInitial(donneur, joueurVirtuel)
        maxOf(nbToursDonnees, tourVirtuel + 1)
    } else nbToursDonnees

    val contrat = construireContratInfo(annoncesEdit)

    fun fermerPanneauCorrection() {
        selection = null
        niveauChoisi = null
        typeChoisi = null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 8.dp),
        // 12/12/2026 (demande de Marco) : espacement resserré entre les blocs pour tasser
        // l'écran sur la hauteur (petits écrans).
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Tableau quadrillé (demande de Marco) - même couleur de trait que TableauEncheres
        // (AffichageDonneEcran.kt) pour rester cohérent avec le reste de l'app. "DONNEUR" intégré
        // dans la case du siège concerné (12/12/2026, demande de Marco - avant, une ligne séparée
        // au-dessus du tableau).
        // 12/12/2026 (2ème passe, Marco : "tu juxtaposes des cases, tu ne remplis pas un tableau"
        // - un border() par case juxtaposée à sa voisine doublait chaque trait intérieur) : UN
        // SEUL cadre extérieur sur tout le tableau + UN SEUL trait fin partagé entre 2 cases
        // voisines (ligne/colonne), jamais 2 traits superposés.
        Column(modifier = Modifier.fillMaxWidth().border(GRILLE_EPAISSEUR, GRILLE_COULEUR)) {
            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                ordreAffichage.forEachIndexed { i, joueur ->
                    // 12/12/2026 (demande de Marco) : fond rouge pour les joueurs vulnérables,
                    // même convention que TableauEncheres (AffichageDonneEcran.kt).
                    val estVulnerable = when (vulnerable.uppercase()) {
                        "NS" -> joueur == "N" || joueur == "S"
                        "EO" -> joueur == "E" || joueur == "O"
                        "T" -> true
                        else -> false
                    }
                    val estDonneur = joueur == donneur.uppercase()
                    // 12/12/2026 (demande de Marco) : la case fait TOUTE la hauteur de l'en-tête
                    // (la plus haute = celle du donneur avec 2 lignes) - le fond rouge "vulnérable"
                    // doit colorer cette hauteur complète, pas seulement le texte qu'elle contient.
                    Box(
                        modifier = Modifier.weight(1f).fillMaxHeight()
                            .then(if (estVulnerable) Modifier.background(Color(0xFFEF5350)) else Modifier),
                        contentAlignment = Alignment.Center
                    ) {
                        // 12/12/2026 (Marco, en MAJUSCULES) : ce tableau est posé directement
                        // sur le tapis vert de AppScaffold.kt (pas de fond propre) - tout texte
                        // par défaut (noir) y est illisible, donc toujours écrire en blanc ici.
                        if (estDonneur) {
                            // Bord sup. -> petit espace -> NOM -> même petit espace -> "donneur" ->
                            // même petit espace -> bord inf. (demande précise de Marco). Le padding
                            // "fantôme" que Text() ajoute par défaut au-dessus/en-dessous du texte
                            // (includeFontPadding, hérité d'Android) gonflait les 3 espaces bien
                            // au-delà des 2dp demandés - désactivé ici pour que la hauteur de la
                            // case soit exactement : 3 petits espaces + hauteur "donneur"(10sp) +
                            // hauteur NOM, rien de plus.
                            val styleSansPaddingFantome = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            Column(
                                modifier = Modifier.padding(vertical = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = nomsComplets[joueur] ?: joueur,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    style = styleSansPaddingFantome
                                )
                                Text(
                                    text = "donneur",
                                    color = Color(0xFFFFB300),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    style = styleSansPaddingFantome
                                )
                            }
                        } else {
                            Text(text = nomsComplets[joueur] ?: joueur, color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        }
                    }
                    if (i != ordreAffichage.lastIndex) {
                        Box(modifier = Modifier.width(GRILLE_EPAISSEUR).fillMaxHeight().background(GRILLE_COULEUR))
                    }
                }
            }
            if (nbTours > 0) {
                Box(modifier = Modifier.fillMaxWidth().height(GRILLE_EPAISSEUR).background(GRILLE_COULEUR))
            }
            for (tour in 0 until nbTours) {
                Row(modifier = Modifier.fillMaxWidth().height(HAUTEUR_CELLULE)) {
                    ordreAffichage.forEachIndexed { i, joueur ->
                        val cellule = colonnes[joueur]?.getOrNull(tour - decalageInitial(donneur, joueur))
                        Box(
                            // 12/12/2026 (Marco) : petite marge entre le carton et les bords de
                            // la case - padding APRÈS le cadre extérieur, donc à l'intérieur du trait.
                            modifier = Modifier.weight(1f).fillMaxHeight().padding(3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (cellule != null) {
                                CelluleAnnonceBox(
                                    annonce = cellule.annonce,
                                    litigieuse = cellule.litigieuse,
                                    selectionnee = selection == SelectionCellule.Edition(cellule.indexChrono)
                                ) {
                                    selection = SelectionCellule.Edition(cellule.indexChrono)
                                    niveauChoisi = null
                                    typeChoisi = null
                                }
                            } else if (tour >= decalageInitial(donneur, joueur)) {
                                // Case vide mais APRÈS le 1er tour réel de ce joueur (pas le
                                // "blanc" dû au décalage donneur) : annonce potentiellement jamais
                                // détectée (signal nul, même pas "?") - cliquable pour l'ajouter.
                                CelluleVideAjout(
                                    selectionnee = selection == SelectionCellule.Ajout(joueur, tour)
                                ) {
                                    selection = SelectionCellule.Ajout(joueur, tour)
                                    niveauChoisi = null
                                    typeChoisi = null
                                }
                            }
                        }
                        if (i != ordreAffichage.lastIndex) {
                            Box(modifier = Modifier.width(GRILLE_EPAISSEUR).fillMaxHeight().background(GRILLE_COULEUR))
                        }
                    }
                }
                if (tour != nbTours - 1) {
                    Box(modifier = Modifier.fillMaxWidth().height(GRILLE_EPAISSEUR).background(GRILLE_COULEUR))
                }
            }
        }

        // Contrat final avec les symboles personnalisés de l'app (jamais de caractère Unicode
        // brut - demande de Marco du 10/12/2026).
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (contrat.niveau <= 0) {
                Text("Toutes passe — donne non jouée", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            } else {
                Text("Contrat : ", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("${contrat.niveau}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                SymboleSuite(symbole = contrat.couleur, color = couleurAnnonce(contrat.couleur), sizeDp = 18f)
                if (contrat.insulte == "X") {
                    Box(Modifier.padding(start = 4.dp)) { CarreAnnonce("X", Color(0xFFD32F2F)) }
                } else if (contrat.insulte == "XX") {
                    Box(Modifier.padding(start = 4.dp)) { CarreAnnonce("XX", Color(0xFF0D47A1)) }
                }
                Text(" par ${contrat.declarant}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        }

        if (photosEncheresDebug.isNotEmpty()) {
            TextButton(
                onClick = onOuvrirPhotosEncheresDebug,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("🔍 Voir les box détectées sur les 4 photos", color = Color.White, fontSize = 12.sp)
            }
        }

        val sel = selection
        if (sel != null) {
            val siegeSel = when (sel) {
                is SelectionCellule.Edition -> annoncesEdit.getOrNull(sel.indexChrono)?.joueur
                is SelectionCellule.Ajout -> sel.joueur
            }
            Surface(
                color = Color(0xFFF5F5F5),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, Color.Gray),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Nouvelle annonce pour ${nomsComplets[siegeSel] ?: siegeSel ?: ""} :",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    // 12/12/2026 (Marco) : 8ème bouton "Passe" ajouté à droite, sur toute la
                    // hauteur des 2 lignes niveau/couleur (IntrinsicSize.Min sur la Row englobante
                    // + fillMaxHeight sur le bouton = hauteur calée sur la Column voisine).
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Column(modifier = Modifier.weight(6f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                (1..7).forEach { niveau ->
                                    BoutonChoix(
                                        texte = "$niveau",
                                        fond = if (niveauChoisi == niveau) Color(0xFF1565C0) else Color(0xFF424242),
                                        texteColor = Color.White,
                                        selectionne = niveauChoisi == niveau,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        niveauChoisi = if (niveauChoisi == niveau) null else niveau
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                listOf("T", "K", "C", "P").forEach { code ->
                                    BoutonChoix(
                                        symbole = SuiteStyle.symbole(code),
                                        symboleColor = SuiteStyle.couleurCode(code),
                                        fond = Color.White,
                                        selectionne = typeChoisi == code,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        typeChoisi = if (typeChoisi == code) null else code
                                    }
                                }
                                BoutonChoix(
                                    texte = "SA",
                                    fond = Color.White,
                                    texteColor = Color(0xFF1565C0),
                                    selectionne = typeChoisi == "SA",
                                    modifier = Modifier.weight(1f)
                                ) {
                                    typeChoisi = if (typeChoisi == "SA") null else "SA"
                                }
                                BoutonChoix(
                                    texte = "X",
                                    fond = Color(0xFFD32F2F),
                                    texteColor = Color.White,
                                    selectionne = typeChoisi == "X",
                                    modifier = Modifier.weight(1f)
                                ) {
                                    typeChoisi = if (typeChoisi == "X") null else "X"
                                }
                                BoutonChoix(
                                    texte = "XX",
                                    fond = Color(0xFF0D47A1),
                                    texteColor = Color.White,
                                    selectionne = typeChoisi == "XX",
                                    modifier = Modifier.weight(1f)
                                ) {
                                    typeChoisi = if (typeChoisi == "XX") null else "XX"
                                }
                            }
                        }
                        BoutonChoix(
                            texte = "PASS",
                            fond = VERT_BOUTON,
                            texteColor = Color.White,
                            selectionne = typeChoisi == "PA",
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        ) {
                            typeChoisi = if (typeChoisi == "PA") null else "PA"
                        }
                    }
                    val type = typeChoisi
                    val estBid = type != null && type !in listOf("X", "XX", "PA")
                    val selectionValide = when {
                        type == "X" || type == "XX" || type == "PA" -> true
                        estBid && niveauChoisi != null -> true
                        else -> false
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { fermerPanneauCorrection() },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF757575))
                        ) { Text("Annuler") }
                        Button(
                            onClick = {
                                val t = type
                                val nouvelleAnnonce = when {
                                    t == "PA" -> "Passe"
                                    t == "X" -> "Contre"
                                    t == "XX" -> "Surcontre"
                                    t == "SA" && niveauChoisi != null -> "${niveauChoisi}SA"
                                    t != null && niveauChoisi != null -> "${niveauChoisi}${SuiteStyle.symbole(t)}"
                                    else -> null
                                }
                                if (nouvelleAnnonce != null) {
                                    when (sel) {
                                        is SelectionCellule.Edition ->
                                            // incertaine=false : Marco vient de confirmer/corriger
                                            // cette annonce à la main, elle n'est plus "suspectée".
                                            annoncesEdit[sel.indexChrono] = annoncesEdit[sel.indexChrono]
                                                .copy(annonce = nouvelleAnnonce, incertaine = false)
                                        is SelectionCellule.Ajout -> {
                                            // Position chronologique que ce carton AURAIT dans la
                                            // rotation N/E/S/O à partir du donneur s'il avait été
                                            // détecté - voir decalageInitial() plus haut pour le
                                            // même raisonnement appliqué à l'affichage du tableau.
                                            val ordre = listOf("N", "E", "S", "O")
                                            val d = ordre.indexOf(donneur.uppercase()).coerceAtLeast(0)
                                            val p = ordre.indexOf(sel.joueur)
                                            val decalageRotation = (p - d + 4) % 4
                                            val k = sel.tour - decalageInitial(donneur, sel.joueur)
                                            val indexCible = (k * 4 + decalageRotation).coerceIn(0, annoncesEdit.size)
                                            annoncesEdit.add(indexCible, AnnonceJoueur(sel.joueur, nouvelleAnnonce))
                                        }
                                    }
                                }
                                fermerPanneauCorrection()
                            },
                            enabled = selectionValide,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00897B))
                        ) { Text("Valider") }
                    }
                }
            }
        }

        // 12/12/2026 (3ème passe, Marco) : "Cliquez sur les annonces à modifier" sur sa propre
        // ligne, puis "ou" + le bouton "tout ressaisir manuellement" sur la ligne suivante - le
        // bouton ne doit pas dépasser la hauteur du texte (Surface avec padding minimal, pas un
        // Button() Material qui impose une hauteur mini ~40dp). Blanc partout : posé sur le tapis
        // vert de AppScaffold.kt comme le reste de cet écran.
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = "Cliquez sur les annonces à modifier", color = Color.White, fontSize = 13.sp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(text = "ou", color = Color.White, fontSize = 13.sp)
                Surface(
                    onClick = onCorrigerManuellement,
                    // 12/12/2026 (demande de Marco) : même fond que le bouton "Validez".
                    color = Color(0xFF00897B),
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = "Tout ressaisir manuellement",
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                    )
                }
            }
        }
        // 12/12/2026 (demande de Marco) : "Enregistrer" renommé "Validez", déplacé tout en bas de
        // l'écran et mis sur la MÊME ligne que le bouton retour (tasser sur la hauteur).
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BoutonRetour(onClick = onRetour, size = 48.dp)
            Button(
                onClick = { onEnregistrer(contrat) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00897B))
            ) {
                Text("Validez")
            }
        }
    }
}

// Case du tableau : les 3 annonces "cartons" (Passe/Contre/Surcontre) reprennent EXACTEMENT la
// présentation des vrais cartons d'enchères (carré de couleur pleine, texte blanc) - une
// enchère chiffrée garde la présentation "claire" déjà utilisée ailleurs dans l'app (fond
// blanc, symbole personnalisé coloré ♣♦♥♠ via SymboleSuite, jamais de caractère Unicode brut).
@Composable
private fun CelluleAnnonceBox(
    annonce: String,
    litigieuse: Boolean,
    selectionnee: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clickable { onClick() }
            .then(
                if (selectionnee) Modifier.border(2.dp, Color(0xFFFFEB3B), RoundedCornerShape(4.dp))
                else Modifier
            )
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        when (annonce) {
            "Passe" -> CarreAnnonce("PASS", VERT_BOUTON)
            "Contre" -> CarreAnnonce("X", Color(0xFFD32F2F))
            "Surcontre" -> CarreAnnonce("XX", Color(0xFF0D47A1))
            "?" -> CarreAnnonce("?", Color(0xFF9E9E9E))
            else -> {
                val m = Regex("^([1-7])(.+)$").matchEntire(annonce)
                if (m != null) {
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(4.dp),
                        border = BorderStroke(1.dp, Color.Gray)
                    ) {
                        Row(
                            modifier = Modifier.height(HAUTEUR_CELLULE - 6.dp).padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = m.groupValues[1],
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = Color.Black
                            )
                            SymboleSuite(symbole = m.groupValues[2], color = couleurAnnonce(annonce), sizeDp = 15f)
                        }
                    }
                } else {
                    Text(text = annonce, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (litigieuse) {
            Text(
                text = "?",
                color = Color.Red,
                fontWeight = FontWeight.Black,
                fontSize = 18.sp,
                modifier = Modifier.padding(start = 2.dp)
            )
        }
    }
}

// Case vide cliquable (12/12/2026, demande de Marco) - signale qu'on peut y ajouter une annonce
// jamais détectée par l'analyse automatique.
@Composable
private fun CelluleVideAjout(selectionnee: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .fillMaxWidth()
            .clickable { onClick() }
            .then(
                if (selectionnee) Modifier.border(2.dp, Color(0xFFFFEB3B), RoundedCornerShape(4.dp))
                else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(text = "+", color = Color.White.copy(alpha = 0.5f), fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

@Composable
private fun CarreAnnonce(texte: String, fond: Color) {
    Surface(color = fond, shape = RoundedCornerShape(4.dp)) {
        Box(
            modifier = Modifier.height(HAUTEUR_CELLULE - 6.dp).padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = texte,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

// Bouton du panneau de correction - soit un texte (niveau/SA/X/XX), soit un symbole personnalisé
// (couleurs ♣♦♥♠) ; bordure jaune quand sélectionné, en attente du "Valider".
@Composable
private fun BoutonChoix(
    modifier: Modifier = Modifier,
    texte: String? = null,
    texteColor: Color = Color.Black,
    symbole: String? = null,
    symboleColor: Color = Color.Black,
    fond: Color,
    selectionne: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier.clickable { onClick() },
        color = fond,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(if (selectionne) 2.5.dp else 1.dp, if (selectionne) Color(0xFFFFEB3B) else Color.Black)
    ) {
        Row(
            // 12/12/2026 (Marco) : hauteur minimale fixe pour que les boutons symbole (♣♦♥♠) et
            // texte (niveau/SA/X/XX/Passe) aient exactement la même hauteur dans le panneau.
            modifier = Modifier.defaultMinSize(minHeight = 44.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (symbole != null) {
                SymboleSuite(symbole = symbole, color = symboleColor, sizeDp = 20f)
            } else {
                Text(
                    text = texte ?: "",
                    color = texteColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
