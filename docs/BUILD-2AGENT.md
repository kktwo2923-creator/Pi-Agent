# 2Agent · Build & release

## Android development

Use JDK 21 for Robolectric API 36 (Android bytecode still targets JVM 17), Node 22.19+, npm, Python 3.11+, Android SDK 35 and 36, Build Tools 35.0.0 and NDK 27.2.12479018. Use the Gradle wrapper. Run from the repository root on a supported Linux host:

```sh
python3 -B -m unittest discover -s scripts/tests -p 'test_*.py' -v
(cd pi-bridge && npm ci --ignore-scripts --legacy-peer-deps && npm run check && npm test)
./gradlew :shared:testDebugUnitTest :app:testDebugUnitTest --stacktrace
./gradlew :app:assembleDebug
```

`app/build/outputs/apk/debug/app-debug.apk` is development-signed (`com.baimoqilin.aether.debug`). `./gradlew :app:assembleRelease` produces an **unsigned** `com.baimoqilin.aether` arm64 APK. An unsigned artifact is for inspection or subsequent signing only. Keep the same signing identity for all updates. The namespace and internal Aether-compatible APIs are intentionally unchanged.

## Stable Android releases

The Android workflow tests and builds on qualifying pushes to `main` or `feat/2agent-*`, and on manual dispatch. A branch build has read-only repository access and never receives release signing credentials. Tag builds run the same checks. Only a new `vMAJOR.MINOR.PATCH` tag in the canonical repository can enter the release stage. Configure GitHub's `android-release` environment with restricted tag access and required reviewers. Use its four environment secrets:

- `TWOAGENT_KEYSTORE_BASE64` — base64 encoded release keystore (single line)
- `TWOAGENT_STORE_PASSWORD` — keystore password
- `TWOAGENT_KEY_ALIAS` — signing alias
- `TWOAGENT_KEY_PASSWORD` — private key password

Do not commit signing files or log their contents. Bump Android version name/code and iOS release/build versions together. Review the tested commit, then create the matching version tag when ready to publish. The release job verifies the APK identity and version against the tag, aligns and signs the APK outside of Gradle, verifies signature and alignment, and publishes the signed APK plus `SHA256SUMS` without replacing existing releases. Missing secrets or a version mismatch abort publication. Normal branch builds are **not** a release.

## iOS

Use a Mac with Xcode, the pinned submodules (`git submodule update --init --recursive`), XcodeGen and the prerequisites in `.github/workflows/pr-check.yml`. Run `scripts/bootstrap-ios.sh` before the Xcode build. The project/scheme remain `Aether`; the app and file provider identifiers are `top.ktwo.twoagent` and `top.ktwo.twoagent.fileprovider`. Register both and authorize `group.top.ktwo.twoagent` in your provisioning profiles. Do not commit team-specific signing settings. Simulator checks do not validate device entitlements.

## Manual smoke check

Open the same chat in Pi and FreeHand, generate a linked document, switch engines and inspect the folder button. Check duplicate paths, a missing file, two folders containing the same name, a code block with a sample link, and switching chats. On narrow screens test large text, dark mode, landscape and the keyboard. Verify that Phone Use and Chrome are not offered in FreeHand, and that previously selected Pi options return on switching back. For an Android in-place upgrade verify `com.baimoqilin.aether`, matching signer and increasing version code, then check the original UID, chat data and workspace. Do not uninstall or reset the old app. The separate preview package `top.ktwo.twoagent` cannot be upgraded by this APK.
