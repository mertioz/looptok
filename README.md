# LoopTok

Garde le son d’une vidéo TikTok sur ton téléphone et écoute-le en boucle, même hors ligne ou écran éteint.

**[Télécharger LoopTok pour Android (.apk)](https://github.com/mertioz/looptok/releases/latest/download/LoopTok.apk)**

Sur Android 10 ou plus récent, ouvre le fichier téléchargé et touche **Installer**. Si Android demande une autorisation à ton navigateur, tu peux l’accorder depuis l’écran d’installation.

## Utilisation

1. Dans TikTok, ouvre la vidéo ou la page du son, puis touche **Partager → LoopTok**. Si LoopTok n’apparaît pas, ouvre **Plus** dans le menu de partage ou colle le lien dans LoopTok avec **+**.
2. Retrouve l’audio dans **Mes sons** et touche **Lecture**. La boucle continue quand tu ouvres une autre application ou verrouilles l’écran. La notification multimédia permet de mettre la lecture en pause.
3. Pour obtenir un fichier indépendant, ouvre **⋯ → Exporter l’audio**. Le bouton **+** permet aussi d’importer un fichier audio ou vidéo depuis le téléphone.

Tu peux partager une vidéo publique même si TikTok n’affiche pas « Enregistrer la vidéo ». LoopTok essaie d’abord de conserver le son tel qu’on l’entend dans la vidéo, voix et montage compris. Si cette piste est inaccessible, l’app cherche le son associé et affiche **Son associé enregistré**. Cette piste peut avoir une durée différente ou ne pas inclure les voix ajoutées au montage. Les extraits sont sauvegardés dans le stockage privé de l’application.

## Éditeur de son

Dans **Mes sons**, touche **⋯ → Éditeur de son**. Déplace les poignées de la forme d’onde ou touche **Début** et **Fin** pour saisir les secondes. Le bouton de lecture joue la sélection en boucle.

- **Garder** conserve la sélection et coupe ce qui la précède et la suit.
- **Retirer** supprime le passage sélectionné et raccorde les deux côtés.

Tu peux répéter l’opération et annuler ou rétablir les coupes avec les flèches. **Enregistrer** remplace le son après confirmation. **Enregistrer en copie** ajoute un son « (modifié) » à la bibliothèque et conserve l’original.

Le montage est enregistré localement en WAV pour éviter une nouvelle compression avec perte. Il peut occuper plus d’espace que le fichier d’origine. L’éditeur accepte jusqu’à 512 Mo d’audio décompressé.

## Qualité et volume

Pour un MP4 TikTok classique, LoopTok recopie la piste AAC avec sa configuration et son timing. Pour une page de son, l’application utilise le fichier audio que TikTok fournit. La qualité disponible dépend de la source.

**Renforcé (+4 dB)** est activé par défaut. Il ajuste le niveau des sons calmes et applique un gain supplémentaire avec un limiteur de crêtes. Les boutons du téléphone règlent le volume multimédia. Dans **⋯ → Volume de lecture**, **Standard** permet d’écouter sans ce gain supplémentaire et **D’origine** restitue le niveau du fichier. Le choix est mémorisé par son. L’export conserve toujours le niveau enregistré.

Si tu avais déjà enregistré une vidéo avec LoopTok 1.0, partage à nouveau son lien pour actualiser sa piste audio. Son nom et sa place dans ta bibliothèque sont conservés.

Avec Python et FFmpeg installés, `python tools/verify_audio.py source.mp4 export.m4a` compare le profil du codec, les canaux, la fréquence d’échantillonnage, les données audio compressées et les échantillons décodés.

## Compilation

Ouvre le projet dans Android Studio avec le SDK Android 36 et un JDK 17 ou 21. Pour créer un APK de développement, lance `./gradlew assembleDebug` sur macOS ou Linux, ou `.\gradlew.bat assembleDebug` sous Windows. L’APK se trouve dans `app/build/outputs/apk/debug/`. La version de développement peut cohabiter avec la version publique.

## Licence

Le code de LoopTok est publié sous licence MIT. Les bibliothèques et la police embarquées conservent leurs licences respectives. [Licence MIT](LICENSE) · [Crédits des composants](app/src/main/assets/licenses/NOTICE.txt)
