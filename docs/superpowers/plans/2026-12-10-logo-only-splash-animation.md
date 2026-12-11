# iCinema Logo-Only Splash Animation Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans to apply this approved design task-by-task.

**Goal:** Animate only the folded-film logo for about one second, then replace it with the Home screen.

**Architecture:** Keep `HomeActivity` as the launcher. Initialize its ViewModel while a themed Compose splash surface is visible; after the logo-only fold animation (or immediately when reduced motion is enabled), show the existing home screen. An Application-owned gate prevents replay on Activity recreation or re-entry in the same process.

**Tech Stack:** Kotlin, Jetpack Compose Canvas animation, Android animator settings, JUnit.

**Spec:** `docs/superpowers/specs/2026-12-10-logo-only-splash-animation-design.md`

## Global Constraints

- Keep the system Splash and API 24–30 starting window themed to the current system appearance.
- Only the logo moves; do not reveal or animate the Home screen underneath.
- Target about one second and skip custom motion when system animations are disabled.
- Keep Home data loading independent of animation completion.
- Do not clear app data, install on a device, commit, or push.

## Review Focus

- Restored/recreated HomeActivity does not replay the animation.
- Reduced-motion and disabled animator settings reach Home immediately.
- Logo geometry and light/dark background stay consistent with the static splash resources.
- Animation completion cannot strand the app on the splash.
- HomeViewModel still begins initialization while the logo is animating.

---

### Task 1: Cold-launch logo animation

**Files:**
- Create `app/src/main/java/com/icinema/ui/brand/BrandMotionPolicy.kt`.
- Create `app/src/main/java/com/icinema/ui/brand/FoldedFilmSplash.kt`.
- Modify `app/src/main/java/com/icinema/ICinemaApp.kt` and `app/src/main/java/com/icinema/pages/home/HomeActivity.kt`.
- Share the splash artwork through `app/src/main/res/values/brand_splash_logo.xml` and `app/src/main/res/drawable/icinema_splash_logo.xml`.
- Create `app/src/test/java/com/icinema/ui/brand/BrandMotionPolicyTest.kt`.
- Replace `app/src/androidTest/java/com/icinema/ui/brand/HomeDirectLaunchTest.kt` with timing coverage in `FoldedFilmSplashTest.kt` and background-return and recreation coverage in `HomeLaunchTest.kt` in the same directory.

**Interfaces:**
- `internal fun shouldAnimateBrandLaunch(animatorsEnabled: Boolean, isColdLaunch: Boolean): Boolean`.
- `internal class BrandLaunchGate { fun consume(restored: Boolean): Boolean }`.
- `@Composable internal fun FoldedFilmSplash(onFinished: () -> Unit)`.

- [x] Write JVM tests for cold launch, recreation, disabled animation, and one-use gate.
- [x] Run `./gradlew :app:testDebugUnitTest --tests '*BrandMotionPolicyTest'` before implementing the policy.
- [x] Implement policy/gate and verify those tests pass.
- [x] Implement themed Compose splash with static C/play mark and a hinged lower flap; finish/fade the logo at about 1s, then invoke the callback exactly once.
- [x] Gate HomeActivity content so it becomes visible only after splash completion; keep ViewModel creation before the gate, and skip animation when system animators are disabled.
- [x] Cover animation completion with the Compose test clock and verify the Activity skips the remaining animation after backgrounding or recreation. Compile, but do not run device instrumentation.
- [x] Run `./gradlew test :app:assembleDebug :app:assembleDebugAndroidTest` and `git diff --check`.
