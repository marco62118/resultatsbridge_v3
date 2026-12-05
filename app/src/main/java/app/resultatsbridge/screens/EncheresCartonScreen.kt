// ⚠️ 04/12/2026 : DÉSACTIVÉ (demande de Marco) — ce n'est plus accessible depuis l'écran
// Mouvement (voir MouvementScreen.kt, un seul bouton "Enchères" qui ouvre désormais toujours
// EncheresParJoueurScreen.kt). Raison : orientation fixe de cette maquette perturbante quand
// elle est opposée à la position réelle du marqueur à table. Code volontairement conservé
// (pas supprimé) si le sujet revient un jour.
//
// ÉCRAN : Saisie enchères "cartons" — nouvelle maquette (demande de Marco du 28/11/2026).
// Disposition reprise de [Affichage donne complète] (AffichageDonneEcran.kt) : Nord en haut,
// Ouest/Est en colonnes tournées de part et d'autre d'un centre, Sud en bas — mais à la place
// des cartes on affiche les cartons d'enchères déjà posés, et le centre contient le pavé de
// saisie (Passe, puis 2 colonnes niveaux/couleurs, puis Contre/Surcontre).
// Objectif : juste l'écran pour l'instant (layout), le déroulement réel (ordre des joueurs,
// validation, enregistrement, détection d'un vrai contre adverse pour le surcontre) sera fait
// ensuite. Ne remplace PAS EncheresParJoueurScreen.kt (l'écran actuel reste utilisé tant que
// celui-ci n'est pas validé).
package app.resultatsbridge.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.resultatsbridge.common.model.ContratInfo
import app.resultatsbridge.common.ui.components.BoutonRetour
import app.resultatsbridge.common.ui.components.SuiteStyle
import app.resultatsbridge.common.ui.components.SuiteSymbol

// =====================================================
//  ECRAN SAISIE ENCHERES "CARTONS" (maquette)
// =====================================================
@Composable
fun EncheresCartonScreen(
    numeroDonne: Int,
    donneur: String,
    onRetour: () -> Unit,
    onEnregistre: (ContratInfo?) -> Unit
) {
    val nomsComplets = mapOf("N" to "Nord", "E" to "Est", "S" to "Sud", "O" to "Ouest")

    // 29/11/2026 (correction de Marco) : PAS de rotation automatique du joueur actif - on
    // retrouve le modèle "on choisit le joueur, on clique toutes ses annonces, on passe au
    // joueur suivant" (comme l'ancien tableau d'Encheresparjoueurscreen.kt), juste avec cette
    // présentation en cartons. Le marqueur choisit lui-même qui est actif (tape une zone), et
    // clique sur Enregistrer quand IL décide que c'est fini - pas de détection automatique de
    // fin d'enchères.
    val annoncesParJoueur = remember {
        mutableStateMapOf<String, MutableList<String>>().also { map ->
            listOf("N", "E", "S", "O").forEach { map[it] = mutableStateListOf() }
        }
    }
    var joueurActif by remember {
        mutableStateOf(donneur.uppercase().take(1).let { if (it in listOf("N", "E", "S", "O")) it else "N" })
    }

    // Niveau choisi en attente d'une couleur (ex. on a cliqué "3", on attend T/K/C/P/SA).
    var niveauEnAttente by remember { mutableStateOf<Int?>(null) }
    // Placeholder : bascule X ↔ XX (demande de Marco) — la vraie règle (surcontre possible
    // seulement après un contre adverse réel) sera posée plus tard.
    var contreActif by remember { mutableStateOf(false) }

    // Largeur des colonnes Ouest/Est : MESURÉE (pas devinée) = le plus grand entre la largeur
    // du mot "OUEST" à la même taille que Nord/Sud (pour ne jamais passer à 2 lignes) et la
    // hauteur réelle d'un carton posé (pour qu'un carton tourné 90° s'affiche sans être
    // tronqué). Valeur de repli 40dp avant la 1ère mesure (invisible, voir plus bas).
    val density = LocalDensity.current
    var largeurColonneEO by remember { mutableStateOf(40.dp) }
    // Hauteur des colonnes Ouest/Est = hauteur RÉELLE mesurée du bloc des 7 boutons du centre
    // (demande de Marco) - ne dépend d'aucune valeur en dur, donc reste juste si Marco
    // retouche encore la taille de ses boutons (il a dit de ne plus y toucher moi-même).
    var hauteurBoutonsCentre by remember { mutableStateOf(260.dp) }
    // Hauteur du titre "OUEST"/"EST" - MESURÉE aussi (voir plus bas), utilisée pour décaler
    // les boutons du centre vers le bas afin qu'ils s'alignent sur le HAUT du cadre Ouest
    // (qui commence sous son titre), et non sur le haut du titre lui-même (demande de Marco).
    var hauteurTitreColonne by remember { mutableStateOf(20.dp) }

    fun zonePosition(pos: String): Modifier =
        if (pos == joueurActif)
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
        // ── En-tête : retour + Donne N° + Donneur ─────────────────────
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
            // Toujours présent (pas d'attente d'une fin d'enchères détectée automatiquement) :
            // le marqueur enregistre quand IL décide que c'est fini (demande de Marco du
            // 29/11/2026). reconstruireOrdreChronologique remet dans l'ordre réel de parole
            // les annonces saisies "tout un joueur à la fois" avant de construire le contrat.
            BoutonEnchere(
                texte    = "Valider",
                couleur  = Color(0xFF00897B),
                fontSize = 13.sp,
                hauteur  = 40.dp,
                modifier = Modifier.width(70.dp)
            ) {
                val toutes = reconstruireOrdreChronologique(annoncesParJoueur, donneur)
                onEnregistre(construireContratInfo(toutes))
            }
        }

        HorizontalDivider(color = Color.White, thickness = 1.dp)
        Spacer(Modifier.height(4.dp))

        // ── NORD — horizontal, en haut ──────────────────────────────
        Text(
            text       = "NORD",
            color      = if (joueurActif == "N") Color.Yellow else Color.White,
            fontWeight = FontWeight.Bold,
            fontSize   = 15.sp,
            textAlign  = TextAlign.Center,
            modifier   = Modifier.fillMaxWidth()
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 40.dp)
                .clickable { joueurActif = "N" }
                .then(zonePosition("N")),
            contentAlignment = Alignment.CenterStart
        ) {
            LigneCartonsPosee(annonces = annoncesParJoueur["N"]?.toList() ?: emptyList())
        }

        Spacer(Modifier.height(4.dp))

        // ── OUEST | CENTRE (saisie) | EST ─── remonté juste sous Nord (plus de weight(1f)
        // qui centrait tout dans l'espace restant de l'écran) ─────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top
        ) {
            // OUEST : titre hors cadre au-dessus (pas compté dans sa hauteur), cadre de
            // sélection/cartons en dessous (ajoute une colonne voisine si besoin, voir
            // ColonneCartonsPosee). AUCUN fillMaxWidth ici (ni sur le titre, ni sur le cadre) :
            // c'est lui qui causait l'explosion en largeur en prenant TOUT l'espace que la
            // Column parente autorisait, même sans en avoir besoin. Largeur naturelle du
            // contenu, avec juste un plancher (largeurColonneEO) pour que Ouest et Est aient
            // la même largeur par défaut.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text       = "OUEST",
                    color      = if (joueurActif == "O") Color.Yellow else Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize   = 15.sp,
                    textAlign  = TextAlign.Center
                )
                Box(
                    modifier = Modifier
                        .widthIn(min = largeurColonneEO)
                        .heightIn(min = hauteurBoutonsCentre)
                        .clickable { joueurActif = "O" }
                        .then(zonePosition("O")),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    ColonneCartonsPosee(
                        annonces              = annoncesParJoueur["O"]?.toList() ?: emptyList(),
                        rotationCarton        = -90f,
                        hauteurDisponible     = hauteurBoutonsCentre,
                        inverserOrdreCartons  = true
                    )
                }
            }

            // CENTRE : Passe / 2 colonnes (niveaux | couleurs) / Contre-Surcontre — boutons
            // réduits (demande de Marco : "trop grand, il faut penser au petit appareil").
            // Passe et Contre/Surcontre ont la même largeur que les 2 colonnes réunies
            // (120dp = 56+8+56), pas toute la largeur du centre, donc colonne centrée.
            // Passe et Contre/Surcontre repliés DANS la colonne couleurs (1er et dernier
            // bouton) pour avoir le même nombre de boutons (7) sur les 2 colonnes (demande
            // de Marco) - plus de barre Passe/Contre séparée.
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
                horizontalAlignment   = Alignment.CenterHorizontally
            ) {
                // Décale les boutons du haut du titre "OUEST" (qu'ils n'ont pas eux-mêmes)
                // jusqu'au haut du cadre Ouest, pour que les deux soient bien alignés.
                Spacer(Modifier.height(hauteurTitreColonne))

                Row(
                    modifier = Modifier
                        .width(120.dp)
                        .onGloballyPositioned { coords ->
                            hauteurBoutonsCentre = with(density) { coords.size.height.toDp() }
                        },
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Colonne 1 : niveaux 1-7 — faciles à cliquer sans être démesurés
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
                                niveauEnAttente = niveau
                            }
                        }
                    }
                    // Colonne 2 : Passe, couleurs ♣ ♦ ♥ ♠ (symboles personnalisés), SA, Contre/
                    // Surcontre — 7 boutons, même nombre que la colonne niveaux.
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
                            annoncesParJoueur[joueurActif]?.add("Passe")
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
                                if (niveau != null) {
                                    annoncesParJoueur[joueurActif]?.add("$niveau${SuiteStyle.symbole(lettre)}")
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
                            if (niveau != null) {
                                annoncesParJoueur[joueurActif]?.add("${niveau}SA")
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
                            annoncesParJoueur[joueurActif]?.add(if (contreActif) "Surcontre" else "Contre")
                            contreActif = !contreActif
                            niveauEnAttente = null
                        }
                    }
                }
            }

            // EST : titre hors cadre au-dessus (pas compté dans sa hauteur), cadre de
            // sélection/cartons en dessous - même logique SANS fillMaxWidth que Ouest
            // (voir son commentaire) : plus de risque d'explosion en largeur.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text       = "EST",
                    color      = if (joueurActif == "E") Color.Yellow else Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize   = 15.sp,
                    textAlign  = TextAlign.Center
                )
                Box(
                    modifier = Modifier
                        .widthIn(min = largeurColonneEO)
                        .heightIn(min = hauteurBoutonsCentre)
                        .clickable { joueurActif = "E" }
                        .then(zonePosition("E")),
                    contentAlignment = Alignment.TopCenter
                ) {
                    ColonneCartonsPosee(
                        annonces               = annoncesParJoueur["E"]?.toList() ?: emptyList(),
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
                .clickable { joueurActif = "S" }
                .then(zonePosition("S")),
            contentAlignment = Alignment.CenterEnd
        ) {
            // Rotation 180° : la même ligne que Nord, mais lue de droite à gauche
            // (1er carton posé à droite, les suivants s'ajoutent vers la gauche).
            Box(modifier = Modifier.rotate(180f)) {
                LigneCartonsPosee(annonces = annoncesParJoueur["S"]?.toList() ?: emptyList())
            }
        }
        Text(
            text       = "SUD",
            color      = if (joueurActif == "S") Color.Yellow else Color.White,
            fontWeight = FontWeight.Bold,
            fontSize   = 15.sp,
            textAlign  = TextAlign.Center,
            modifier   = Modifier.fillMaxWidth()
        )
    }

        // Mesure invisible (hors flux, ne déplace rien à l'écran) : largeur = le plus grand
        // entre la largeur du mot "OUEST" à 15sp gras (comme Nord/Sud, jamais sur 2 lignes) et
        // la hauteur réelle d'un carton posé (pour qu'un carton tourné 90° ne soit pas tronqué).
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

// Ligne de cartons posés, SANS espace entre eux sur une même ligne (juste de la présentation,
// pas des boutons) - passe à la ligne suivante (FlowRow) quand la largeur disponible est
// pleine, au lieu de déborder/disparaître (demande de Marco, valable pour les 4 mains).
// Toujours la même ligne gauche→droite ; les 4 côtés s'obtiennent en la faisant tourner :
// Nord = 0°, Est = 90° horaire, Sud = 180° (Est + 90°), Ouest = -90°/270° (Sud + 90°).
// Visibilité non-private (voir aussi ColonneCartonsPosee/BoutonCouleur ci-dessous) : réutilisée
// telle quelle par EncheresCartonAutoScreen.kt (3ème variante d'écran, même présentation en
// cartons, juste le déroulement qui change) pour ne pas dupliquer tout ce bloc de mise en page.
@Composable
fun LigneCartonsPosee(annonces: List<String>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(0.dp),
        verticalArrangement   = Arrangement.spacedBy(2.dp)
    ) {
        annonces.forEach { PaveAnnonce(it) }
    }
}

// Colonne de cartons posés pour Est/Ouest - CHAQUE carton est tourné individuellement (pas
// toute la colonne en un bloc, qui serait tronqué - voir l'historique des bugs successifs).
// Le passage à une colonne voisine (comme Nord passe à la ligne) est fait "à la main", avec
// la même technique déjà utilisée par FlowRowPaves (Encheresparjoueurscreen.kt) : mesure
// invisible de la largeur de chaque "sorte" de carton (clePave), puis empilement calculé en
// Kotlin pur. Le composant officiel FlowColumn a été essayé 2 fois et abandonné : avec une
// largeur minimale il explosait sur toute la largeur de la page, et en largeur fixe il ne
// passait jamais à la colonne suivante (il rallongeait la colonne existante à l'infini).
// hauteurDisponible est le budget par colonne (= hauteur des boutons du centre) : passé en
// paramètre plutôt que lu depuis les contraintes Compose, pour ne pas dépendre d'une
// contrainte de hauteur bornée ou non du conteneur parent.
@Composable
fun ColonneCartonsPosee(
    annonces: List<String>,
    rotationCarton: Float,
    hauteurDisponible: Dp,
    // Est (demande de Marco) : une nouvelle colonne doit apparaître à GAUCHE des précédentes
    // (vers le centre), pas à droite (qui sortirait de l'écran).
    inverserOrdreColonnes: Boolean = false,
    // Ouest (demande de Marco) : dans chaque colonne, le carton le plus ancien doit être en
    // BAS, les suivants empilés vers le haut - y compris dans une colonne ajoutée.
    inverserOrdreCartons: Boolean = false
) {
    val espacement = 2.dp
    val hauteursMesurees = remember { mutableStateMapOf<String, Int>() }
    val density = LocalDensity.current

    val toutMesure = annonces.all { hauteursMesurees.containsKey(clePave(it)) }

    if (toutMesure && hauteursMesurees.isNotEmpty()) {
        val hauteurDisponiblePx = with(density) { hauteurDisponible.roundToPx() }
        val espacementPx = with(density) { espacement.roundToPx() }

        val colonnes        = mutableListOf<MutableList<String>>()
        var colonneCourante  = mutableListOf<String>()
        var hauteurRestante  = hauteurDisponiblePx

        annonces.forEach { ann ->
            val h = (hauteursMesurees[clePave(ann)] ?: 0) + espacementPx
            if (hauteurRestante < h && colonneCourante.isNotEmpty()) {
                colonnes.add(colonneCourante)
                colonneCourante  = mutableListOf()
                hauteurRestante  = hauteurDisponiblePx
            }
            colonneCourante.add(ann)
            hauteurRestante -= h
        }
        if (colonneCourante.isNotEmpty()) colonnes.add(colonneCourante)

        val colonnesAffichees = if (inverserOrdreColonnes) colonnes.reversed() else colonnes

        Row(
            horizontalArrangement = Arrangement.spacedBy(espacement),
            verticalAlignment = if (inverserOrdreCartons) Alignment.Bottom else Alignment.Top
        ) {
            colonnesAffichees.forEach { colonne ->
                val cartonsAffiches = if (inverserOrdreCartons) colonne.reversed() else colonne
                Column(verticalArrangement = Arrangement.spacedBy(espacement)) {
                    cartonsAffiches.forEach { ann ->
                        Box(modifier = Modifier.rotateWithLayout(rotationCarton)) {
                            PaveAnnonce(ann)
                        }
                    }
                }
            }
        }
    } else {
        // Rendu invisible pour mesurer : la largeur AVANT rotation d'un pavé devient sa
        // hauteur une fois tourné (rotateWithLayout échange largeur/hauteur).
        Row {
            listOf("Passe", "Contre", "Surcontre", "1♣").forEach { specimen ->
                Box(
                    modifier = Modifier
                        .alpha(0f)
                        .onGloballyPositioned { coords ->
                            val cle = clePave(specimen)
                            if (!hauteursMesurees.containsKey(cle)) {
                                hauteursMesurees[cle] = coords.size.width
                            }
                        }
                ) { PaveAnnonce(specimen) }
            }
        }
    }
}

// Bouton de sélection de couleur — symbole personnalisé (icône vectorielle de l'appli,
// pas un caractère Unicode), même rendu que les cartons posés via SuiteSymbol/TextSuites.
@Composable
fun BoutonCouleur(
    code     : String,
    modifier : Modifier = Modifier,
    hauteur  : Dp = 44.dp,
    tailleIcone : Float = 26f,
    onClick  : () -> Unit
) {
    Surface(
        modifier = modifier.height(hauteur).clickable { onClick() },
        color    = Color(0xFFECECEC),
        shape    = RoundedCornerShape(6.dp),
        border   = BorderStroke(1.dp, Color.Black)
    ) {
        Box(contentAlignment = Alignment.Center) {
            SuiteSymbol(couleur = code, color = SuiteStyle.couleurCode(code), sizeDp = tailleIcone)
        }
    }
}
