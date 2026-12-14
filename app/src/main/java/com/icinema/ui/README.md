# iCinema UI

`com.icinema.ui` contains reusable, business-independent presentation. It may use Compose, Material3, platform resources and Coil, but not `pages`, `cast`, domain models, repositories or player engines. Map business models to strings, URLs, nullable progress and callbacks at the feature boundary.

## Install and consume

Install `iCinemaTheme { ... }` once. Read colors/type/shapes from `MaterialTheme` and spacing, sizes, motion, status and player roles from `ICinemaDesign`. Do not create another theme or copy hex values into pages.

```kotlin
iCinemaTheme {
    ICinemaScaffold(
        topBar = { ICinemaTopBar("我的收藏", onBack = onBack) }
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.padding(contentPadding).consumeWindowInsets(contentPadding)
        ) {
            item {
                ICinemaMediaRow(
                    title = "在放映开始之前",
                    subtitle = "2026 · 剧情",
                    imageUrl = null,
                    onClick = onOpen,
                    trailing = {
                        ICinemaIconAction("更多", Icons.Default.MoreVert, onMore)
                    }
                )
            }
        }
    }
}
```

`ICinemaScaffold` owns safe-drawing insets around its chrome and passes remaining content padding. Apply that padding **once**; nested inset-aware containers should consume it. `ICinemaTopBar` deliberately owns no insets. Its normal minimum content height is 64dp; title space is symmetric, the back visual is 24dp at the shared page gutter, and its 48dp target extends 12dp outward. Crowded actions or >=1.8 text scale move actions to a separate row instead of covering the title. Use 48dp native controls in its action slot.

## Component family

- `ICinemaPrimaryButton`: standard 56dp minimum with wrapping labels; disabled/loading use native disabled behavior. Loading preserves content dimensions. `Compact` is the detail-only, low-emphasis capsule: 48dp minimum, 30dp play disc / 16dp icon, 13sp label / 11sp time. At normal scale time is inline; >=1.3 it stacks. Null time reserves a hidden `00:00` slot, without announcing or inventing progress.
- `ICinemaIconAction`: mandatory accessible label, 48dp target and optional selected semantics. Selection has a container treatment, not just a tint.
- `ICinemaPoster`: 2:3 artwork, Coil for a nonblank supplied URL only. Loading/error/null uses a local fallback. Pass `titleForFallback = ""` when adjacent text already names the image. `ICinemaPosterCard` does this automatically and keeps the full title outside the image.
- `ICinemaMediaRow`: flat row/divider, optional nullable progress and an independent trailing action. Feature code owns delete confirmation/navigation. Do not wrap its action in another clickable container.
- `ICinemaSectionHeader`: optional label/callback pair for a native section action.
- `ICinemaSelectionChip`: full wrapping label, checkmark plus selected semantics, primary-container selection and minimum 48dp target.
- `ICinemaStatusMessage`: `Info`, `Offline`, `Cached`, `Error`, `Warning`. Offline is neutral, not generic red. Error uses a polite live region. Optional action label and callback must be supplied together.
- `ICinemaEmptyState`: icon/title/body and optional paired action. Owns scrolling within its allocated height; suitable for a short screen or weighted empty region, not inside an already unbounded vertical scroller.
- `ICinemaProgress`: finite values clamped to 0..1; null/non-finite values show only optional status text, never a fabricated zero or moving skeleton.
- `ICinemaTimeline`: native Slider semantics and >=48dp height; null/non-finite progress has no adjustable range. Feature code performs time conversion and actual playback.

All actions default `enabled = true`; disable independent trailing/slot actions explicitly when needed. Do not announce decorative icons or the same movie title twice. Avoid fixed text heights and one-line truncation for primary labels. Never encode a business action, progress update or navigation in the UI package.

## Change a shared visual

| Change | Source |
| --- | --- |
| Brand primary / light-dark roles | `theme/Color.kt` |
| Type scale | `theme/Type.kt` |
| Poster radius | `theme/ICinemaTokens.kt` shapes → `MaterialTheme.shapes.small` |
| Button minimum height / touch size / spacing | `theme/ICinemaTokens.kt` |
| Fixed-dark playback overlay | `theme/PlayerOverlayTokens.kt` |
| Detail compact play geometry/type exception | `components/ICinemaButtons.kt` (approved 30/16dp and 13/11sp variant) |

Feature-local dimensions may describe actual content (e.g. poster width, player aspect ratio), not re-declare shared colors, text styles, touch minima, button heights or standard page spacing. Use `pageGutter(width)` for chrome, `pageContentPadding(width)` to center content within 1200dp, and `posterColumnCount(...)` for adaptive grids. Use on-surface roles or primary-container/on-primary-container for small text on the light highest/dim surface.

When brand colors change, update `res/values/colors.xml` and `res/values-night/colors.xml` in lockstep. Keep launcher/splash geometry intact and run `FoldedFilmBrandAssetTest` plus theme contrast tests; these guard the XML/Kotlin bridge.

## Compatibility and migration

`pages/widgets/PosterArt.kt` forwards to `ICinemaPoster`. `pages/widgets/LibraryComponents.kt` forwards `LibraryTopBar`, `LibraryEmptyState` and `LibraryMediaRow`. The **legacy top-bar wrapper owns top/horizontal safe insets** because its callers use Material `Scaffold`. Use `ICinemaTopBar` directly inside `ICinemaScaffold`.

- Detail uses `pages/widgets/EpisodePicker.kt`; Player uses its independent `pages/player/ui/PlayerEpisodePanel.kt` (right 40%, full height). Both share episode identity/range helpers and `pages/widgets/EpisodePagerState.kt` for paging and viewport restoration, separate from playback history. Visual and interaction changes remain screen-local.
- `pages/player/ui/PlayerSurfaceSection.kt` owns the full-bleed video control bands, their insets, and the absolute-time interaction with Media3. It, the immersive episode panel, `PlayerCastDialog.kt` and `PlayerSettingsDialog.kt` read `playerOverlay`. Settings use a compact, scrollable right-side 40% panel containing speed, two toggles, inline source selection and ad-rule management; the header close button remains fixed. Speed and source choices share the single-row selector: four equal-width speed cells, horizontally scrollable source labels, 48dp minimum targets and real selected state. Selecting a source dispatches `SelectSource` without another dialog or dismissing settings. Episode/settings panels share the edge-to-edge window policy in `PlayerSidePanelWindow.kt`. The top-bar ad shortcut still dispatches `MarkCurrentSegmentAsAd`; settings no longer duplicate episode selection. Ad-rule management opens after the settings exit animation. The player-only cast dialog consumes `CastState` and existing callbacks; shared detail/home cast UI stays unchanged.
- `cast/ui/CastControls.kt` displays `CastState`. Home reserves its space in the Scaffold bottom slot, above navigation, so content stays scrollable above the controller.

## Preview and verify

`preview/ICinemaComponentCatalog.kt` contains six static previews: light/dark × 1.0/1.3/2.0 font scales, long content, loading, empty, all status kinds, unknown/known progress, enabled/disabled and selected/unselected controls. `ICinemaPreviewData` has no URLs, ViewModels or network dependencies.

Use the installed JDK 17 if the shell default differs:

```sh
env JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
  ./gradlew -Dorg.gradle.java.installations.paths=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
  test :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin
env JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
  ./gradlew -Dorg.gradle.java.installations.paths=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
  assembleDebug assembleDebugAndroidTest
adb devices
# Only on a connected test device. -r preserves any matching install and its app data.
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e class com.icinema.ui.ICinemaComponentsTest \
  com.icinema.test/androidx.test.runner.AndroidJUnitRunner
```

Gradle's connected test runner can uninstall the target app after testing. The direct instrumentation command above keeps both APKs installed. Component tests exercise touch dispatch, glyph bounds, semantic state, insets, unknown progress and short-screen action reachability. See the [manual acceptance checklist](../../../../../../../docs/acceptance/2026-12-11-product-ui-manual.md) for visual comparisons, TalkBack and live artwork.
