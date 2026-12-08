# Resource Domain Migration Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Restore API access and transparently migrate three retired resource hosts without changing persisted URLs.

**Architecture:** Centralize exact host mappings using OkHttp HttpUrl. Apply them at the shared OkHttp request boundary, reuse that client in Coil, and resolve HTTP DataSpec URIs in Media3 while retaining original HLS/cache/task identities.

**Tech Stack:** Kotlin 2.0.21, OkHttp 4.12.0, Coil 2.5.0, Media3 1.2.0, Hilt, JUnit 4.

**Spec:** `docs/superpowers/specs/2026-12-08-resource-domain-migration-design.md`

## Global Constraints

- Work on the current branch; no commit, installation, remote changes, database migrations or cache deletion.
- No new dependencies, TLS bypasses, automatic retries or unverified host mappings.
- Preserve protocol, port, encoded path/query/fragment and original persistent URL identities.
- New diagnostics contain only resource category, host, status or exception type.
- Never start an emulator; device verification requires an existing connected device.

## Review Focus

- Host names embedded in paths/queries or lookalike hosts must not be rewritten (Task 1).
- HEAD, Range, signed query strings and non-success responses must survive migration (Task 1).
- Relative HLS variants, keys, maps and media keep their original identities and migrate only when requested (Task 2).
- Loopback/cast URLs, non-HTTP resources and Media3 byte ranges must remain intact (Task 2).
- Ordinary HTTP redirects and failure propagation must not acquire extra retries (Task 1).

---

### Task 1: Host rules and shared network boundary

**Files:** Create `app/src/main/java/com/icinema/data/network/ResourceUrlResolver.kt`, `ResourceDomainInterceptor.kt` and matching tests under `app/src/test/java/com/icinema/data/network/`.

**Interfaces:** `ResourceUrlResolver.resolve(url: HttpUrl): HttpUrl`; `ResourceDomainInterceptor(resolver: ResourceUrlResolver, ...): Interceptor` with optional host-only diagnostic sink.

- [x] Write tests for all three mappings, exact matching, ports/encoding/parameters, unchanged hosts and idempotence; run to confirm missing implementation fails.
- [x] Implement the resolver with HttpUrl.newBuilder().host(...), then verify its tests pass.
- [x] Write interceptor tests using a local HTTP server and custom DNS (no additional library): methods, headers, request body, errors, redirects and network failure.
- [x] Implement request-only migration and safe diagnostics; verify tests pass without external network access.

### Task 2: Wire API, Coil and Media3 without changing stored identities

**Files:** Modify `app/src/main/java/com/icinema/di/ICinemaModule.kt`, `app/src/main/java/com/icinema/ICinemaApp.kt`, `app/src/main/java/com/icinema/pages/player/core/PlaybackMediaSourceFactory.kt`; extend `HlsManifestRewriterTest.kt`; add player resolver tests if a small testable DataSpec resolver is needed.

**Interfaces:** Consume Task 1 resolver/interceptor. Expose Media3's `ResolvingDataSource.Resolver.resolveDataSpec(dataSpec: DataSpec): DataSpec` through a testable adapter if Android Uri requires instrumented coverage.

- [x] Add HLS regression tests asserting old-host relative variants, KEY/MAP/TS preserve original URLs while outbound requests resolve to new hosts; run before changes.
- [x] Update API base to `https://api.dyttcj.com/`; replace raw URL HTTP logging with host-only diagnostics in the migration interceptor.
- [x] Make ICinemaApp implement ImageLoaderFactory and reuse the injected shared OkHttp client; keep image models unchanged.
- [x] Wrap Media3 HTTP upstream with ResolvingDataSource, preserving DataSpec fields and local/default data-source behavior.
- [x] Verify HLS tests, production wiring and available DataSpec tests; inspect that cache/DAO/mappers remain unchanged.

### Task 3: Verification and delivery

**Files:** Update this plan with results; no unrelated code changes.

- [x] Run focused tests, then `./gradlew test :app:compileDebugKotlin assembleDebug` as environment allows; record exact blockers and alternative evidence separately.
- [x] Sample current API categories/details using existing source IDs; validate a real image, HLS child playlist and a bounded media Range request without asserting device playback.
- [x] Review final diff for safety, source compatibility, missing entry points, preserved cache keys and host-only diagnostics.
- [x] Report changes, verification results and any device/build/old-API ID parity checks that remain unverified; do not commit.

## Verification results (2026-12-08)

- Resolver RED: four assertion failures with the initial identity implementation; GREEN: 5/5 tests.
- Interceptor RED: seven failures with passthrough implementation; GREEN: 8/8 tests against a loopback HTTP server using real OkHttp 4.12.0.
- Full `app/src/test` source suite: **57/57 passed**, compiled directly with cached Kotlin 2.1.20/JUnit 4 and real dependencies. This is not the project's Gradle/Kotlin 2.0.21 build.
- `ResourceDataSpecResolverTest`: RED with identity resolver, then **2/2 passed on a connected Android device**, compiled against Media3 1.2.0 and executed via D8/app_process/JUnit. No application installation or app-data mutation; the temporary device test archive was removed. This is not a Gradle instrumentation run.
- Real network samples: API classification returned 32 categories; IDs 83969, 8144 and 11219 returned the requested IDs. Image returned 200; both migrated media hosts returned valid master/child manifests (200) and bounded TS Range responses (206, bytes 0–1023).
- Independent read-only review: no confirmed Critical/Important/Minor issues. `git diff --check` passed.
- Full Gradle command initially failed on downloads (TLS, then Maven 429). Retry with `--max-workers=2` progressed to toolchain resolution but could not discover JDK 17; only JDK 21 was registered with macOS. During the authorized realme installation follow-up, Homebrew JDK 17.0.20.1 was found at `/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home` and explicitly selected without installing software or weakening project requirements. Conflicting SDK environment paths were aligned for this invocation only.
- Full Gradle testing then exposed a test-fixture compatibility defect: `com.sun.net.httpserver` is not visible to Android's Kotlin unit-test compiler. Replaced that fixture with a loopback `ServerSocket` implementation using standard APIs, retaining real OkHttp requests and all existing assertions; no dependency or app behavior changed.
- Full project verification subsequently passed: `./gradlew --max-workers=2 test :app:assembleDebug` using the explicit JDK 17 and aligned SDK environment. **Debug 59/59 and Release 59/59 tests passed**; Kotlin/KSP/Hilt compilation and debug APK packaging succeeded. The SDK could not strip `libandroidx.graphics.path.so` and packaged it unchanged (non-blocking build warning).
- User-authorized installation: `adb -s bac2b38a install -r app/build/outputs/apk/debug/app-debug.apk` returned **Success** on realme RMX3161. Package `com.icinema` version 1.0 is installed; update timestamp changed to 2026-12-08 13:20:10, original install time and app-data inode remained unchanged. No uninstall, app-data clearing, or automatic app launch was performed.

### Outstanding verification

- [x] With JDK 17 available, run full Gradle JVM tests, Kotlin compilation and debug APK packaging.
- [ ] Run `./gradlew connectedDebugAndroidTest` (check `adb devices` first).
- [ ] Full app UI playback/download-resume/cast/offline acceptance on the user's network; existing device-side tests only cover the DataSpec boundary.
- [ ] Historical ID parity against the retired API, currently unreachable. Matching IDs in the current source are samples, not proof of full old/new parity.

### Known boundary

Application interceptors migrate initial requests, not HTTP redirect follow-ups. Current sampled migrated media endpoints did not require redirects into retired hosts. No speculative redirect engine or mappings for other domains were added.
