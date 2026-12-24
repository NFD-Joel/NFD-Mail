# NFD Mail

Mail-Client für Android/GrapheneOS (ab Android 10). Keine Google-Dienste, kein Tracking, kein eigener Server.

**Stand:** 0.12, frühe Testversion.

- App-Icon in 16 Farben, wählbar in den Einstellungen
- Gemeinsamer Posteingang und ein eigener pro Konto
- Sortierung nach Datum, Ungelesen, Absender oder Konto
- iCloud, Gmail, Outlook/Hotmail und jedes andere IMAP-Konto
- Ordner pro Konto: Inbox, Unread, Sent, Drafts, Archive, Spam, Trash
- Anhänge öffnen, speichern und mitschicken, Antworten, Allen antworten, Weiterleiten, Bcc
- Automatische und eigene Kategorien, abschaltbar und nur in der App
- Newsletter abbestellen
- Signatur pro Konto, Adressvorschläge ohne Zugriff auf Kontakte, Senden rückgängig machen
- App-Sperre mit Fingerabdruck, Link-Prüfung vor dem Öffnen
- Suche auf dem Server, auch im Text der Mails
- Unterhaltungen
- Widget mit Zahl der ungelesenen Mails und den drei neuesten
- Mehrere Mails auswählen, Vorschau in der Liste, Dunkelmodus auch für HTML-Mails
- Bilder direkt in der App ansehen, Senden im Hintergrund
- Entwürfe, auch nach einem Absturz wieder da
- Helles und dunkles Aussehen in Grau, farbige Absender-Quadrate abschaltbar unter Settings > Color accents
- Wischgesten, frei wählbar unter Settings
- Passwörter verschlüsselt mit dem Android Keystore, externe Bilder blockiert

## Installieren und aktualisieren

[Obtainium](https://github.com/ImranR98/Obtainium) installieren, dort "Add App" wählen und diese Adresse eintragen:

```
https://github.com/NFD-Joel/NFD-Mail
```

Obtainium meldet danach jede neue Version. Ohne Obtainium: APK unter **Releases** herunterladen.
Jeder Push auf `main` baut eine neue Version, sobald der Signaturschlüssel hinterlegt ist.

## Signaturschlüssel (einmalig, nötig für Releases)

Android nimmt Updates nur an, wenn sie mit demselben Schlüssel signiert sind. Ohne hinterlegten Schlüssel baut und
testet GitHub nur, veröffentlicht aber kein Release.

```bash
PW=$(openssl rand -hex 24)
keytool -genkeypair -keystore ~/nfdmail.jks -storetype PKCS12 -alias nfdmail -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=NFD Mail" -storepass "$PW"
echo "KEYSTORE_PASSWORD:"; echo "$PW"
echo "KEYSTORE_B64:"; base64 -w0 ~/nfdmail.jks; echo
```

Im Repo unter Settings > Secrets and variables > Actions anlegen:

- `KEYSTORE_B64`: der lange Block
- `KEYSTORE_PASSWORD`: das ausgegebene Passwort

`nfdmail.jks` und das Passwort sichern und nie ins Repo legen. Danach unter Actions > "APK bauen" neu starten.

## Konten

**iCloud:** Als Adresse die @icloud.com-Adresse nehmen, nicht die Apple-ID (falls die z. B. auf Gmail lautet).
App-spezifisches Passwort auf account.apple.com unter "Anmeldung und Sicherheit" erzeugen. Bei iCloud mit eigener
Domain die @icloud.com-Adresse ins Feld "User name" eintragen.

Ändert man das Passwort des Apple Accounts, widerruft Apple alle App-Passwörter. Dann ein neues erstellen und in der
App unter Settings das Konto antippen.

**Gmail:** App-Passwort auf myaccount.google.com/apppasswords erzeugen (Bestätigung in zwei Schritten nötig).

**Outlook/Hotmail:** Braucht eine eigene Client-ID.

1. In den Outlook.com-Einstellungen unter Weiterleitung und IMAP den IMAP-Zugriff einschalten.
2. entra.microsoft.com > App-Registrierungen > Neue Registrierung.
3. Kontotyp: beliebiges Organisationsverzeichnis **und persönliche Microsoft-Konten**. Umleitungs-URI leer lassen.
4. Unter Authentifizierung "Öffentliche Clientflows zulassen" auf Ja.
5. "Anwendungs-ID (Client)" kopieren und in der App eintragen.

**Other:** Serverdaten vom Anbieter. Unverschlüsselte Verbindungen lehnt die App ab.

## GrapheneOS

- **Netzwerk** muss erlaubt sein (Schalter beim Installieren oder in den App-Infos). **Sensoren** kann aus.
- Die Schalter gegen dynamisches Laden von Code (Speicher und Dateien) und WebView-JIT dürfen auf "blockiert" stehen.
- Der Kompatibilitätsmodus für Exploit-Schutz sollte nicht nötig sein.
- Lässt sich das App-Passwort nicht einfügen, in den App-Infos den Zugriff auf die Zwischenablage erlauben.
- Stürzt der WebView ab, zeigt die App die Mail als Text.
- Backups enthalten keine Kontodaten. Nach einem Gerätewechsel Konten neu einrichten.

## Wo was steht

- `core/Arrange.kt`: Sortierung und Gruppierung
- `core/Model.kt`: Anbieter und Serverdaten
- `data/MailService.kt`: IMAP und SMTP
- `data/AccountStore.kt`: Konten und verschlüsselte Passwörter
- `ui/`: Oberfläche

## Noch nicht drin

Benachrichtigungen bei neuen Mails.
