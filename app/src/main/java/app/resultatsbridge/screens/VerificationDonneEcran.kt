// ÉCRAN : Vérification donne — comparaison résultat enregistré vs attendu
package app.resultatsbridge.screens

import android.app.Activity
import app.resultatsbridge.BuildConfig
import android.content.pm.ActivityInfo
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.resultatsbridge.common.EcranPleinScaffold
import app.resultatsbridge.common.model.Carte
import app.resultatsbridge.common.ui.components.BoutonRetour
import app.resultatsbridge.common.ui.components.CarteUnifiee

/**
 * Écran de vérification d'une donne
 * Affiche uniquement les 4 mains sans les enchères
 */
@Composable
fun VerificationDonneEcran(

    numeroDonne: Int,
    mains: Map<String, List<Carte>>,
    equipeNS: Int,
    equipeEO: Int,
    vulnerable: String,
    donneur: String,
    contrat: String,
    declarant: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    // Forcer orientation portrait
    DisposableEffect(Unit) {
        val activity = context as? Activity
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose { }
    }

    EcranPleinScaffold {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF1B5E20))  // Tapis vert
        ) {
            if (BuildConfig.DEBUG) Text("[ Vérification donne ]", color = Color(0xFFFFEB3B), fontWeight = FontWeight.Bold, fontSize = 11.sp)
            // ✅ BANDEAU AVEC BOUTON RETOUR
            // 25/10/2026 : entête agrandie et plus espacée (demande de Marco) — tailles ×1.4
            // environ et paddings augmentés.
            val vertBandeau = Color(0xFF2E7D32)
            val styleSerre = TextStyle(lineHeight = 20.sp)

            Column(modifier = Modifier.fillMaxWidth()) {
                // LIGNE 1 : Infos donne
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(vertBandeau)
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "Donne $numeroDonne : ",
                        color = Color.White,
                        fontSize = 18.sp,
                        style = styleSerre
                    )
                    Text(
                        text = "NS $equipeNS",
                        color = Color.Yellow,
                        fontWeight = FontWeight.Black,
                        fontSize = 20.sp,
                        style = styleSerre
                    )
                    Text(
                        text = " contre ",
                        color = Color.White,
                        fontSize = 18.sp,
                        style = styleSerre,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    Text(
                        text = "EO $equipeEO",
                        color = Color.Cyan,
                        fontWeight = FontWeight.Black,
                        fontSize = 20.sp,
                        style = styleSerre
                    )
                }

                // LIGNE 3 : Donneur / Vulnérable — PAS le contrat : cet écran sert à vérifier
                // les cartes (par un non-joueur ou l'arbitre), le contrat joué ne doit jamais
                // apparaître pour ne pas influencer cette vérification (demande de Marco).
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(vertBandeau)
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "Donneur: $donneur",
                        color = Color.White,
                        fontSize = 18.sp,
                        style = styleSerre,
                        modifier = Modifier.padding(horizontal = 10.dp)
                    )
                    Text(
                        text = "Vulnérable: $vulnerable",
                        color = Color.White,
                        fontSize = 18.sp,
                        style = styleSerre,
                        modifier = Modifier.padding(horizontal = 10.dp)
                    )
                }
            }

            // ✅ AFFICHAGE DES 4 MAINS
            // 25/10/2026 (v3) : même technique que AffichageDonneEcrant (écran "détail d'une
            // donne" en fin de tournoi, capture confirmée correcte par Marco) — chaque carte
            // Ouest/Est tournée via rotateWithLayout (échange largeur/hauteur de layout, pas
            // juste visuel) + Column globale en verticalScroll (si ça ne tient pas sur l'écran,
            // ça défile au lieu d'être rogné/recentré). Seule différence avec cet écran : pas
            // de tableau d'enchères au centre, juste le bouton Retour (demande de Marco).
            BoxWithConstraints(Modifier.fillMaxSize().padding(4.dp)) {
                val cardW = maxWidth.value / 13.5f
                val cardH = cardW * RATIO_HAUTEUR_CARTE
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                ) {
                    // NORD
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "NORD",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        MainHorizontaleAdaptative(mains["N"] ?: emptyList())
                    }

                    Spacer(Modifier.height(4.dp))

                    // OUEST | bouton Retour | EST
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.width(cardH.dp).align(Alignment.Top), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "OUEST",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val ouestTriee = trierCartes(mains["O"] ?: emptyList())
                            for (i in 0 until 13) {
                                Box(Modifier.rotateWithLayout(90f)) {
                                    CarteUnifiee(ouestTriee.getOrNull(i), largeur = cardW.dp, hauteur = cardH.dp, fond = Color.White)
                                }
                            }
                        }

                        // 26/10/2026 : bouton Retour remis — le retour système ne ramène pas à
                        // la bonne page sur cet écran (pas de vrai back-stack, juste un état dans
                        // ClientActivity), bug constaté par Marco.
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            BoutonRetour(onClick = onBack)
                        }

                        Column(Modifier.width(cardH.dp).align(Alignment.Top), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "EST",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val estTriee = trierCartes(mains["E"] ?: emptyList())
                            for (i in 0 until 13) {
                                Box(Modifier.rotateWithLayout(-90f)) {
                                    CarteUnifiee(estTriee.getOrNull(i), largeur = cardW.dp, hauteur = cardH.dp, fond = Color.White)
                                }
                            }
                        }
                    }

                    // 25/10/2026 : espace visible entre les cartes Ouest/Est et Sud (demande de Marco)
                    Spacer(Modifier.height(20.dp))

                    // SUD — étiquette au-dessus des cartes, comme Nord (demande de Marco).
                    Column {
                        Text(
                            "SUD",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                        MainHorizontaleAdaptative(mains["S"] ?: emptyList())
                    }
                }
            }
        }
    }
}


