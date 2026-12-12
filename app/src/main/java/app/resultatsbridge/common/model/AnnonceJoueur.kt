package app.resultatsbridge.common.model

data class AnnonceJoueur(
    val joueur: String,
    val annonce: String,
    // 12/12/2026 (demande de Marco) : annonce détectée avec une confiance trop faible pour être
    // sûre (ex. "XX" à 13%) - on affiche quand même le label suspecté (pas un "?" générique qui
    // efface l'info), marqué comme incertain pour l'avertissement visuel dans le tableau de
    // vérification (même "?" rouge que pour une annonce incohérente selon les règles du bridge).
    val incertaine: Boolean = false
)
