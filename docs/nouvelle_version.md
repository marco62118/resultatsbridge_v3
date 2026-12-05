# Publier une nouvelle version — ResultatsBridge V3

## Dans le projet Android (avant de compiler)

Fichier : `app/build.gradle.kts`, tout en haut (juste après le bloc `plugins { }`) :

```kotlin
val appVersionName = "3.0"   // ← changer ici uniquement
```

Juste en dessous, dans `defaultConfig { }` :

```kotlin
versionCode = 1   // ← incrémenter de 1 à chaque nouvelle version
```

Ces deux lignes suffisent : le numéro se répercute automatiquement sur :
- le nom affiché à l'installation ("Résultats Bridge V3.0")
- le nom du fichier .apk généré (`ResultatsBridge-V3.0.apk`)

⚠️ Contrairement à V2, le bandeau en haut de l'application (`AppScaffold.kt`)
n'affiche pas encore le numéro de version — seule l'installation/le nom du
fichier le reflètent. Dis-le-moi si tu veux aussi l'ajouter au bandeau.

## Sur le site internet

V3 n'est pour l'instant pas distribuée via `save_www-resultats-bridge`
(aucune section de téléchargement V3 sur le site). Si un jour V3 est publiée
sur le site, il faudra ajouter un lien de téléchargement sur le même modèle
que celui de V2 dans `index.html`, section `<section id="telechargement">`.
