// ÉCRAN : Vérification des mains — affiche les 4 mains avant validation de la donne
package app.resultatsbridge.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.resultatsbridge.common.model.EquipeDonneInfo
import app.resultatsbridge.common.ui.components.BoutonRetour

/**
 * Écran affichant la liste des équipes ayant joué une donne
 */
@Composable
fun VerificationMainsScreen(
    idTournoi: Int,
    numeroDonne: Int,
    equipesAyantJoue: List<EquipeDonneInfo>,
    isLoading: Boolean,
    errorMessage: String?,
    onBack: () -> Unit,
    onAfficherDonne: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        // 26/10/2026 : bouton Retour remis — le retour système ne ramène pas à la bonne
        // page sur cet écran (pas de vrai back-stack, juste un état dans ClientActivity),
        // bug constaté par Marco. Titre en blanc.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            BoutonRetour(onClick = onBack)
            Text(
                text = "Vérification Donne $numeroDonne",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Contenu
        if (isLoading) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else if (errorMessage != null) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = errorMessage,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    color = Color(0xFFFF0000)
                )
            }
        } else {
            // ✅ Liste des équipes (non cliquable, juste informative)
            Text(
                text = "Équipes ayant joué cette donne :",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),  // ✅ Prend l'espace disponible
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(equipesAyantJoue) { info ->
                    EquipeItem(info = info)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // ✅ Bouton unique en bas pour afficher la donne
            if (equipesAyantJoue.isNotEmpty()) {
                Button(
                    onClick = {
                        onAfficherDonne()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Afficher la donne", fontSize = 16.sp)
                }
            }
        }
    }
}


// 26/10/2026 : seulement les équipes (NS X contre EO Y), jamais le contrat — cet écran
// précède la vérification des cartes, le contrat ne doit pas influencer qui vérifie
// (demande de Marco, même principe que VerificationDonneEcran).
@Composable
private fun EquipeItem(info: EquipeDonneInfo) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Text(
            text = "NS ${info.equipeNS} contre EO ${info.equipeEO}",
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        )
    }
}
