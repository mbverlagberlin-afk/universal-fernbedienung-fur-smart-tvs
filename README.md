# Zappwerk

Universalfernbedienung für Smart-TVs. Native Android-App (Kotlin, Jetpack Compose), ab Android 8.0.

| System | Verbindung | Kopplung | Einschränkungen |
|---|---|---|---|
| Samsung (Tizen, ab 2016) | WebSocket 8001/8002 | Am TV „Zulassen“ | – |
| LG (webOS) | WebSocket 3000/3001 | Am TV bestätigen | – |
| Android TV / Google TV | TLS 6466/6467 | 6-stelliger Code | – |
| Roku | HTTP 8060 (offiziell dokumentiert) | keine | Lautstärke, Sender und Ein/Aus nur bei Roku-TVs |
| Fire TV | HTTPS 8080 (nicht dokumentiert) | 4-stellige PIN | keine Lautstärke- und Sendertasten |

Einschalten aus dem Tiefschlaf geht per Wake-on-LAN. Das muss am Fernseher erlaubt sein, und die App
muss vorher einmal verbunden gewesen sein, um die MAC-Adresse zu kennen.

## Aufbau

- `core/` – TV-Protokolle, Suche, Verbindungssteuerung. Reines Kotlin, ohne Android.
- `app/` – Oberfläche, Speicherung, mDNS-Suche.
- `store/` – Texte und Bilder für Google Play. `docs/` – Datenschutzerklärung als Webseite.

Fernseher nutzen selbstsignierte Zertifikate. Die App merkt sich beim Koppeln den Fingerabdruck und
lehnt später jedes andere Zertifikat ab (`core/.../Tls.kt`).

## Bauen und testen

Benötigt JDK 21 (für die Tests) und das Android-SDK mit Plattform 37.1, zum Beispiel über Android Studio.

```bash
./gradlew :app:assembleDebug
```

```bash
./gradlew :core:test :app:testDebugUnitTest :app:lintRelease
```

Die UI-Tests legen Bilder aller Ansichten in `app/build/screenshots/` ab.

## Neue Version herausgeben

Die App steht im App Store von OneBerlinMedia: https://oneberlinmedia.de/app-store/#zappwerk

Sie sucht zweimal am Tag und beim Öffnen in `update/version.json` nach einer neuen Version (`Updater.kt`). Ab Android 12
spielt sie Updates ohne Rückfrage ein, sobald man es ihr einmal erlaubt hat und solange man sie nicht gerade benutzt.
Auf älteren Geräten bestätigt man jedes Update. Prüfsumme, Paketname und Signatur müssen stimmen.

**Der Signaturschlüssel liegt nicht in diesem Repo.** Ohne ihn sind keine Updates möglich. Zertifikat (SHA-256): `3a3a1f2a…5692`.

1. `keystore.properties` und `zappwerk.p12` aus der Sicherung holen und in `keystore.properties` den Pfad `storeFile` anpassen.
   Beide Dateien werden nicht eingecheckt.
2. In `app/build.gradle.kts` `versionCode` und `versionName` erhöhen.
3. Bauen und bereitstellen, danach alles auf `main` hochladen:

```bash
./gradlew :app:assembleRelease && python3 update/bereitstellen.py "Was ist neu"
```

`.github/workflows/update.yml` prüft das Update auf Android 11, 14 und 16.

Für Google Play bräuchte es eine eigene Fassung ohne Updater, weil Google eigene Updates verbietet. Texte und Bilder dafür
stehen in `store/`.

`targetSdk` ist 36. Ab 37 verlangt Android für Zugriffe im Heimnetz die Laufzeitberechtigung
`ACCESS_LOCAL_NETWORK`; sie muss vor dem Umstieg eingebaut werden.
