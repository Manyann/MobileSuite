# Oscillo Pro

Oscilloscope audio pour Android 8 à 16, réécrit en Kotlin + Jetpack Compose. Il reprend les fonctions d'Oscilloscope Pro 2 (NFX Development) et en ajoute d'autres. Tout est gratuit, sans achat intégré.

## Fonctionnalités

**Reprises de l'original**
- Acquisition en temps réel sur le micro, en PCM float, avec la source « Brut » (UNPROCESSED) quand le téléphone la propose : pas d'AGC, pas de filtrage.
- Gestes : un tap met en pause ou relance. Un pincement horizontal règle la base de temps, un pincement vertical règle les V/div. Un glissement vertical déplace la voie.
- Mémoire tampon. L'original avait 1 s, ici elle se règle de 1 à 60 s. À l'arrêt, on peut naviguer et zoomer dans toute la mémoire.
- Fréquence instantanée et fréquence moyenne (moyenne glissante).
- Trigger avancé : modes Auto, Normal et Impulsion (single). Front montant, descendant ou les deux. Niveau réglable en glissant le repère T, hystérésis anti-bruit, holdoff, position 10 à 90 %.
- Curseurs de mesure en temps, en tension ou les deux, avec Δt, 1/Δt et ΔV.
- Sauvegarde et rappel des signaux (format `.osc`), avec renommage, suppression et partage.

**Nouveautés**
- 2 voies, avec le micro stéréo ou une interface audio USB. Mode **XY** (Lissajous) avec rémanence.
- Voie mathématique : CH1+CH2, CH1−CH2 ou CH1×CH2.
- Trace de **référence** : un signal enregistré s'affiche en gris par-dessus le direct.
- **Mesures automatiques** : Vpp, Vmax/Vmin, moyenne, RMS, RMS AC, fréquence, période, rapport cyclique, temps de montée et de descente, déphasage CH1→CH2.
- **Export** CSV (fenêtre visible ou mémoire complète) et PNG de l'écran, vers Téléchargements ou Images, ou par la feuille de partage.
- **Calibration** en volts réels à partir d'un signal d'amplitude connue. Couplage AC/DC, sonde ×1/×10, inversion de voie.
- Autoset, mode Roll pour les bases de temps lentes, fréquence d'échantillonnage de 8 à 192 kHz (selon le matériel), choix du périphérique d'entrée.
- Interface adaptée au portrait et au paysage. Les réglages sont conservés d'un lancement à l'autre.

## Compiler

### Avec Android Studio
1. Ouvrez le dossier `OscilloPro` (File › Open).
2. Attendez la synchronisation Gradle. Le SDK 35 est téléchargé si besoin.
3. Lancez **Run ▶** sur un téléphone branché en mode développeur, ou choisissez **Build › Build APK(s)**.

### En ligne de commande
```
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # tests du moteur de mesure
```

### Sans rien installer (GitHub Actions)
Poussez le projet sur un dépôt GitHub. Le workflow `.github/workflows/build.yml` lance les tests, compile l'APK debug et l'APK release, puis les met en artefact téléchargeable dans l'onglet **Actions**.

## Architecture

```
audio/AudioEngine.kt      AudioRecord float, stéréo avec repli mono, sélection du périphérique
dsp/RingBuffer.kt         tampon circulaire 2 voies
dsp/Trigger.kt            détection de déclenchement (hystérésis, holdoff, interpolation)
dsp/Measurements.kt       mesures automatiques
dsp/Frames.kt             capture + décimation min/max pour l'affichage
data/                     réglages, préférences, sauvegarde .osc, export CSV/PNG
ui/ScopeViewModel.kt      boucle d'acquisition à 30 i/s, modes Run/Stop/Single, mémoire
ui/ScopeRenderer.kt       dessin de l'écran, partagé avec l'export PNG
ui/ScopeDisplay.kt        gestes
ui/ControlPanel.kt        onglets de réglages
```

## Matériel et sécurité
- L'entrée micro accepte environ **1 V maximum**. Pour mesurer un circuit, placez un diviseur de tension (par ex. 1 MΩ / 100 kΩ) et deux diodes tête-bêche en protection.
- **Ne mesurez jamais le secteur ni une tension dangereuse.**
- La bande passante est limitée par le convertisseur audio : environ 20 Hz à 20 kHz. La plupart des téléphones coupent le continu, donc le couplage DC n'est réel qu'avec une interface USB couplée DC.
- Pour avoir 2 vraies voies, il faut une carte son USB stéréo. Le micro stéréo du téléphone, quand il existe, donne 2 micros internes.
