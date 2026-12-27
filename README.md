# RAJ Music Player 0.4

## Signing (once)
    keytool -genkeypair -v -keystore raj.jks -alias raj -keyalg RSA -keysize 2048 -validity 10000
    base64 -w0 raj.jks      (macOS: base64 -i raj.jks)
GitHub > Settings > Secrets and variables > Actions, add KEYSTORE_BASE64, KEY_ALIAS (raj),
KEYSTORE_PASSWORD (also use it as the key password). Back up raj.jks. Never commit it.
Then Actions > Build APK > Run workflow.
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

Not implemented: direct Spotify, Amazon Music or JioSaavn integration.
