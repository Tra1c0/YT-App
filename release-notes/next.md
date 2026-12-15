## Behoben
- Sicherheit (YouTube-Anmeldung): Sitzungs-Cookies werden beim Abspielen per Network-Interceptor nur noch direkt an `youtube.com` gesendet (kein Mitnehmen bei Weiterleitungen) und beim Abmelden sofort aus dem Cache geleert.
- Start-Schutz (`YtStartGuard`): Verschluckt keine fatalen Systemfehler oder Coroutine-Abbrüche mehr.

## Geändert
- Weniger Berechtigungen: Die App fordert unter Android 11+ keinen „Zugriff auf alle Dateien“ (`MANAGE_EXTERNAL_STORAGE`) mehr an; die Speicher-Bereinigung arbeitet über Scoped Storage und MediaStore.
- Schlankere Release-Builds: Emulator-Test-Hooks landen nicht mehr im Release-Code, 144 Runden-Stringdateien wurden fachlich zusammengeführt und Altlasten aus dem Repository entfernt.
