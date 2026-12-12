// Reconstruction de l'enchère complète à partir des 4 photos des cartons empilés (une par
// joueur, dans l'ordre réel de parole à partir du donneur - voir ordreEncheresDepuisDonneur).
// La détection (EncheresDetector) ne donne QUE des box + labels, sans ordre de lecture : le
// sens d'empilement (haut→bas ou l'inverse) varie d'une photo à l'autre (tenue du téléphone,
// droitier/gaucher du joueur qui empile ses cartons - confirmé par Marco le 08/12/2026).
//
// Méthode (révisée le 10/12/2026 avec Marco, suite à un cas réel où elle se trompait) : le sens
// de lecture d'UNE photo se détermine en général SANS les autres photos - si elle contient 2
// vraies enchères (pas Passe/Contre/Surcontre), leur rang doit être strictement croissant dans
// le temps, ce qui impose le sens physique (voir ordresPossibles). Seules les photos avec 0 ou 1
// vraie enchère restent ambiguës (2 sens possibles). On combine ensuite les sens encore ambigus
// (souvent beaucoup moins que les 16 combinaisons d'avant), on entrelace par rotation des
// joueurs, et on garde les combinaisons légales au sens du bridge. Si aucune n'est légale
// (échec), on repère en plus la dernière enchère valide qui bloque la suite (le "coupable" le
// plus probable, ex. une détection à faible confiance) pour la signaler aussi.
package app.resultatsbridge.client

import android.util.Log
import app.resultatsbridge.common.model.AnnonceJoueur

data class BoxDetecte(
    val label: String,
    val cx: Float,
    val cy: Float,
    val confidence: Float
)

sealed class ResultatReconstruction {
    data class Unique(val annonces: List<AnnonceJoueur>) : ResultatReconstruction()
    data class Ambigu(
        val meilleureEstimation: List<AnnonceJoueur>,
        val positionsLitigieuses: Set<Int>
    ) : ResultatReconstruction()
    data class Echec(
        val meilleureEstimation: List<AnnonceJoueur>,
        val positionsLitigieuses: Set<Int>
    ) : ResultatReconstruction()
}

object ReconstructionEncheres {

    // Rang bridge : Trèfle < Carreau < Cœur < Pique < Sans Atout, puis niveau croissant.
    private val SUIT_RANK = mapOf("T" to 0, "K" to 1, "C" to 2, "P" to 3, "SA" to 4)
    private val SUIT_SYMBOLE = mapOf("T" to "♣", "K" to "♦", "C" to "♥", "P" to "♠")
    private val BID_REGEX = Regex("^([1-7])(T|K|C|P|SA)$")

    private data class AppelParse(val kind: String, val rank: Int)

    private fun parseAppel(label: String): AppelParse? {
        if (label == "PA" || label == "X" || label == "XX") return AppelParse(label, -1)
        val m = BID_REGEX.matchEntire(label) ?: return null
        val level = m.groupValues[1].toInt()
        val suitRank = SUIT_RANK[m.groupValues[2]] ?: return null
        return AppelParse("BID", (level - 1) * 5 + suitRank)
    }

    private fun labelVersAnnonce(label: String): String = when (label) {
        "PA" -> "Passe"
        "X" -> "Contre"
        "XX" -> "Surcontre"
        else -> {
            val m = BID_REGEX.matchEntire(label)
            if (m != null) m.groupValues[1] + (SUIT_SYMBOLE[m.groupValues[2]] ?: m.groupValues[2])
            else label // classe inattendue (ne devrait pas arriver) : affichée telle quelle
        }
    }

    // Détermine le(s) ordre(s) chronologique(s) plausible(s) d'UNE photo. Une vraie enchère (pas
    // Passe/Contre/Surcontre) a un rang qui doit être strictement croissant au fil du temps :
    // avec 2 vraies enchères ou plus, un seul des deux sens (haut→bas / bas→haut) peut respecter
    // ça, ce qui détermine le sens SANS recours aux autres photos. Avec 0 ou 1 vraie enchère (le
    // reste n'étant que des Passe indiscernables entre eux), rien ne permet de trancher : les 2
    // sens restent possibles (dédupliqués s'ils donnent la même liste, ex. 1 seule box, ou que
    // des Passe identiques).
    private fun ordresPossibles(boxes: List<BoxDetecte>): List<List<BoxDetecte>> {
        val triees = boxes.sortedBy { it.cy } // y croissant = haut → bas de la photo
        val ascendant = triees
        val descendant = triees.asReversed()

        val rangsEnOrdreAscendant = triees.mapNotNull { b ->
            parseAppel(b.label)?.takeIf { it.kind == "BID" }?.rank
        }
        val ascendantOk = rangsEnOrdreAscendant == rangsEnOrdreAscendant.sorted()
        val descendantOk = rangsEnOrdreAscendant == rangsEnOrdreAscendant.sortedDescending()

        return when {
            ascendantOk && !descendantOk -> listOf(ascendant)
            descendantOk && !ascendantOk -> listOf(descendant)
            else -> listOf(ascendant, descendant).distinct() // ambigu, ou contradiction (détection suspecte)
        }
    }

    // Vérifie la légalité pas à pas. "invalides" = index en infraction (n'écrasent pas l'état
    // pour ne pas propager l'erreur en cascade). "suspects" = en plus, quand une enchère est
    // invalide parce qu'elle n'atteint pas le rang de la DERNIÈRE enchère valide, cette dernière
    // enchère valide est elle-même signalée comme coupable probable (demande de Marco du
    // 10/12/2026 : ex. un "6T" à 54% de confiance qui bloque tout ce qui suit sans être lui-même
    // techniquement "invalide" puisqu'une surenchère est toujours légale en soi).
    private fun positionsInvalides(seq: List<Pair<Int, BoxDetecte>>): Pair<Set<Int>, Set<Int>> {
        var dernierRang: Int? = null
        var dernierRangIndex: Int? = null
        var dernierType: String? = null // "BID", "X", "XX"
        var dernierCamp: Int? = null
        val invalides = mutableSetOf<Int>()
        val suspects = mutableSetOf<Int>()

        seq.forEachIndexed { index, (joueurOrdre, box) ->
            val label = box.label
            val camp = (joueurOrdre - 1) % 2
            val appel = parseAppel(label)
            if (appel == null) {
                invalides.add(index)
                return@forEachIndexed
            }
            when (appel.kind) {
                "PA" -> {}
                "BID" -> {
                    if (dernierRang != null && appel.rank <= dernierRang!!) {
                        invalides.add(index)
                        dernierRangIndex?.let { suspects.add(it) }
                    } else {
                        dernierRang = appel.rank; dernierType = "BID"; dernierCamp = camp; dernierRangIndex = index
                    }
                }
                "X" -> {
                    if (dernierType != "BID" || dernierCamp == camp) {
                        invalides.add(index)
                    } else {
                        dernierType = "X"; dernierCamp = camp
                    }
                }
                "XX" -> {
                    if (dernierType != "X" || dernierCamp == camp) {
                        invalides.add(index)
                    } else {
                        dernierType = "XX"; dernierCamp = camp
                    }
                }
            }
        }
        return invalides to suspects
    }

    // 10/12/2026 (demande de Marco, correction interactive dans VerificationEncheresPhotoScreen) :
    // revalide une liste d'annonces DÉJÀ FORMATÉES pour affichage ("Passe"/"Contre"/"Surcontre"/
    // "4♠"/"3SA", le même format que AnnonceJoueur.annonce et construireContratInfo), tout de
    // suite après une correction manuelle, SANS repasser par la reconstruction photo (qui
    // raisonne en "ordre de prise de vue" 1..4). Le camp se déduit directement du SIÈGE (N/S vs
    // E/O) - valable quel que soit le donneur, donc pas besoin de l'ordre de la rafale ici.
    private val SUIT_RANK_SYMBOLE = mapOf("♣" to 0, "♦" to 1, "♥" to 2, "♠" to 3, "SA" to 4)
    private val BID_REGEX_SYMBOLE = Regex("^([1-7])(♣|♦|♥|♠|SA)$")

    private fun parseAnnonceFormatee(annonce: String): AppelParse? = when (annonce) {
        "Passe" -> AppelParse("PA", -1)
        "Contre" -> AppelParse("X", -1)
        "Surcontre" -> AppelParse("XX", -1)
        else -> {
            val m = BID_REGEX_SYMBOLE.matchEntire(annonce) ?: return null
            val level = m.groupValues[1].toInt()
            val suitRank = SUIT_RANK_SYMBOLE[m.groupValues[2]] ?: return null
            AppelParse("BID", (level - 1) * 5 + suitRank)
        }
    }

    // Pendant de positionsIncompletude() mais sur les annonces déjà formatées ("Passe"/"4♠"...),
    // pour la revalidation live dans VerificationEncheresPhotoScreen (12/12/2026).
    private fun positionsIncompletudeFormatee(annonces: List<AnnonceJoueur>): Set<Int> {
        val n = annonces.size
        if (n == 0) return emptySet()
        val dernierNonPasse = annonces.indexOfLast { it.annonce != "Passe" }
        val attendu = if (dernierNonPasse == -1) 4 else dernierNonPasse + 4
        if (n == attendu) return emptySet()
        val debut = (dernierNonPasse + 1).coerceIn(0, n - 1)
        return (debut until n).toSet()
    }

    fun verifierCoherence(annonces: List<AnnonceJoueur>): Pair<Set<Int>, Set<Int>> {
        var dernierRang: Int? = null
        var dernierRangIndex: Int? = null
        var dernierType: String? = null
        var dernierCamp: Int? = null
        val invalides = mutableSetOf<Int>()
        val suspects = mutableSetOf<Int>()

        annonces.forEachIndexed { index, a ->
            val camp = if (a.joueur == "N" || a.joueur == "S") 0 else 1
            val appel = parseAnnonceFormatee(a.annonce)
            if (appel == null) {
                invalides.add(index)
                return@forEachIndexed
            }
            when (appel.kind) {
                "PA" -> {}
                "BID" -> {
                    if (dernierRang != null && appel.rank <= dernierRang!!) {
                        invalides.add(index)
                        dernierRangIndex?.let { suspects.add(it) }
                    } else {
                        dernierRang = appel.rank; dernierType = "BID"; dernierCamp = camp; dernierRangIndex = index
                    }
                }
                "X" -> {
                    if (dernierType != "BID" || dernierCamp == camp) invalides.add(index)
                    else { dernierType = "X"; dernierCamp = camp }
                }
                "XX" -> {
                    if (dernierType != "X" || dernierCamp == camp) invalides.add(index)
                    else { dernierType = "XX"; dernierCamp = camp }
                }
            }
        }
        return (invalides + positionsIncompletudeFormatee(annonces)) to suspects
    }

    // Une enchère réelle doit se terminer PROPREMENT : soit "chapeau" (4 passes dès le départ,
    // personne n'a renchéri), soit exactement 3 passes consécutives juste après la DERNIÈRE
    // annonce/contre/surcontre - rien avant (l'enchère se serait arrêtée plus tôt) ni après (il
    // manquerait une photo). Ce n'est PAS vérifié par positionsInvalides() (un Passe est toujours
    // légal en soi, à n'importe quelle position) - nécessaire pour détecter un sens de lecture
    // encore inversé après coup sur une photo restée ambiguë (ex. Ouest, repéré par Marco le
    // 12/12/2026 : lu à l'envers, chaque annonce restait individuellement légale étape par étape,
    // mais la suite ne clôturait jamais vraiment l'enchère par 3 Passe).
    private fun positionsIncompletude(seq: List<Pair<Int, BoxDetecte>>): Set<Int> {
        val n = seq.size
        if (n == 0) return emptySet()
        val dernierNonPasse = seq.indexOfLast { (_, box) -> box.label != "PA" }
        val attendu = if (dernierNonPasse == -1) 4 else dernierNonPasse + 4
        if (n == attendu) return emptySet()
        val debut = (dernierNonPasse + 1).coerceIn(0, n - 1)
        return (debut until n).toSet()
    }

    // 12/12/2026 (demande de Marco, cas réel : Ouest avait 4 cartons détectés dont un "?" à 8% de
    // confiance, alors que la cohérence globale - Est dernière enchère à son 3ème tour, lui-même
    // donneur -> obligatoirement 4×3=12 cartons, donc 3 chacun) imposait 3 cartons chez Ouest).
    // EncheresDetector ne supprime jamais un signal faible (label "?", entre SEUIL_PRESENCE=8% et
    // CONFIDENCE_THRESHOLD=25%) : ça peut être un vrai carton mal détecté (à garder) OU un
    // parasite (reflet, ombre...) à écarter - impossible à savoir juste par le score. On essaie
    // donc les 2 hypothèses pour chaque carton "?" (gardé / écarté), exactement comme on essaie
    // déjà les 2 sens de lecture (ordresPossibles) : c'est la cohérence globale (positionsInvalides
    // + positionsIncompletude) qui tranche laquelle donne une enchère propre, pas un seuil arbitraire.
    private fun variantesBoxes(boxes: List<BoxDetecte>): List<List<BoxDetecte>> {
        // 12/12/2026 : le label n'est plus jamais "?" pour une détection réelle (EncheresDetector
        // garde maintenant le label suspecté) - "faible" se détermine directement sur le score.
        val faibles = boxes.withIndex().filter { (_, b) -> b.confidence < EncheresDetector.CONFIDENCE_THRESHOLD }
        if (faibles.isEmpty()) return listOf(boxes)
        val variantes = mutableListOf(boxes)
        faibles.forEach { (indexFaible, _) ->
            variantes.add(boxes.filterIndexed { i, _ -> i != indexFaible })
        }
        return variantes.distinct()
    }

    // Produit cartésien des variantes de boîtes brutes de chaque photo (avec/sans chaque carton
    // "?" à faible confiance) - même principe que combinaisons(), un niveau en amont.
    private fun combinaisonsVariantes(
        ordres: List<Int>,
        variantes: Map<Int, List<List<BoxDetecte>>>
    ): List<Map<Int, List<BoxDetecte>>> {
        var resultat: List<Map<Int, List<BoxDetecte>>> = listOf(emptyMap())
        for (ordre in ordres) {
            val options = variantes.getValue(ordre)
            resultat = resultat.flatMap { partiel -> options.map { partiel + (ordre to it) } }
        }
        return resultat
    }

    private fun entrelacer(
        ordres: List<Int>,
        parJoueur: Map<Int, List<BoxDetecte>>
    ): List<Pair<Int, BoxDetecte>> {
        val maxLen = parJoueur.values.maxOfOrNull { it.size } ?: 0
        val seq = mutableListOf<Pair<Int, BoxDetecte>>()
        for (round in 0 until maxLen) {
            for (ordre in ordres) {
                val boxes = parJoueur.getValue(ordre)
                if (round < boxes.size) seq.add(ordre to boxes[round])
            }
        }
        return seq
    }

    // Produit cartésien des candidats de chaque photo (1 ou 2 sens possibles chacune).
    private fun combinaisons(
        ordres: List<Int>,
        candidats: Map<Int, List<List<BoxDetecte>>>
    ): List<Map<Int, List<BoxDetecte>>> {
        var resultat: List<Map<Int, List<BoxDetecte>>> = listOf(emptyMap())
        for (ordre in ordres) {
            val options = candidats.getValue(ordre)
            resultat = resultat.flatMap { partiel -> options.map { partiel + (ordre to it) } }
        }
        return resultat
    }

    // photos : ordre de prise de vue (1..4, 1 = donneur) -> siège ("N"/"E"/"S"/"O") + box brutes
    // détectées sur cette photo (non triées - le tri haut/bas se fait ici selon chaque hypothèse).
    fun resoudre(photos: Map<Int, Pair<String, List<BoxDetecte>>>): ResultatReconstruction {
        val ordres = (1..4).filter { photos.containsKey(it) }

        // 12/12/2026 (demande de Marco) : une détection gardée malgré une confiance trop faible
        // (en dessous de CONFIDENCE_THRESHOLD, donc PAS un signal totalement absent comme le "?"
        // de bourrage) affiche son label suspecté ("XX"...) plutôt qu'un "?" générique, marquée
        // "incertaine" pour l'avertissement visuel (même "?" rouge que pour une incohérence).
        fun versAnnonces(seq: List<Pair<Int, BoxDetecte>>): List<AnnonceJoueur> =
            seq.map { (ordre, box) ->
                AnnonceJoueur(
                    joueur = photos.getValue(ordre).first,
                    annonce = labelVersAnnonce(box.label),
                    incertaine = box.label != "?" && box.confidence < EncheresDetector.CONFIDENCE_THRESHOLD
                )
            }

        if (ordres.size != 4) {
            // Photo(s) manquante(s) (rafale interrompue) : rien à reconstruire.
            val parJoueur = ordres.associateWith { photos.getValue(it).second.sortedBy { b -> b.cy } }
            val seq = entrelacer(ordres, parJoueur)
            return ResultatReconstruction.Echec(versAnnonces(seq), seq.indices.toSet())
        }

        val variantesParOrdre = ordres.associateWith { variantesBoxes(photos.getValue(it).second) }
        for (ordre in ordres) {
            val (siege, boxes) = photos.getValue(ordre)
            val nbVariantes = variantesParOrdre.getValue(ordre).size
            val suffixeVariantes = if (nbVariantes > 1) " ($nbVariantes variantes essayées : avec/sans chaque carton \"?\")" else ""
            Log.i(
                "ReconstructionEncheres",
                "Photo $ordre ($siege) - ${boxes.size} box$suffixeVariantes : " +
                    boxes.sortedBy { it.cy }.joinToString(", ") { "${it.label}@y=${"%.2f".format(it.cy)} ${(it.confidence * 100).toInt()}%" }
            )
        }

        // Un seul passage sur toutes les combinaisons restantes (souvent bien moins que 16,
        // puisque les photos déterminées n'ont qu'1 candidat) : on garde à la fois celles 100%
        // légales (distinctes) ET, en cas d'échec total, celle qui s'approche le plus d'une
        // lecture légale (le moins de positions litigieuses) - demande de Marco du 10/12/2026 :
        // ça permet de résoudre correctement une photo encore ambiguë (ex. Est) via les AUTRES
        // photos, comme il l'a fait à la main, plutôt que de retomber sur un sens par défaut
        // arbitraire pour les photos non déterminées localement.
        // 12/12/2026 : boucle supplémentaire sur les variantes de boîtes (avec/sans chaque carton
        // "?" faible) - comptages/comptagesRequis/candidatsParOrdre recalculés À CHAQUE variante,
        // car retirer un carton parasite change aussi le nombre de tours déduits par cascade
        // (10/12/2026) chez les AUTRES joueurs, pas seulement chez celui qui a le parasite.
        // 12/12/2026 : dédoublonnage par LABEL (pas par BoxDetecte complet) - deux combinaisons
        // de variantes différentes peuvent produire la même séquence d'annonces affichée avec des
        // métadonnées de box différentes (cx/cy/confidence) ; ça ne doit pas être compté comme
        // 2 lectures distinctes (ça recréerait l'ambiguïté artificielle déjà corrigée le 12/12).
        val distinctes = LinkedHashMap<List<Pair<Int, String>>, List<Pair<Int, BoxDetecte>>>()
        var meilleureSeqEchec: List<Pair<Int, BoxDetecte>>? = null
        var meilleursLitigesEchec: Set<Int> = emptySet()
        var meilleurScoreEchec = Int.MAX_VALUE
        var totalCombinaisonsTestees = 0
        for (variantes in combinaisonsVariantes(ordres, variantesParOrdre)) {
            val comptages = ordres.associateWith { variantes.getValue(it).size }
            val comptagesRequis = ordres.associateWith { pos -> ordres.filter { it >= pos }.maxOf { comptages.getValue(it) } }
            val candidatsParOrdre = ordres.associateWith { ordre ->
                val manquantes = comptagesRequis.getValue(ordre) - comptages.getValue(ordre)
                ordresPossibles(variantes.getValue(ordre)).map { liste -> liste + List(manquantes) { BoxDetecte("?", 0f, 0f, 0f) } }
            }
            totalCombinaisonsTestees += candidatsParOrdre.values.fold(1) { acc, c -> acc * c.size }
            for (parJoueur in combinaisons(ordres, candidatsParOrdre)) {
                val seq = entrelacer(ordres, parJoueur)
                val (invalides, suspects) = positionsInvalides(seq)
                val incompletude = positionsIncompletude(seq)
                if (invalides.isEmpty() && incompletude.isEmpty()) {
                    val cle = seq.map { it.first to it.second.label }
                    distinctes.putIfAbsent(cle, seq)
                }
                val litiges = invalides + suspects + incompletude
                if (litiges.size < meilleurScoreEchec) {
                    meilleurScoreEchec = litiges.size
                    meilleureSeqEchec = seq
                    meilleursLitigesEchec = litiges
                }
            }
        }

        Log.i(
            "ReconstructionEncheres",
            "${distinctes.size} séquence(s) distincte(s) légale(s) sur $totalCombinaisonsTestees combinaison(s) testée(s)"
        )

        return when {
            distinctes.size == 1 -> {
                val seq = distinctes.values.first()
                Log.i("ReconstructionEncheres", "UNIQUE : " + seq.joinToString(" ") { "${it.first}:${it.second.label}" })
                ResultatReconstruction.Unique(versAnnonces(seq))
            }

            distinctes.size > 1 -> {
                val sequences = distinctes.values.toList()
                val reference = sequences.first()
                val litiges = reference.indices
                    .filter { i -> sequences.any { it.getOrNull(i)?.second?.label != reference[i].second.label } }
                    .toSet()
                Log.w(
                    "ReconstructionEncheres",
                    "AMBIGU (${sequences.size} lectures) : " + reference.joinToString(" ") { "${it.first}:${it.second.label}" } +
                        " | positions litigieuses=$litiges"
                )
                ResultatReconstruction.Ambigu(versAnnonces(reference), litiges)
            }

            else -> {
                val seq = meilleureSeqEchec!!
                Log.w(
                    "ReconstructionEncheres",
                    "ECHEC (aucune combinaison légale) : " + seq.joinToString(" ") { "${it.first}:${it.second.label}" } +
                        " | positions litigieuses=$meilleursLitigesEchec"
                )
                ResultatReconstruction.Echec(versAnnonces(seq), meilleursLitigesEchec)
            }
        }
    }
}
