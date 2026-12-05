// 26/10/2026 : bouton Retour harmonisé pour tout l'appli (demande de Marco), basé sur
// le visuel fourni dans design/bouton-retour.svg (bouton rond rouge 56px, flèche + texte
// "Retour"). Le SVG a été converti en VectorDrawable (res/drawable/ic_bouton_retour.xml,
// qui ne peut pas contenir de texte) ; "Retour" est redessiné ici en Compose, par-dessus,
// à la même position que dans le SVG d'origine.
// Penser à bloquer le retour système (BackHandler, lambda vide) sur l'écran qui
// l'utilise, pour que ce bouton soit la seule façon de revenir en arrière.
package app.resultatsbridge.common.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.resultatsbridge.R

// [size] : 56dp = taille de référence du SVG. Les écrans à espace réduit peuvent passer
// une taille plus petite (ex. 34.dp) ; le texte "Retour" est mis à l'échelle en proportion.
@Composable
fun BoutonRetour(onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 56.dp) {
    val echelle = size.value / 56f
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick)
    ) {
        Image(
            painter = painterResource(id = R.drawable.ic_bouton_retour),
            contentDescription = "Retour",
            modifier = Modifier.size(size)
        )
        Text(
            text = "Retour",
            color = Color.White,
            fontSize = (9f * echelle).sp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 7.dp * echelle)
        )
    }
}
