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

## Release für Google Play

1. Einmalig einen Upload-Schlüssel erzeugen und **außerhalb des Repositorys sichern**:

   ```bash
   keytool -genkeypair -v -keystore upload.jks -alias upload -keyalg RSA -keysize 2048 -validity 10000
   ```

2. `keystore.properties` im Projektordner anlegen (wird nicht eingecheckt):

   ```properties
   storeFile=upload.jks
   storePassword=…
   keyAlias=upload
   keyPassword=…
   ```

3. `versionCode` in `app/build.gradle.kts` erhöhen und das Bundle bauen:

   ```bash
   ./gradlew :app:bundleRelease
   ```

4. `app/build/outputs/bundle/release/app-release.aab` in der Play Console hochladen.
   Weiteres in [store/play-store.md](store/play-store.md).

`targetSdk` ist 36. Ab 37 verlangt Android für Zugriffe im Heimnetz die Laufzeitberechtigung
`ACCESS_LOCAL_NETWORK`; sie muss vor dem Umstieg eingebaut werden.
