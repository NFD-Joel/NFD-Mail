# NFD Mail

Mail-Client für Android/GrapheneOS (ab Android 10). Keine Google-Dienste, kein Tracking, kein eigener Server.

**Stand:** 0.1, frühe Testversion.

- Gemeinsamer Posteingang und ein eigener pro Konto
- Sortierung nach Datum, Ungelesen, Absender oder Konto
- iCloud, Gmail, Outlook/Hotmail und jedes andere IMAP-Konto
- Passwörter verschlüsselt mit dem Android Keystore, externe Bilder blockiert

## Installieren

APK unter **Releases** herunterladen und öffnen. Jeder Push auf `main` baut automatisch eine neue Version.

## Eigener Signaturschlüssel (vor der ersten Installation empfohlen)

Ohne eigenen Schlüssel ist jeder Build anders signiert. Android lehnt Updates dann ab, und du müsstest die App
vorher deinstallieren.

```bash
keytool -genkeypair -keystore ~/nfdmail.jks -storetype PKCS12 -alias nfdmail -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=NFD Mail"
base64 -w0 ~/nfdmail.jks
```

Im Repo unter Settings > Secrets and variables > Actions anlegen:

- `KEYSTORE_B64`: Ausgabe des zweiten Befehls
- `KEYSTORE_PASSWORD`: das vergebene Passwort

`nfdmail.jks` sichern und nie ins Repo legen. Danach unter Actions > "APK bauen" neu starten.

## Konten

**iCloud:** Als Adresse die @icloud.com-Adresse nehmen, nicht die Apple-ID (falls die z. B. auf Gmail lautet).
App-spezifisches Passwort auf account.apple.com unter "Anmeldung und Sicherheit" erzeugen. Bei iCloud mit eigener
Domain die @icloud.com-Adresse ins Feld "Benutzername" eintragen.

Ändert man das Passwort des Apple Accounts, widerruft Apple alle App-Passwörter. Dann ein neues erstellen und in der
App unter Konten das Konto antippen.

**Gmail:** App-Passwort auf myaccount.google.com/apppasswords erzeugen (Bestätigung in zwei Schritten nötig).

**Outlook/Hotmail:** Braucht eine eigene Client-ID.

1. In den Outlook.com-Einstellungen unter Weiterleitung und IMAP den IMAP-Zugriff einschalten.
2. entra.microsoft.com > App-Registrierungen > Neue Registrierung.
3. Kontotyp: beliebiges Organisationsverzeichnis **und persönliche Microsoft-Konten**. Umleitungs-URI leer lassen.
4. Unter Authentifizierung "Öffentliche Clientflows zulassen" auf Ja.
5. "Anwendungs-ID (Client)" kopieren und in der App eintragen.

**Anderes:** Serverdaten vom Anbieter. Unverschlüsselte Verbindungen lehnt die App ab.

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

Push, Anhänge öffnen und senden, Suche, andere Ordner als der Posteingang, Weiterleiten.
