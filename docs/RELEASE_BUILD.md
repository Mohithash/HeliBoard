# Reproducible APK builds

The debug and release workflows pin JDK 17, Android API 36, Android Build Tools 36.0.0, and NDK 28.0.13004108. Gradle dependencies are resolved from the checked-in wrapper and cached by the official Gradle action.

## Local builds

Set `JAVA_HOME` to JDK 17 or newer and `ANDROID_HOME` to an Android SDK containing the pinned packages, then run:

```shell
./gradlew testDebugNoMinifyUnitTest --tests "helium314.keyboard.ai.*"
./gradlew assembleDebug
./gradlew assembleRelease
```

Outputs are written beneath `app/build/outputs/apk/`. Debug APKs use Android's standard debug signing key. The release APK is unsigned unless it is signed outside Gradle.

## GitHub Actions signing

The release workflow always uploads an explicitly named unsigned APK. It additionally creates and verifies a signed APK only when all four repository secrets exist:

- `ANDROID_KEYSTORE_BASE64`: base64 of the complete Java/PKCS12 keystore file.
- `ANDROID_KEYSTORE_PASSWORD`: password used to open the keystore.
- `ANDROID_KEY_ALIAS`: alias of the release signing key.
- `ANDROID_KEY_PASSWORD`: password for the release signing key.

Create and retain the signing key outside the repository. Never commit a keystore, passwords, a base64 keystore, or generated secret files. Losing the release key prevents signing future upgrades for the same application identity.

The workflow does not expose signing secrets to pull-request jobs. For tag and manual builds, it injects them only into the signing step, decodes the keystore into the runner's temporary directory, deletes it after signing, verifies the signed APK with `apksigner`, and uploads SHA-256 checksums. Pull requests therefore produce only the unsigned artifact.

## Release checklist

1. Confirm AI unit tests and both APK workflows pass for the exact commit.
2. Complete `docs/AI_DEVICE_TEST_MATRIX.md` on physical devices or emulators.
3. Install and smoke-test the signed candidate as an upgrade and as a clean installation.
4. Verify the APK signature and SHA-256 checksum independently.
5. Keep API keys and test text out of logs, screenshots, exported configuration, and issue reports.
