# Releasing Bhavishya

This repo now assumes a single stable release signing key. The current repository is [Krishu7827/bhavishya-agentic](https://github.com/Krishu7827/bhavishya-agentic); `origin` should point there before pushing branches or release tags.

The Bhavishya working-tree build outputs `Bhavishya_v<version>_<timestamp>.apk`, without changing the application ID, version or signing configuration. It does not automatically check upstream PokeClaw releases. https://bhavishya.site/ is a user-opened support link, not an update feed. Keep root `LICENSE` and `NOTICE` intact: the generated assets task packages them under `assets/legal/` for every variant. Verify those entries and the existing signing/upgrade QA before distribution; an APK filename change alone is not a new release.

Once a public APK is shipped with that key, every later public APK must use the same key or Android will reject in-place upgrades.

## 1. Prepare the stable keystore once

Generate one long-lived release keystore and keep it outside the repo.

Recommended local inputs:

```bash
export KEYSTORE_FILE=/absolute/path/to/bhavishya-release.keystore
export KEYSTORE_PASSWORD=...
export KEY_ALIAS=bhavishya-release
export KEY_PASSWORD=...
```

`app/build.gradle.kts` reads these values from either:

1. environment variables, or
2. `local.properties`

Do not commit either the keystore or the secrets. Existing keystore names, key aliases, `BHAVISHYA_VERSION_*` build variables, and the `site.bhavishya.agent` package are compatibility identifiers, not public branding; do not rename or replace them as part of a documentation update.

## 2. Mirror the same key into GitHub Actions

The tag-based release workflow expects these repo secrets:

- `ANDROID_KEYSTORE_B64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

`ANDROID_KEYSTORE_B64` should be the base64-encoded keystore file:

```bash
base64 -w 0 "$KEYSTORE_FILE"
```

Without these secrets, `.github/workflows/release.yml` will fail closed and refuse to publish a public APK.

## 3. Prepare a release

1. Update `versionCode` and `versionName` in `app/build.gradle.kts`
2. Add the changelog entry in `README.md`
3. Build locally first:

```bash
./gradlew :app:assembleRelease
sha256sum app/build/outputs/apk/release/*.apk
```

4. Smoke-test the signed APK on a device
5. Push `main`
6. Push the tag:

```bash
git tag -a vX.Y.Z -m "vX.Y.Z"
git push origin vX.Y.Z
```

The GitHub Actions workflow will then create the GitHub Release, upload the signed APK, and attach `SHA256SUMS.txt`.

## Optional: local upgrade smoke test

To verify that the next public build can upgrade in place over the current signed build, create a temporary local build with the same key and a higher version:

```bash
export BHAVISHYA_VERSION_CODE=15
export BHAVISHYA_VERSION_NAME=0.5.1-upgrade-test
./gradlew --no-daemon :app:assembleRelease -x lintVitalRelease -x lintVitalAnalyzeRelease -x lintVitalReportRelease
```

Then install the signed baseline APK first, followed by the higher-version APK with `adb install -r ...`.

## 4. Known historical upstream limitation

The following describes the original upstream release history, not a new Bhavishya release. The old public debug-signing path and the later public `v0.5.0` APK were signed with different keys.

That mismatch is already shipped, so Android cannot retroactively upgrade those installs in place without the original lost signing key. For that cohort, the only honest path is:

- show the in-app update prompt
- explain that Android may require a one-time uninstall + reinstall

Stable signing for the public `v0.6.x` line prevents this problem from repeating.
