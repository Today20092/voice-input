# Development and releases

[Back to the README](../README.md)

## Contributing

Bug reports, device testing, documentation fixes and focused pull requests are welcome. Search [existing issues](https://github.com/Today20092/voice-input/issues) before opening one. For a larger feature or new model, discuss its use case in an issue first, including its download size, runtime needs and license.

For a bug, include the app version, phone and Android version, keyboard/editor, selected model and language, reproduction steps, and expected versus actual behavior. Mention microphone or headset routing when relevant. Review diagnostic exports before sharing and remove private audio, transcripts and personal details.

For model testing, report recording length, time from Stop to final text, recognition errors and any memory or heat problems. State whether results come from this Android app or a publisher benchmark. A report with a clear procedure is more useful than an unsupported speed or accuracy ranking.

For code changes, read [AGENTS.md](../AGENTS.md), link the relevant GitHub issue, keep changes focused and preserve upstream attribution and model notices. Follow the build steps below and run the unit tests and lint for affected code. Changes to microphone routing, text insertion or model inference also need device evidence; document any checks you could not perform. Do not commit signing keys, private recordings or local SDK configuration.

## Git workflow

Main-only: one task = one branch = one pull request into `master` (this repository's name for the main branch). Older documents and issues mention a `development` branch; it was retired on 2026-12-29. Start from `origin/master` instead. Its last commits, PRs #65 and #66, reached `master` inside the squash commit of #68; their separate history is kept in the tag `archive/development-2026-12-29`.

1. **Worktree.** Work in a T3-managed worktree based on current `origin/master` (`git fetch` first). A thread on the main checkout moves itself with `t3_worktree_handoff` before editing. Without host tools: `git worktree add -b <type>/<scope> <path> origin/master`, then initialize the submodules. For a local build, copy the ignored `local.properties` from the main checkout. Before deleting a branch, check that no open PR uses it as its base (`gh pr list --base <branch>`), because GitHub closes those PRs.
2. **Commit, never stash.** The stash is shared by every worktree; commit work in progress instead.
3. **Finish with a PR, unasked.** Every code task ends with a commit and a PR to `master`, titled as a Conventional Commit (`feat: …`, `fix: …`). Opening a PR is safe.
4. **Checks.** [pr-checks.yml](../.github/workflows/pr-checks.yml) runs the catalog and tool tests, Harper tests, standalone unit tests, lint and Android-test compilation; a documentation-only PR skips the Android and Harper steps. Watch its `pr-ok` check and fix failures until it passes. It does not build or inspect the APK; the release workflow does that after the merge. Report device checks as run or not run.
5. **Merge on request.** Merge only when the owner asks, after `pr-ok` passes, with a squash merge (the PR title becomes the commit). Release PRs and tags always wait for the owner. Advance a local `master` with `git pull --ff-only`; never rewrite pushed history.
6. **Release triggers.** A push to `master` runs [release-apk.yml](../.github/workflows/release-apk.yml) (build and CI artifacts). If `catalog/v1/models.json` changed, it also runs [publish-model-catalog.yml](../.github/workflows/publish-model-catalog.yml), which sends the new catalog to users. APKs publish only on `v*` tags or a manual dispatch with `beta_tag`. Before a release, check `gh release list` and `gh run list --workflow release-apk.yml`: a draft or running release belongs to another thread.
7. **Repository controls.** `master` requires a pull request and a passing `pr-ok`, and blocks force pushes and deletion, for administrators too. A PR does not have to be up to date with `master`, because `master` runs the full release checks after each merge and publishing an APK is a separate step. Only squash merges are allowed, titled by the PR, and head branches are deleted on merge. Auto-merge is off because the owner decides each merge.
8. **Cleanup.** After merge, remove the worktree through T3 (or `git worktree remove`) once no uncommitted or unmerged work remains. Historical branch tips can be kept as `archive/<branch>` tags.

The release workflow repeats the PR checks and adds model, signature and package checks. Benchmark changes under `tools/s1_speculation/` additionally use the manually dispatched `s1-speculation-proof.yml` workflow. Android-test compilation does not replace device testing.

The [October 30 branch cleanup](branch-cleanup-2026-10-30.md) records what was recovered from retired branches.

### Pictures for every improvement

The maintainer wants to see each app improvement, not only read about it (2027-01-01). Put a picture in the pull request body and in the release notes:

- Speed, size or accuracy: a chart of measured results that names the phone and what was timed. Copy [this example](screenshots/v1.4.14/faster-rewrite-speed.html) and save it as a PNG.
- A new or changed page: a picture of it from `AllPagesScreenshotsTest`, or before and after pictures.

Save them in `docs/screenshots/v<version>/`; the release workflow attaches that folder's PNG files to the stable release. Pull request bodies and release notes need full `raw.githubusercontent.com` addresses, with the commit in a pull request and the tag in release notes. Use example data, never real dictations.

## Low-memory workflow

When the maintainer requests low memory or sets a RAM limit, perform compilation, tests, lint, native/model checks and APK assembly in GitHub CI. Keep local work to source edits and lightweight static checks. Use a connected phone, an emulator or local heavyweight builds only after the user explicitly allows their memory use; a connected device alone is not permission.

After the applicable CI checks pass, publish the signed APK as a GitHub prerelease beta for the maintainer to install and test later. Retain the tested commit and CI links, and clearly list device/emulator checks that have not run. Compiling Android tests does not execute them or satisfy physical-device release gates. Keep the production application ID/signing configuration so installing the beta preserves existing data; stable promotion remains a separate decision.

## Build locally


Install JDK 21, Android SDK platform 37.0, build tools `37.0.0`, NDK `28.2.13676358`, and CMake `3.22.1`. Initialize the repository's submodules. Point `local.properties` at your Android SDK, or set `ANDROID_HOME`. On Windows, use `git -c core.longpaths=true submodule update --init --recursive` to check out the nested native dependencies.

The Gradle wrapper and Android Gradle Plugin are configured in `gradle/wrapper/gradle-wrapper.properties`, `build.gradle` and `app/build.gradle`; [the merge record](testing/upstream-master-integration-2026-10-30.md) describes the original upstream integration. The app keeps its existing target SDK, package IDs, version sequence, model defaults, and native-runtime pins.
Native Harper builds also require Rust `1.101.0` with the `aarch64-linux-android` target. Install them with `rustup toolchain install 1.101.0 --profile minimal` and `rustup target add --toolchain 1.101.0 aarch64-linux-android`. Install Python 3 and run `python3 tools/harper_notices.py` before packaging outside CI (use `python` on Windows if that is your Python 3 command). See [Harper's notice](third-party/Harper-NOTICE.md) for the native integration.

On macOS or Linux:

```bash
git submodule update --init --recursive
./gradlew :app:assembleDevDebug
./gradlew :app:testDevDebugUnitTest :app:lintDevDebug
```

On Windows, use `.\gradlew.bat` in place of `./gradlew`.

Debug APKs are written to `app/build/outputs/apk/dev/debug/`. For a development build with bundled Parakeet assets, add `-PbundleParakeetModel=true`.

Standalone builds use `:app:assembleStandaloneRelease` and write to `app/build/outputs/apk/standalone/release/`. GitHub Actions supplies the release signing configuration, runs release unit tests, and verifies the APK signature and ARM64 native libraries.

## Model catalog publishing and signing

The app reads its list of downloadable models from a JSON catalog:

- `app/src/main/assets/model-catalog.json` is bundled in the APK.
- `catalog/v1/models.json` is the copy that installed apps can download with **Check for new models**.

Both files must be valid, and the `catalogVersion` of `catalog/v1/models.json` must not be lower than that of the bundled asset; the release workflow and a unit test check this. Between releases, `catalog/v1/models.json` can move ahead, and phones get the new models without a new APK. Before the next release, copy it over the bundled asset and update the matching Kotlin declarations.

The app accepts a downloaded catalog only with a valid ECDSA P-256 signature. A build without a public key still works, but it refuses every downloaded catalog and keeps the bundled one.

### Create the signing key

Do this once, in a folder outside the repository:

```bash
openssl ecparam -name prime256v1 -genkey -noout -out catalog-key.pem
openssl pkey -in catalog-key.pem -pubout -outform DER | openssl base64 -A
```

The second command prints the public key as one line of base64 (X.509 SPKI). Add two GitHub Actions secrets:

- `MODEL_CATALOG_SIGNING_KEY_PEM`: the full contents of `catalog-key.pem`
- `MODEL_CATALOG_PUBLIC_KEY`: the base64 line

**Never commit the private key.** Keep an offline backup. An installed app trusts only the public key it was built with, so a new key pair works only after users install an APK that contains the new public key.

Release CI takes the public key from the `MODEL_CATALOG_PUBLIC_KEY` secret, and a tagged or beta release fails without it. To put the key in a local APK, use one of these. The Gradle property wins if both are set.

- Add `catalog-signing.properties` at the repository root with the line `publicKey=<base64 line>`.
- Pass `-PmodelCatalogPublicKey=<base64 line>` to Gradle.

`-PmodelCatalogUrl=<https URL>` selects another catalog for testing. The app downloads the signature from the same URL with `.sig` added.

### Publish a catalog change

1. Edit `catalog/v1/models.json`, or let the import tool draft an entry. For example:

   ```bash
   python3 tools/import_catalog_model.py --source handy-models --model-id <id> --quant Q4_K_M --insert-into catalog/v1/models.json
   ```

2. Review the wording, license and language policy. If you edited the file by hand, increase `catalogVersion`.
3. Validate it. `--check-urls` also checks every download:

   ```bash
   python3 tools/validate_model_catalog.py --check-urls catalog/v1/models.json
   ```

4. Merge the change to `master`. [`publish-model-catalog.yml`](../.github/workflows/publish-model-catalog.yml) validates and signs the catalog, then uploads `models.json` and `models.json.sig` to the `model-catalog-v1` release. It does not build an APK. Without the signing secret, or with a manual `dry_run`, it only uploads an unsigned workflow artifact.

## Releases and repository

[`master`](https://github.com/Today20092/voice-input/tree/master) contains the current source; follow [the Git workflow](#git-workflow). Release tags preserve the source for published APKs. Historical downloads remain in [GitHub Releases](https://github.com/Today20092/voice-input/releases).

The [release workflow](../.github/workflows/release-apk.yml) builds on configured branch pushes and `v*` tags. A tag run publishes an APK; a branch run uploads an artifact. Before a new release, update the app version and add notes at `docs/releases/<tag>.md`, which the workflow selects automatically. Do not reuse an existing release tag.

For a low-memory beta release, dispatch `release-apk.yml` on the reviewed source
ref with `beta_tag` set to the new `vMAJOR.MINOR.PATCH-beta.N` tag. It must match
`app/build.gradle`'s version and must not already exist. CI signs and verifies
the normal standalone APK before creating the prerelease at that exact commit.
An empty `beta_tag` retains the build-only manual workflow. Normal release
builds explicitly disable the #40 ngram speculation experiment and verify its absence
from the APK. The #79 **Faster rewrite** setting is separate: it ships, off by default.

Current verification is recorded in the [1.4.14 release notes](releases/v1.4.14.md). Older test counts belong to their dated release notes.

## Stable release requirements

Release maintainers: stable tags must use `vMAJOR.MINOR.PATCH`, with an asset named `futo-voice-input-moonshine-vMAJOR.MINOR.PATCH.apk`. Increment both `versionName` and Android `versionCode` for each stable release, and keep the existing signing key and application ID. The updater compares numeric version-name components because GitHub does not expose APK version codes.
