# RAJ Music Player 0.7
Providers: Audius, Jamendo (client ID in Settings), Internet Archive (uploader-declared CC licences).
Online search uses Audius (no key needed). Optional secret JAMENDO_CLIENT_ID enables matching of imported lists.

## Signing (once)
    keytool -genkeypair -v -keystore raj.jks -alias raj -keyalg RSA -keysize 2048 -validity 10000
    base64 -w0 raj.jks      (macOS: base64 -i raj.jks)
GitHub > Settings > Secrets and variables > Actions, add KEYSTORE_BASE64, KEY_ALIAS (raj),
KEYSTORE_PASSWORD (keystore password). If the private-key password is different, also add KEY_PASSWORD. Back up raj.jks. Never commit it.
Then upload the project while preserving the `.github/workflows/build.yml` folder path. In GitHub, confirm the workflow appears under Actions, then choose Build APK > Run workflow.
An app installed from an APK signed with another key must be uninstalled once (this erases its data).

## Checklist (mark only after doing it)
- [ ] GitHub build and unit tests pass
- [ ] Local audio; local video; full screen
- [ ] Screen locked playback and lock-screen controls
- [ ] Call pauses; unplugging headphones pauses
- [ ] Queue, shuffle, repeat, resume after reopening
- [ ] CSV import; Spotify JSON import
- [ ] Jamendo match, licence, Source link, offline download in flight mode
- [ ] Refresh on open and on return
- [ ] Second workflow run installs over the first and keeps playlists

Not implemented: direct Spotify, Amazon Music or JioSaavn integration. The app only opens those services for listening/search where direct access is not permitted. Online full-track availability depends on each provider's catalogue and licence; no app can guarantee every commercial song for free.
