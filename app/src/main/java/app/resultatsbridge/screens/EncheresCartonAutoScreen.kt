// ⚠️ 04/12/2026 : DÉSACTIVÉ (demande de Marco) — ce n'est plus accessible depuis l'écran
// Mouvement (voir MouvementScreen.kt, un seul bouton "Enchères" qui ouvre désormais toujours
// EncheresParJoueurScreen.kt). Raison : remplir les enchères en même temps qu'on joue s'est
// révélé impraticable à l'usage réel. Code volontairement conservé (pas supprimé) si le sujet
// revient un jour.
//
// ÉCRAN : Saisie enchères "cartons" — 3ème variante à tester en vrai jeu (demande de Marco du
// 30/11/2026) : même présentation en cartons que EncheresCartonScreen.kt (réutilise directement
// LigneCartonsPosee/ColonneCartonsPosee/BoutonCouleur de ce fichier), mais le déroulement est
// automatique : on commence par le donneur, chaque annonce cliquée passe directement au joueur
// suivant (ordre horaire N→E→S→O→N), jusqu'à détecter la fin des enchères (3 passes après une
// annonce, ou 4 passes d'entrée si personne n'a annoncé) — à ce moment le bouton "Valider"
// apparaît et remplit le contrat final. Les 3 écrans restent en place en même temps (voir
// MouvementScreen.kt / ClientActivity.kt) pour comparer à l'usage laquelle est la plus pratique.
package app.resultatsbridge.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.resultatsbridge.common.model.AnnonceJoueur
import app.resultatsbridge.common.model.ContratInfo
import app.resultatsbridge.common.ui.components.BoutonRetour
import app.resultatsbridge.common.ui.components.SuiteStyle

private val ORDRE_JOUEURS = listOf("N", "E", "S", "O")
private fun joueurSuivant(actuel: String): String =
    ORDRE_JOUEURS[(ORDRE_JOUEURS.indexOf(actuel) + 1) % ORDRE_JOUEURS.size]

// Règle standard : 3 passes consécutives après une annonce réelle (chiffre/SA/Contre/Surcontre)
// terminent les enchères ; s'il n'y a eu AUCUNE annonce réelle, il en faut 4 (tout le monde a
// passé d'entrée).
private fun enchereEstTerminee(annonces: List<AnnonceJoueur>): Boolean {
    if (annonces.isEmpty()) return false
    var passesConsecutifs = 0
    for (a in annonces.asReversed()) {
        if (a.annonce == "Passe") passesConsecutifs++ else break
    }
    val uneAnnonceReelle = annonces.any { it.annonce != "Passe" }
    return if (uneAnnonceReelle) passesConsecutifs >= 3 else passesConsecutifs >= 4
}

@Composable
fun EncheresCartonAutoScreen(
    numeroDonne: Int,
    donneur: String,
    onRetour: () -> Unit,
    onEnregistre: (ContratInfo?) -> Unit
) {
    val nomsComplets = mapOf("N" to "Nord", "E" to "Est", "S" to "Sud", "O" to "Ouest")
    val donneurNorm = donneur.uppercase().take(1).let { if (it in ORDRE_JOUEURS) it else "N" }

    // Historique chronologique RÉEL (contrairement à EncheresCartonScreen.kt, pas besoin de
    // reconstruireOrdreChronologique à la fin : chaque annonce est déjà ajoutée dans l'ordre où
    // elle a été cliquée, puisque c'est l'écran lui-même qui impose le tour de parole).
    val toutesLesAnnonces = remember { mutableStateListOf<AnnonceJoueur>() }
    val joueurActif = if (toutesLesAnnonces.isEmpty()) donneurNorm
                       else joueurSuivant(toutesLesAnnonces.last().joueur)
    val enchereTerminee = enchereEstTerminee(toutesLesAnnonces)

    fun annoncesDe(joueur: String) = toutesLesAnnonces.filter { it.joueur == joueur }.map { it.annonce }
    fun annoncer(annonce: String) {
        if (!enchereTerminee) toutesLesAnnonces.add(AnnonceJoueur(joueur = joueurActif, annonce = annonce))
    }

    var niveauEnAttente by remember { mutableStateOf<Int?>(null) }
    var contreActif by remember { mutableStateOf(false) }

    val density = LocalDensity.current
    var largeurColonneEO by remember { mutableStateOf(40.dp) }
    var hauteurBoutonsCentre by remember { mutableStateOf(260.dp) }
    var hauteurTitreColonne by remember { mutableStateOf(20.dp) }

    fun zonePosition(pos: String): Modifier =
        if (!enchereTerminee && pos == joueurActif)
            Modifier.border(2.dp, Color.Yellow, RoundedCornerShape(6.dp)).padding(4.dp)
        else
            Modifier.border(1.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(6.dp)).padding(4.dp)

    Box(modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(VERT_TAPIS)
            .padding(horizontal = 4.dp)
    ) {
        // ── En-tête : retour + Donne N° + Donneur + Valider (seulement une fois les enchères
        // terminées - détection automatique, pas d'enregistrement manuel dans cette variante) ──
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BoutonRetour(onClick = onRetour, size = 40.dp)
            Spacer(Modifier.weight(1f))
            Text(
                text       = "Donne N° $numeroDonne   —   Donneur ${nomsComplets[donneur.uppercase()] ?: donneur}",
                color      = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize   = 15.sp
            )
            Spacer(Modifier.weight(1f))
            if (enchereTerminee) {
                BoutonEnchere(
                    texte    = "Valider",
                    couleur  = Color(0xFF00897B),
                    fontSize = 13.sp,
                    hauteur  = 40.dp,
                    modifier = Modifier.width(70.dp)
                ) {
                    onEnregistre(construireContratInfo(toutesLesAnnonces.toList()))
                }
            } else {
                Spacer(Modifier.width(70.dp))
            }
        }

        HorizontalDivider(color = Color.White, thickness = 1.dp)
        Spacer(Modifier.height(4.dp))

        // ── NORD — horizontal, en haut (plus de clic manuel : le joueur actif tourne seul) ──
        Text(
            text       = "NORD",
            color      = if (!enchereTerminee && joueurActif == "N") Color.Yellow else Color.White,
            fontWeight = FontWeight.Bold,
            fontSize   = 15.sp,
            textAlign  = TextAlign.Center,
            modifier   = Modifier.fillMaxWidth()
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 40.dp)
                .then(zonePosition("N")),
            contentAlignment = Alignment.CenterStart
        ) {
            LigneCartonsPosee(annonces = annoncesDe("N"))
        }

        Spacer(Modifier.height(4.dp))

        // ── OUEST | CENTRE (saisie) | EST ──────────────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text       = "OUEST",
                    color      = if (!enchereTerminee && joueurActif == "O") Color.Yellow else Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize   = 15.sp,
                    textAlign  = TextAlign.Center
                )
                Box(
                    modifier = Modifier
                        .widthIn(min = largeurColonneEO)
                        .heightIn(min = hauteurBoutonsCentre)
                        .then(zonePosition("O")),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    ColonneCartonsPosee(
                        annonces              = annoncesDe("O"),
                        rotationCarton        = -90f,
                        hauteurDisponible     = hauteurBoutonsCentre,
                        inverserOrdreCartons  = true
                    )
                }
            }

            // CENTRE : pavé de saisie (identique à EncheresCartonScreen.kt), désactivé une
            // fois les enchères terminées - à ce stade seul "Valider" (en-tête) agit encore.
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
                horizontalAlignment   = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(hauteurTitreColonne))

                Row(
                    modifier = Modifier
                        .width(120.dp)
                        .onGloballyPositioned { coords ->
                            hauteurBoutonsCentre = with(density) { coords.size.height.toDp() }
                        }
                        .alpha(if (enchereTerminee) 0.4f else 1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Colonne 1 : niveaux 1-7 (MÊMES valeurs hauteur/fontSize que
                    // EncheresCartonScreen.kt - réglées directement par Marco, ne pas y toucher).
                    Column(
                        modifier = Modifier.width(56.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        (1..7).forEach { niveau ->
                            BoutonEnchere(
                                texte    = "$niveau",
                                couleur  = if (niveauEnAttente == niveau) Color(0xFF1565C0) else Color(0xFF424242),
                                fontSize = 20.sp,
                                hauteur  = 36.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (!enchereTerminee) niveauEnAttente = niveau
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.width(56.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        BoutonEnchere(
                            texte      = "Pass",
                            couleur    = VERT_BOUTON,
                            texteColor = Color.White,
                            fontSize   = 20.sp,
                            hauteur    = 36.dp,
                            modifier   = Modifier.fillMaxWidth()
                        ) {
                            annoncer("Passe")
                            niveauEnAttente = null
                        }
                        listOf("T", "K", "C", "P").forEach { lettre ->
                            BoutonCouleur(
                                code        = lettre,
                                hauteur     = 36.dp,
                                tailleIcone = 20f,
                                modifier    = Modifier.fillMaxWidth()
                            ) {
                                val niveau = niveauEnAttente
                                if (!enchereTerminee && niveau != null) {
                                    annoncer("$niveau${SuiteStyle.symbole(lettre)}")
                                    niveauEnAttente = null
                                }
                            }
                        }
                        BoutonEnchere(
                            texte    = "SA",
                            couleur  = Color(0xFF424242),
                            fontSize = 20.sp,
                            hauteur  = 36.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val niveau = niveauEnAttente
                            if (!enchereTerminee && niveau != null) {
                                annoncer("${niveau}SA")
                                niveauEnAttente = null
                            }
                        }
                        BoutonEnchere(
                            texte    = if (contreActif) "XX" else "X",
                            couleur  = if (contreActif) Color(0xFF000080) else Color.Red,
                            fontSize = 20.sp,
                            hauteur  = 36.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (!enchereTerminee) {
                                annoncer(if (contreActif) "Surcontre" else "Contre")
                                contreActif = !contreActif
                                niveauEnAttente = null
                            }
                        }
                    }
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text       = "EST",
                    color      = if (!enchereTerminee && joueurActif == "E") Color.Yellow else Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize   = 15.sp,
                    textAlign  = TextAlign.Center
                )
                Box(
                    modifier = Modifier
                        .widthIn(min = largeurColonneEO)
                        .heightIn(min = hauteurBoutonsCentre)
                        .then(zonePosition("E")),
                    contentAlignment = Alignment.TopCenter
                ) {
                    ColonneCartonsPosee(
                        annonces               = annoncesDe("E"),
                        rotationCarton         = 90f,
                        hauteurDisponible      = hauteurBoutonsCentre,
                        inverserOrdreColonnes  = true
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        // ── SUD — horizontal, en bas ─────────────────────────────────
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 40.dp)
                .then(zonePosition("S")),
            contentAlignment = Alignment.CenterEnd
        ) {
            Box(modifier = Modifier.rotate(180f)) {
                LigneCartonsPosee(annonces = annoncesDe("S"))
            }
        }
        Text(
            text       = "SUD",
            color      = if (!enchereTerminee && joueurActif == "S") Color.Yellow else Color.White,
            fontWeight = FontWeight.Bold,
            fontSize   = 15.sp,
            textAlign  = TextAlign.Center,
            modifier   = Modifier.fillMaxWidth()
        )
    }

        // Mesure invisible (identique à EncheresCartonScreen.kt) : largeur plancher des
        // colonnes OUEST/EST = max(largeur du mot "OUEST", hauteur d'un carton posé).
        Row(modifier = Modifier.alpha(0f)) {
            Box(
                modifier = Modifier.onGloballyPositioned { coords ->
                    val largeur = with(density) { coords.size.width.toDp() }
                    if (largeur > largeurColonneEO) largeurColonneEO = largeur
                    hauteurTitreColonne = with(density) { coords.size.height.toDp() }
                }
            ) {
                Text("OUEST", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Box(
                modifier = Modifier.onGloballyPositioned { coords ->
                    val hauteur = with(density) { coords.size.height.toDp() }
                    if (hauteur > largeurColonneEO) largeurColonneEO = hauteur
                }
            ) {
                PaveAnnonce("Pass")
            }
        }
    }
}
