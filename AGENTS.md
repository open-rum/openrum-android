# OpenRUM Android SDK — Agent Guidelines & Release Runbook

This repository (`open-rum/openrum-android`) hosts the standalone Kotlin/Android SDK for [OpenRUM](https://openrum.dev), published to Maven Central under the `dev.openrum` namespace.

## Repository Layout

- `openrum-core` (`dev.openrum:openrum-core`): Pure Kotlin/JVM Envelope V1 protocol, DSN parser, session & sampling engine, privacy scrubber, remote config negotiation, and gzip HTTP transport. Zero third-party runtime dependencies.
- `openrum-android` (`dev.openrum:openrum-android`): Android library AAR (`minSdk 21`, `compileSdk 35`) with lifecycle/screen tracking, atomic crash-safe disk queue, uncaught exception handler, ANR watchdog / `ApplicationExitInfo`, network recovery, and Mobile Vitals.
- `openrum-okhttp` (`dev.openrum:openrum-okhttp`): Optional OkHttp interceptor for API timing, failure capture, and W3C `traceparent` propagation.

## Toolchain & Verification

- **Java**: Temurin JDK 17
- **Gradle**: `8.11.1` (CI uses `gradle/actions/setup-gradle@v4` with `gradle-version: "8.11.1"` and invokes `gradle` directly; there is no checked-in `gradlew` wrapper).
- **Android Gradle Plugin**: `8.7.3`
- **Publishing Plugin**: `com.vanniktech.maven.publish` (`0.34.0`, configured in root `build.gradle.kts` with `publishToMavenCentral(automaticRelease = true)`).

CI (`.github/workflows/ci.yml`) runs on every push to `main` and every pull request:

```sh
gradle :openrum-core:test --stacktrace
gradle :openrum-android:testDebugUnitTest :openrum-okhttp:testDebugUnitTest assembleRelease publishToMavenLocal --stacktrace
```

Keep `publishToMavenLocal` green so POM, sources JAR, and Javadoc JAR packaging regressions are caught before tagging.

## Release Procedure (Maven Central)

All three modules (`openrum-core`, `openrum-android`, `openrum-okhttp`) are versioned and released together from `VERSION_NAME` in `gradle.properties`.

### Pre-configured GitHub Actions Secrets

The following Repository Secrets are already configured on `open-rum/openrum-android` for `.github/workflows/release.yml` (do not overwrite, echo, or commit them):

- `MAVEN_CENTRAL_USERNAME` — Sonatype Central Portal User Token username (`dev.openrum` namespace)
- `MAVEN_CENTRAL_PASSWORD` — Sonatype Central Portal User Token password
- `GPG_SIGNING_KEY` — ASCII-armored RSA 4096 private signing key (public key published to `hkps://keyserver.ubuntu.com`)
- `GPG_SIGNING_PASSWORD` — Passphrase for `GPG_SIGNING_KEY`

### Step-by-step Release Runbook

1. **Confirm version and changes**:
   - Review commits on `main` since the last `v*` tag (`git log $(git describe --tags --abbrev=0)..HEAD --oneline`).
   - Follow semver (`0.x`: features or breaking changes -> bump minor, fixes -> bump patch; the maintainer's choice wins).
   - Never bump `VERSION_NAME` in ordinary feature/fix PRs; only bump it when preparing a release.

2. **Bump version files on `main`**:
   - Update `VERSION_NAME` in `gradle.properties` (e.g., `0.2.0`).
   - Update the version examples in `README.md` (`implementation("dev.openrum:openrum-android:<VERSION>")` and `openrum-okhttp`).
   - Commit with `chore(release): prepare v<VERSION>` and push/merge to `main`.

3. **Wait for `Android SDK CI` (`ci.yml`) to pass on the version-bump commit**:
   - Confirm unit tests, `assembleRelease`, and `publishToMavenLocal` all succeed on `main` before tagging.

4. **Create and push an annotated release tag** (only with the maintainer's go-ahead):
   ```sh
   git tag -a v<VERSION> -m "Release v<VERSION>"
   git push origin v<VERSION>
   ```
   - Never create tags via the GitHub web Release UI, and never delete, move, or republish an existing Maven Central version tag (Maven Central artifacts are immutable).

5. **Watch `.github/workflows/release.yml` (`Publish to Maven Central`)**:
   - The workflow verifies that tag `v<VERSION>` matches `gradle.properties` `VERSION_NAME`, re-runs all unit tests, signs all three publications in-memory with GPG, uploads them to Sonatype Central Portal with `automaticRelease = true`, and creates the GitHub Release `v<VERSION>`.
   - Inspect the workflow run log to confirm `:openrum-core:publishToMavenCentral`, `:openrum-android:publishToMavenCentral`, and `:openrum-okhttp:publishToMavenCentral` all executed cleanly.

6. **Verify live publication**:
   - Check deployment validation and publish status at https://central.sonatype.com/publishing/deployments.
   - Maven Central (`https://repo1.maven.org/maven2/dev/openrum/`) typically syncs within 10–20 minutes after Central Portal validation passes.
   - Verify the GitHub Release at `https://github.com/open-rum/openrum-android/releases/tag/v<VERSION>` and edit release notes if bilingual or upgrade details are needed.

7. **Cross-repo follow-up (`open-rum/openrum`)**:
   - If the new SDK version should be reflected in OpenRUM's public docs (`apps/site/src/content/docs/{docs,zh/docs}/sdk/android/index.mdx`) or Console onboarding snippets (`apps/web`), open a separate PR in `open-rum/openrum` following that repository's `AGENTS.md`.
