# Signing

Release builds are signed with a key that is not in this repository. Without it, `./gradlew :app:dist` still works and signs with your local debug key; such a build cannot update an official one.

To sign with the release key, create `keystore.properties` next to `settings.gradle.kts`, or pass `-PtoneSigning=/path/to/keystore.properties`:

```
storeFile=tone-release.p12
storePassword=...
keyAlias=tone
keyPassword=...
```

`storeFile` is relative to that file. Then run `tools/sign_release.sh dist/Tone-<version>.apk /path/to/keystore.properties`.

Versions up to 0.3.3 used an older key, which was kept in this repository and must no longer be trusted. `app/signing/lineage.bin` is the signed statement that the current key replaces it, but in practice a phone with 0.3.3 or older refused the update. Uninstall the old version first, then install the new one; settings are lost. The old key cannot sign updates for 0.3.3.1 or later.
