# Ctrus for Android

Android port of Ctrus (the iOS focus/app-blocking app at github.com/Ctrus-dev/Ctrus---Fresh-Start-Every-Tap).
Separate repo from the iOS project on purpose — no Xcode/Swift tooling here.

- Package: `mo.dev.ctrus`
- Stack: Kotlin + Jetpack Compose, minSdk 27, compileSdk/targetSdk 35
- UI is meant to visually match the iOS app (same theme colors, same screen layouts),
  not to reuse iOS code — this is a from-scratch Kotlin implementation.

## Blocking architecture

Android has no equivalent of iOS's FamilyControls/ManagedSettings/DeviceActivity. After
reviewing Switchly (github: gitlab.com/Saltyy/switchly-public), an open-source, Play
Store-published Android app blocker with the same NFC-tag-unblock concept as Ctrus, this
project follows the same approach:

- **`blocking/BlockingAccessibilityService`** is the primary detection mechanism —
  listens for `TYPE_WINDOW_STATE_CHANGED` accessibility events to know which app just
  came to the foreground. This was a deliberate choice over polling
  `UsageStatsManager` in a foreground service: Switchly's own source comments note
  AccessibilityService is kept alive far more reliably across OEMs than a polling
  foreground service, and they moved off polling for that reason. `UsageStatsManager`
  is worth keeping only as an auxiliary foreground-resolution signal for edge cases
  (e.g. split-screen), not as the primary mechanism.
- Using `AccessibilityService` for this is Play Store policy-sensitive (Google
  tightened enforcement around AccessibilityService misuse in 2026). It requires a
  proper accessibility declaration in the Play Console and clear in-app disclosure of
  why the permission is requested before submitting. Switchly is a live proof this is
  approvable for a genuinely-disclosed focus/blocking use case — don't skip the
  disclosure step when this gets close to a real release.
- **`blocking/BlockSafetyPolicy`** — never-block list so a profile (allow-mode included) can't
  lock the user out of their phone: Ctrus itself, the phone's Settings and Phone apps, the
  launcher, system UI, and the emergency/in-call screens. OEMs use their own package names
  (Samsung's Phone app is `com.samsung.android.dialer`), so on top of a list of known names it
  resolves the device's actual Settings handler, `ACTION_DIAL` handler, default dialer and home
  launcher (cached, since this runs on every window event). Protected apps are hidden from the
  app picker. Lock-out safety, after a Galaxy A56 couldn't be unlocked in allow-mode because
  Samsung's fingerprint screen (`com.samsung.android.biometrics.app.setting`) got blocked: nothing
  is blocked while the keyguard is locked; only apps with a launcher icon can be blocked (system
  parts never can — the Play Store/uninstall `Dismiss` checks run before this); and the never-block
  list covers unlock (biometrics, MIUI face), permission prompts, phone/telecom/emergency/SOS/
  emergency alerts, the Clock (ringing alarms), and the OEM screens Ctrus sends people to (MIUI
  Security/Autostart, battery). Every enabled keyboard (`Settings.Secure.ENABLED_INPUT_METHODS`, read on each check
  since keyboards change) is protected too: an IME window fires the same window-state event as an
  app, so allow-mode used to block Gboard while typing in an allowed app. `isProtectedDomain` keeps `ctrus.pt` and every `*.ctrus.pt` (e.g. recover.ctrus.pt)
  unblockable, and the Domains field refuses to add them.
- **Per-site blocking** (`blocking/BrowserUrlReader`): Android has no API for "which URL is open",
  so, like Switchly, the Accessibility service reads the address bar of known browsers by view id
  (Chrome and its channels, Samsung Internet, Firefox/Focus, Edge, Brave, Opera, DuckDuckGo,
  Vivaldi, Kiwi), skipping it while focused (it then holds what's being typed). It listens to
  `TYPE_WINDOW_CONTENT_CHANGED` for those browsers only, throttled to one check every 300 ms and
  deduped per host, and searches every window of the browser, not just the active one. A blocked
  site shows `BlockerActivity` with the site's name; returning to the browser on that site blocks
  again. Matching ignores "www." on both sides. Known limits: browsers not in the list aren't
  site-blocked (block the app itself), and while a browser shows its own modal dialog (e.g.
  Chrome's notification prompt) it hides the address bar from accessibility, so the check runs
  once that dialog closes. The in-app disclosure and the service description state that the
  address bar is read. Verified on the emulator with Chrome: block, re-block on return,
  www./path variants, unrelated site allowed, nothing blocked once the session ends.
- **Split screen / pop-up windows** (`checkMultiWindow` in the service): `BlockerActivity` opens
  in its own window there, so the blocked app stays usable. The service listens to
  `TYPE_WINDOWS_CHANGED` (debounced 100 ms) and checks every visible app window. Rules learned
  on-device: use each app's *largest* window (Reddit owns a 3x3 px helper window); ignore
  `com.android.systemui`; don't trust bounds alone (MIUI reports a split-screen app at nearly
  full-screen size) — the app counts as handled only when a full-screen Ctrus window sits on a
  higher layer (not the launcher: MIUI reports its split-screen half at full-screen size on a
  higher layer). Then: only app window → block screen; focused pop-up → press Back until the
  pop-up is gone or a Ctrus window has focus (stopping there, so no extra Back hits the block
  screen or whatever is in front; not just "app lost focus": on MIUI the pop-up can briefly lose
  focus to the launcher while still open),
  then Home if it's still open (Waze's "exit?" prompt, games: One UI then minimizes it to a
  floating icon — accepted; Instagram/WhatsApp close with Back and leave none). A pop-up is only
  closed if it still is one 400 ms later: an app opening from its icon is reported at the launch
  animation's size, a narrow window mid-screen, and used to get closed before its block screen.
  With no other window listed (One UI doesn't always list the launcher under a pop-up) it must be
  under 90% of the screen width (≥ 97% = split screen; One UI pop-ups are ~85% wide, MIUI's ~70%).
  Split screen → Home, re-check 350 ms later, and if still split (MIUI keeps it, launcher in the
  other half; One UI keeps the pair listed behind the home screen) `GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN`,
  and 450 ms later the block screen only if the app is now the topmost full-screen window (MIUI) —
  **never a block screen over the home screen** (One UI: nothing is in front, nothing is shown). A blocked app opened straight into split screen goes
  through this path instead of opening the block screen in the other half. A minimized pop-up
  (floating icon, < 30% of the screen both ways) is ignored — acting on it re-opened the block
  screen over the home screen in a loop. Every block screen launched outside `checkMultiWindow`
  re-checks the windows 800 ms later, since in split screen no further event may arrive. A
  window-state event only blocks if that app owns the active window (else re-check 300 ms later):
  apps fire it while leaving the screen too (under the block screen after OK, a closing pop-up),
  which re-showed the block screen over the home screen.
  `verifyBlockerVisible` pauses for 2 s after these actions, otherwise it adds extra block screens.
  Verified on a POCO F2 Pro (MIUI 14, Android 12) and a Galaxy A56 (One UI 8, Android 16).
  **Known limits (accepted)**: on MIUI, a game or app that ignores Back stays usable in a pop-up;
  on One UI such an app (Waze) is hidden to a floating icon rather than closed. **Rejected** (don't
  retry): launching the app again to force it full-screen (Android keeps its windowing mode; it
  looped block screens and broke Reddit), `ActivityOptions.setLaunchBounds` (MIUI ignores it), an
  overlay sized to the pop-up (MIUI reports wrong bounds and no events while it's dragged), a
  full-screen overlay (the user couldn't close the pop-up underneath), and Home-only pop-up closing
  on One UI (always leaves the floating icon).
- **Block screen visibility**: `BlockerActivity` is `singleInstance`, so launching it again while it
  shows pauses/resumes it without a focus change; and a finishing instance can lose focus after
  the next one got it. Both used to clear its "visible" flags, so `verifyBlockerVisible` bounced
  Home and the block screen flashed back over the home screen. Now only the newest instance clears
  them, `onResume` restores them, `showBlocker` skips a block screen already showing for that app
  and launches within 300 ms of each other, and the verify accepts a focused or topmost full-screen
  Ctrus window from the accessibility window list, and gives up if the block screen was shown
  since the launch (it was already dismissed with OK — retrying re-opened it over Home).
  Background: blurred (`FLAG_BLUR_BEHIND`, 40 dp, alpha 0.9) where cross-window blur works;
  fully opaque where it doesn't (e.g. this Galaxy A56: `mBlurEnabled=false`).
- **"Block Adult Websites"** (`blocking/AdultDomainList`): iOS uses Apple's system content filter;
  Android has no equivalent for apps, so Ctrus ships The Block List Project's adult list
  (public domain / MIT, credited in the License sheet and `assets/blocklists/NOTICE.txt`) as
  ~937k sorted 64-bit FNV-1a hashes (`assets/blocklists/adult_domains.bin`, 7.5 MB, stored
  uncompressed via `noCompress += "bin"` and memory-mapped, so nothing is loaded into the heap).
  A host matches if it or any parent domain is on the list. It's independent of "Block Websites
  in Browser" and mutually exclusive with "Allow Only Selected Domains", like iOS. It only works
  in supported browsers and only for listed sites. Regenerate with
  `python3 tools/build_adult_blocklist.py` (the Python and Kotlin hash functions must stay
  identical). Verified on the emulator: a listed domain and a subdomain of it are blocked, an
  unlisted site isn't.
- **`blocking/BlockerActivity`** — the full-screen surface shown instead of a blocked
  app, launched instantly by the accessibility service (`Intent` + `FLAG_ACTIVITY_NEW_TASK`,
  no `performGlobalAction(GLOBAL_ACTION_HOME)` kick beforehand — see the note below on
  why that was removed). Mirrors iOS's stock Screen Time shield as Ctrus configures it since iOS
  `b5a33c8` (`themedStockConfiguration()`): Apple's own copy ("Restricted" / "You cannot use X
  because it is restricted.", with Apple's PT/ES wording), the system's light/dark background, and
  only the "nosign" icon and the OK capsule in the theme color. The window is translucent with
  `FLAG_BLUR_BEHIND` (Android 12+), so the blocked app shows through blurred like on iOS; when
  cross-window blur is unavailable the background stays ~opaque. Because the window is
  translucent, the blocked app is only paused underneath, not stopped. Its OK button — and the system back gesture — navigate to
  the home screen (`ACTION_MAIN`/`CATEGORY_HOME`) rather than just finishing, since
  finishing alone would reveal the blocked app's still-alive task underneath.
- **`blocking/BlockDecisionEngine`** is fully wired to `BlockingStateHolder`'s
  Room-derived snapshot of the active session's profile — a package is blocked when it's
  in (or, in allow-mode, not in) the profile's `selectedPackages`.
  the next real milestone.

## What's real vs. still pending

Full plan lives in `/Users/martimoliveira/.claude/plans/dreamy-snacking-cocoa.md`. **Ported-feature
rule, learned the hard way**: only port what a real user can actually reach in the iOS app's UI.
The iOS *source* contains strategies, a schedule model, and a debug/dashboard surface that are
never user-selectable or user-visible (`StrategyManager.availableStrategies` is a superset of
`StrategyManager.pickerStrategies` — the picker is what the app actually offers); an earlier pass
of this port mistakenly implemented the full superset, including a whole scheduling subsystem
with no UI anywhere to create a schedule. That's been ripped back out. Before porting anything,
check where in the *Views/Components* it's actually reachable, not just whether the Swift type
exists.

**3D mascot is now the real iOS size, and profile creation is now the real 8-step wizard.**
`RotatingModel3DView.swift`'s default is `size: CGFloat = 380` (no override on either the Home or
intro screen) — the Android view now defaults to the same `380.dp` (`DefaultModel3DSize` in
`ui/dashboard/RotatingModel3DView.kt`), up from an undersized `200.dp`/`220.dp` guess. Profile
*creation* is now `GuidedProfileCreationScreen`, a real port of
`GuidedBlockedProfileCreationView.swift`'s 8 steps (Name → Method → Apps → Websites → Unlocks →
Breaks → Protection → Review) with the same per-step `canContinue` gating and a review screen
summarizing the draft — not the single-scroll form. That single-scroll form
(`ProfileFormScreen`) is now edit-only, matching the real iOS split: `HomeView.swift` presents
`GuidedBlockedProfileCreationView` for creation and `BlockedProfileView` (the accordion form) for
editing — they were never the same screen on iOS, and conflating them was the mistake in the
previous pass. The actual field content (name/strategy/apps/domains/physical-unlocks/breaks/
safeguards) is factored into `ui/profile/ProfileFormFields.kt`, shared by both screens so they
can't drift apart.

**Bug fixed this pass — the 3D model was rendering as scrambled shards**: `ObjParser` computed
`triangleCount` as `verts.size / OBJ_FLOATS_PER_VERTEX` (that's actually the *vertex* count), and
the renderer then multiplied it by 3 again for `glDrawArrays`'s vertex count — asking the GPU to
read 3x past the end of each group's VBO, pulling in garbage memory as positions/normals. Fixed to
`vertexCount / 3` with a `check()` guard against non-triangulated input. If the model ever looks
wrong again, verify triangle/vertex counts line up before suspecting the OBJ data itself — that
class of bug reads as "bad data" but was a Kotlin arithmetic error.

**Home screen and profile creation were also rebuilt this pass** — the first version was too
minimal (bare profile list, no 3D mascot, no domains/physical-unlocks/breaks/safeguards in profile
creation). Read HomeView.swift, HomeProfilesListView.swift, HomeProfileLauncher.swift,
BlockedProfileView.swift, BlockedProfileFormSections.swift, BlockedProfileDraft.swift,
DomainPicker.swift, and BlockedProfilePhysicalUnblockSelector.swift directly (not from memory) to
rebuild these accurately. `HomeScreen` now matches HomeView's real layout order: settings gear,
3D mascot, Welcome-or-profile-list, theme-bordered profile cards (name + Active chip + apps/domains
count + Breaks/Deletion-Blocked indicators + "⋮" menu), bottom launcher (Start pill when idle, a
themed live-timer bar when active) — `StartProfilePickerView` handles the case of >1 profile.
`ProfileFormScreen` (edit) and `GuidedProfileCreationScreen` (create, 8 steps — see above) both
cover every real `BlockedProfileView.swift`/`BlockedProfileFormSections.swift` section — Name,
Strategy, Apps, Domains (with the exact validation regex from `DomainPicker.swift`), Physical
Unlocks (wired to real NFC scanning via `NfcScanController`, **required to save — matches iOS's
`.missingPhysicalUnlock` guard**), Breaks, Session Protection. `ProfileFormScreen` also handles
duplicate/delete for an existing profile.

**Still simplified vs. iOS, called out explicitly rather than left implicit**: no aurora/blob
animated card background (`CardBackground.swift`) on the active launcher bar — flat theme color
instead; no `HomeAlertsView` alert chips row (e.g. "Accessibility disabled" nudge after the intro
screen is dismissed); no `Manage` profiles screen (Home's own list covers create/edit/delete, but
not iOS's separate reorder/swipe-delete list view).

**Insights (this pass)** — full per-profile analytics port, plus the Home mini sparkline the user
calls "a barrinha dos dias". Read `WeeklySessionAggregator.swift`, `MonthlySessionAggregator.swift`,
`ProfileInsightsView.swift`, `WeeklyInsightsUtil.swift`, `MonthlyInsightsUtil.swift`,
`ProfileInsightsUtil.swift`, `WeeklySessionChart.swift`, `MonthlySessionChart.swift`,
`InsightsSummaryView.swift`, `SessionRow.swift`, `SessionDetailsView.swift`,
`ProfileSummaryRow.swift` in full before porting. Key finding: `ProfileInsightsUtil`'s hourly/streak
aggregation functions (`dailyAggregates`, `hourlyAggregates`, streak-length calculators, etc.) have
**zero call sites** in `ProfileInsightsView.swift` — only `totalFocusTime`/`totalBreakTime` are
actually shown — so only those two metrics were ported, not the full aggregation surface (same
"only what's reachable" rule as everywhere else in this port).
- `data/WeeklySessionAggregator.kt` / `MonthlySessionAggregator.kt` — near-verbatim ports of the
  Swift aggregators (clip each session interval to each day's window; locale-aware
  `startOfWeek`/`startOfMonth` via `Calendar.firstDayOfWeek`, mirroring `Calendar.current`).
- `data/InsightsSummary.kt` — pure functions (`weeklySummary`/`monthlySummary`/`metrics`), no
  ViewModel wrapper, called directly from Compose via `remember` — matches this codebase's existing
  lightweight pattern elsewhere. Break-duration-per-session reuses the existing
  `usedBreakDurationIncludingActive(profile, now)` extension (already correctly handles both the
  single-break and `allowMultipleBreaks` cases) rather than reimplementing iOS's
  `breakEnd - breakStart`, which is only correct for the single-break case.
- `ui/insights/WeeklyBarChart.kt` / `MonthlyHeatmapGrid.kt` — hand-drawn `Canvas` charts (Swift
  Charts has no Android equivalent) with tap/drag day-selection, same 5-bucket color scale as
  `MonthlySessionChart.swift` (0 / <1h / 1-3h / 3-5h / >5h over the theme color).
- `ui/insights/ProfileInsightsScreen.kt` — top bar filter menu (This/Last Week, This/Last Month,
  Select Week/Month via Material 3 `DatePickerDialog` in place of iOS's native graphical picker,
  All Sessions, Delete All Sessions), the chart, a Summary section (hidden when a specific day is
  selected, matching iOS), and the day-grouped session list with per-row delete.
- `ui/insights/SessionDetailsSheet.kt` — a `ModalBottomSheet` port of `SessionDetailsView.swift`
  **minus its Pause section** — pause is only ever set by `NFCPauseTimerBlockingStrategy`, one of
  the five strategies already cut as unreachable (see the `strategy/` bullet below), so a session
  can never actually have pause data in this build.
- `ui/insights/ProfileUsageMiniBarChart.kt` — the Home-row sparkline, ported field-for-field from
  `ProfileSummaryRow.swift`'s `ProfileUsageMiniBarChart` (118×62dp per `HomeProfilesListView.swift`,
  opacity `0.36 + normalized*0.64` when a day has data else flat `0.14`, bar height
  `max(5, normalized*25)dp` else `3dp`, narrow single-letter day labels). Wired into `HomeScreen`'s
  `ProfileCard` (tappable, plus a new "Insights" entry at the top of the "⋮" menu — matching iOS's
  menu order) and into `ProfileFormScreen`'s toolbar (`chart.line.uptrend.xyaxis` → `Icons.Filled.Insights`)
  and `ActiveSessionScreen`'s chart tap, both of which previously had no-op/placeholder handlers.
  Not ported: iOS's `DeviceLayoutUtil.hasCompactEffectiveWidth` check that hides the mini chart on
  narrow devices — no Android equivalent existed in this codebase yet, and phone widths vary enough
  that this is a minor layout nicety, not a functionality gap; flagged here rather than silently
  dropped.

**Combined "Profiles" insights (Android-only for now).** Manage Profiles has a chart button next to
the pencil/"+" that opens the same Insights screen for every existing profile at once, titled
"Profiles Insights". `ProfileInsightsScreen` is now a thin wrapper over `InsightsScreen(title,
sessions, profilesById, …)`. Break time is looked up per session's own profile, and sessions of
profiles that no longer exist are never counted (they're also cascade-deleted with the profile).

**Bug fixed this pass — bottom content hidden behind the 3-button navigation bar.** `MainActivity`
calls `enableEdgeToEdge()`, which draws every screen behind the system bars; Scaffold-based screens
handle this for free (its `contentWindowInsets` default already reserves space, consumed via the
`innerPadding` callers already apply), but the handful of screens that paint a raw full-bleed
`Box`/`Column` instead of `Scaffold` did not account for insets at all — their bottom-anchored
buttons/bars only cleared gesture-nav (a thin transparent strip) and got covered by the classic
3-button nav bar, which reserves real screen height. Fixed by adding
`.windowInsetsPadding(WindowInsets.systemBars)` to the outermost `Column` in
`ui/intro/PermissionsIntroScreen.kt` (the "Allow Accessibility Access" button — the one
reported), `ui/home/HomeScreen.kt` (settings gear + bottom launcher bar), and
`ui/session/ActiveSessionScreen.kt` (Stop/Emergency actions). If a new full-screen composable is
added outside `Scaffold`, it needs this same treatment — don't assume edge-to-edge is handled by
default.

**Bug fixed this pass — auto-rotate reset the profile-creation wizard to step 1.** The iOS app is
portrait-only (`INFOPLIST_KEY_UISupportedInterfaceOrientations = UIInterfaceOrientationPortrait` in
the Xcode project, no landscape variant declared anywhere), but `MainActivity` had no orientation
lock, so an Android device with auto-rotate on would recreate the Activity on rotation — and
`GuidedProfileCreationScreen`'s `stepIndex`/draft state, held in plain `remember`, doesn't survive
that. Fixed at the root by adding `android:screenOrientation="portrait"` to `MainActivity` in the
manifest, matching iOS's real supported-orientation set exactly rather than papering over the
symptom with `rememberSaveable` on every affected screen (`stepIndex` was also switched to
`rememberSaveable` as cheap extra insurance against process death, which portrait-locking doesn't
prevent).

**Bug fixed this pass — dragging the 3D model tilted it backwards vs. iOS.** iOS's
`RotatingModel3DView.swift` composes `pitch += deltaY * dragRotationSpeed` (SceneKit, right-handed,
+Z toward camera) directly into a `simd_quatf(angle: pitch, axis: (1,0,0))`. Android's OpenGL scene
uses the identical camera/axis convention (`Matrix.setLookAtM` with the same up vector, and
`CtrusModelGlRenderer` applies `Matrix.rotateM(pitchDegrees, 1, 0, 0)` in the same order as iOS's
quaternion composition) — so the physical rotation for a given pitch sign is the same on both
platforms, but `RotatingModel3DView.kt`'s touch handler had the sign flipped
(`pitchDegrees - dy * ...` instead of `+`), inverting the drag direction end-to-end. Fixed by
removing the negation.

**Bug fixed this pass — an app already open when blocking started (or when a break ended) stayed
open.** `BlockingAccessibilityService` only re-evaluated `BlockDecisionEngine` on a fresh
`TYPE_WINDOW_STATE_CHANGED` event. If the target app was already the foreground window when a
session started — nothing about the *window* changed, only the in-memory `BlockingStateHolder`
state did — no such event ever fired, so the already-open app was never shielded until the user
happened to switch away and back. Fixed by having the service also collect
`BlockingStateHolder.state` directly (`serviceScope` collector added in `onServiceConnected`) and
re-check the *current* foreground app via `rootInActiveWindow?.packageName` on every state change,
not just on window transitions — covers session start, break end, and any other transition into
"actively blocking" while the target app is already frontmost.

**Bug fixed this pass — closing the active-session screen with the X made it unreachable again.**
`MainActivity`'s `LaunchedEffect(activeSession?.id, activeSession?.endTimeEpochMilli)` only
re-navigates to `"session"` when one of those two keys changes — so tapping the header's X
(`popBackStack` back to Home, session still running) leaves the effect with nothing to react to, and
Home's launcher bar tap handler was a no-op for the "already active" case (a stale comment claiming
navigation was "already handled"). Fixed by making that tap handler explicitly
`navController.navigate("session")` instead of relying on the one-shot effect, so the launcher bar
always gets you back to the running session.

**Apps step is now a dedicated picker screen, matching iOS.** iOS's Apps step
(`BlockedProfileAppSelector.swift`) is just a "Select Apps to Restrict/Allow" row with a chevron
and a "N selected" caption that opens `.familyActivityPicker` as its own sheet — not an inline
checkbox list mixed into the rest of the form. The Android wizard/edit-form previously rendered
every installed app's checkbox directly inline in the Apps section. `AppsFields` in
`ProfileFormFields.kt` now matches the iOS row exactly (same copy, same allow/restrict-mode label
switch), and opens a new full-screen `ui/profile/AppPickerDialog.kt` (a `Dialog` with
`usePlatformDefaultWidth = false`) with the checkbox list — plus a search field, since Android's
list is real installed apps rather than iOS's category tree and can run much longer.

**Home now has the Manage-profiles button next to Settings, both restyled to match iOS.**
`HomeProfilesListView.swift` renders `RoundedButton(iconName: "person.crop.circle")` (Manage) and
`RoundedButton(iconName: "gear")` (Settings) as a pair of icon-only translucent
("`.ultraThinMaterial`") rounded-rect buttons, right above the profile list — not a single plain
gear icon pinned to the very top of the page above the 3D model, which is where the Android
Settings button used to live. `HomeScreen.kt` now has a `HomeGlassIconButton` (rounded-rect,
translucent white background + subtle border, matching the RoundedButton look) and places both
buttons in that same position, inside the profile-list `LazyColumn`'s first item. Faithfully
matching the source also means faithfully matching its one quirk: like iOS, **neither button shows
when there are zero profiles** (`HomeProfilesListView` — and therefore this button row — only
renders `if !profiles.isEmpty()` in the Swift source), so a fresh install reaches Settings only
after creating a first profile via the Welcome screen. Not a bug — flagged here so it doesn't read
as an accidental omission.

Manage opens the new `ui/home/ManageProfilesScreen.kt`, porting `BlockedProfileListView.swift`: tap
a row to edit, "+" to create (disabled while a profile is actively blocking, matching iOS's
`canCreateProfiles`), a pencil toggle for edit mode showing a red delete button per row (guarded
against deleting the active profile, same alert copy as iOS), and drag-to-reorder (iOS `d849aac`):
in edit mode the row is pencil, card, red delete, then a drag handle at the far trailing edge, so
edit and delete stay apart. Hand-rolled with `detectDragGestures` on the handle (no library): the
dragged row follows the finger and swaps with a neighbour once its centre passes the neighbour's,
and `ProfileRepository.reorder` saves the order when the drag ends. Reordering doesn't need the
parents in Child Mode.
On Home, the profile whose session is running is shown first (sorted only for display, the stored
order untouched), sliding back to its place when the session ends. Same as iOS `24c96a3`.

**Bug fixed this pass — the 3D model read dark, and was slow to appear/disappear on every Home
visit.** Three related issues in `model3d/`:
- *Dark*: the fragment shader used one directional light with a hard 0.45 ambient floor, so faces
  angled away from that single light dropped close to half brightness — reads dark/muddy compared
  to SceneKit's soft, even default lighting rig on iOS. Added a second, weaker fill light from
  roughly the opposite side and raised the floor to 0.6 (still clamped to 1.0), in
  `CtrusModelGlRenderer`'s fragment shader. Since iOS 960eb15 both platforms use the website's shader instead
  (key light top right, fill bottom left, faint highlight, 0.74 ambient), and pastel backgrounds use
  the brand hex values (`ThemeColorOption.pastel`) rather than a computed tint.
- *Slow every time, not just once*: `onSurfaceCreated` re-read and float-parsed the ~3MB OBJ text
  from the asset file from scratch on every single surface creation — and Compose Navigation
  disposes+recreates the `GLSurfaceView` (a fresh `onSurfaceCreated` call) every time Home leaves
  and re-enters composition, so this ran again on every visit, not just app cold start. Added
  `model3d/ObjModelCache.kt`, a process-scoped cache of the parsed mesh (`CtrusApp.onCreate` also
  warms it in the background so the very first visit doesn't stall either); each renderer still
  uploads its own VBOs from the cached float data since a GL context can't outlive its own
  `GLSurfaceView`. If the "disappear" side of the lag isn't fully gone after this, the next suspect
  is `setZOrderOnTop(true)` on the `GLSurfaceView` in `RotatingModel3DView.kt` — needed today to
  keep the translucent format compositing correctly, but `SurfaceView`-backed views are known not
  to participate cleanly in Compose's own transition animations, which could show up as exactly
  this kind of lingering-during-navigation symptom; not touched this pass since it's a much larger,
  riskier change (would mean moving to a custom `TextureView`-based GL view) that needs on-device
  confirmation the cache fix didn't already resolve it.

**Bug fixed this pass — blocking an app visibly flashed the home screen before the shield
appeared.** An earlier version of `BlockingAccessibilityService.showBlocker` called
`performGlobalAction(GLOBAL_ACTION_HOME)`, waited 250ms for that transition to settle, then
`startActivity(BlockerActivity)` — added because starting the two back-to-back in the same tick
raced the HOME transition and sometimes left the launcher on top instead of the shield. That fix
traded one bug for a more noticeable one: the blocked app now reliably reached the shield, but only
after a visible detour through the home screen, reading as "the app abruptly closes, then the block
screen appears" instead of an instant shield. Fixed properly by dropping `GLOBAL_ACTION_HOME` from
`showBlocker` entirely — `BlockerActivity` now starts immediately on top of the blocked app — and
moving the "go home" behavior to `BlockerActivity` itself: its dismiss button and back gesture both
launch the home intent before finishing, which is what actually needs to keep the blocked app's
task from being revealed, without any detour on the way *in*. On-device (emulator) testing with
`com.google.android.deskclock` as the target confirmed the shield now appears immediately with no
home-screen flash, re-blocks reliably on repeated attempts, and dismissing lands on home rather
than back in the blocked app.

**Schedule + Ctrus NFC (ported from iOS `f34bdf1`, branch `experiment/session-popup`)** — a
third start mode (`strategy/ScheduleBlockingStrategy`, id `schedule`): starts automatically on
chosen weekdays at a start time and **can't be started by hand** (Home hides/disables the start
gestures, and the strategy refuses as a backstop; this diverges from iOS on purpose). It always needs NFC to stop
(same rules as Manual + Ctrus NFC). There's **no end time**: iOS only keeps a hidden 23:59 end for
DeviceActivityCenter, and AlarmManager doesn't need one. Pieces:
- `data/ProfileSchedule` (JSON `schedule` column, Room v1→v2 migration) + `nextTrigger()`.
- `scheduling/ScheduleAlarmScheduler`: two one-shot exact alarms per profile (next start, and the
  "starts in 5 minutes" reminder, which wraps back to the previous day). Every time one fires it
  arms the next one, instead of using repeating alarms, which Doze delays. `CtrusApp` re-syncs all
  alarms whenever the profile table changes (create/edit/delete/duplicate).
- `scheduling/ScheduleReceiver`: handles both alarms and re-arms them on boot, app update, and
  time/timezone changes. **If another profile is already active, it never ends or replaces that
  session**: it skips this start (no retry that day) and posts "Couldn't Start". This is the fix
  for the iOS 20:00/20:01 bug.
- UI: `ScheduleFields` (42dp weekday bubbles in Sunday-first order + a start time that follows
  the device's 12h/24h setting), a Schedule step right after Method in the wizard, and a Schedule
  section under Strategy in Edit (both require at least one day). Switching to another mode clears
  the days. The Review screen shows "days · start time" only.
- **No duration (iOS `5db26b4`)**: Schedule mode always runs until the Ctrus is scanned and its
  clock counts up. The old 1–4 h `ProfileSchedule.durationInHours` is only kept so stored
  schedules decode; it's ignored and dropped on the next save. Don't add a technical end time.
- **Ctrus NFC end time (iOS `5db26b4`, `4f9e6fc`)**: two options, one always on, "Only with Your Ctrus" or "At a Set Time" (`EndTimeFields`: an
  End Time section under Strategy in Edit, and an End step right after Method in the wizard, with
  an End Time row in Review). Stored as `StrategyTimerData` JSON in the profile's `strategyData`.
  `fixedSessionDurationMillis` gives a session's length from its own start (until the next
  hh:mm, at least a minute), so nothing is written to the profile when it starts, unlike iOS. The
  clock counts down to it (`SessionTimeCalculator.expectedEndTime`), and
  `ScheduleAlarmScheduler.syncSessionEnd` arms a per-session `ACTION_END` alarm from `CtrusApp`'s
  active-session observer, re-armed on boot and measured on `SessionClock`. In Child Mode,
  `ChildSessionLimit.plan` ends it then instead. The Home hint adds a line while any profile has one.
- The "starts in 5 minutes" reminder isn't shown while that profile's session is still running
  (an indefinite schedule can outlast its next start; iOS `aa4ca14`). iOS's other fixes from that
  period (`f5602f2` breaks/timers cut at 23:59:59; `651b631`/`ef95350` reminders wiped on session
  start/end or break end) were bugs in DeviceActivity/UNCalendarNotificationTrigger handling.
  Android has neither, because it uses epoch-millis alarms and re-arms the reminder every time it fires.
- **Skipping sessions (spec Part A, iOS `ee78b30`/`c9910e0`/`9d830f0`)**: `allowSkip` (toggle at
  the end of the schedule fields), `skipNextOccurrence` and `skipUntil` (epoch millis, Room v2→v3)
  on the profile, read through `BlockedProfileEntity.scheduleSkip` (empty unless `allowSkip`), with
  the logic in `data/ScheduleSkip`. The profile's ⋯ menu offers Skip next session / Skip until… /
  Resume schedule when `canSkipSessions` (schedule + at least one tag), with or without a session
  running. Both skips need one of the profile's own tags (`canUnblockWithNfcCode`); resume doesn't.
  `ui/home/SkipUntilSheet` uses Material 3 `DatePicker` with no initial selection and only today…+30
  selectable; its errors show inside the sheet. `ui/common/ToastBanner` gives the 3 s confirmation.
  Skipped occurrences get neither the start nor the reminder alarm (`nextTrigger(skip=)` looks 42
  days ahead), and `ScheduleReceiver` re-checks the skip when either alarm fires. The card's next-start line passes
  over skipped occurrences and shows no skip line of its own. Expired skips are cleared on every app resume.
  Dates use the system's own pattern for each skeleton (`DateFormatters.formatSkip*`), so pt-PT
  shows "sexta-feira, 30/10" rather than the spec's "30 out". That's deliberate (the user's call),
  so don't force an abbreviated month.
- Not ported: iOS's "Automatic Start"/"NFC" tag badges on strategy rows, because this port has
  never shown strategy tags for any mode.
Verified on the emulator: the reminder and the automatic start both fired on time, and a
conflicting schedule was skipped with the notification.

**Bug fixed — a valid recovery code didn't stop the session.** Settings' recovery-code flow
spent a recovery unlock and then called `SessionOrchestrator.emergencyUnblock()`, which first
tries to spend an *emergency* unblock and silently returns when none are left. That's exactly
the situation the recovery code exists for, so the single-use code was wasted and the session
kept running. It now calls `recoveryUnblock()`, which (like iOS's `unlockWithRecoveryCode`)
ends every open session without touching the emergency count. Keep these two paths separate.

**iOS week of 29/09–03/10 ported.** The last-recovery-code warning, the emergency reset-period
fix (changing 2↔4 weeks no longer restarts the cycle), the `enableEmergencyUnblock` guard inside
`emergencyUnblock()`, the next-start line hidden while a session runs, Insights titled
"Insights" with the profile name as subtitle, and block-screen copy matching iOS word-for-word
(with the "…" character). Not applicable here, all specific to iOS's DeviceActivity/Shield APIs:
the `updatedAt`/settle-window and tag-based scheduled-session bugs, the reminder background
task, the "Schedule needs repair" alert, and the shield blur tweaks.

**Child Mode (spec Part B v3, iOS branch `child-mode`; Android branch `child-mode`).** A whole-phone
mode chosen on first launch (permissions → `ui/intro/ModeChoiceScreen` → `ui/childmode/ChildModeSetupScreen`)
or later from Settings. Pieces, all in `childmode/` and `ui/childmode/`:
- `ChildModeStore` (SharedPreferences + flows): `appMode`, `parentTags` (1+, recognised by UID only,
  lowercase hex from `NfcTagRead.uid`), `tamperLog` (max 50) and `tamperLogUnseen`.
- `ParentCredentials`: the 6-digit parent code and 12-char recovery key as PBKDF2-SHA256 hashes
  (100k iterations) in EncryptedSharedPreferences; 5 wrong → waits of 1/5/15/60 min counted with
  `TrustedClock`; the parents' Ctrus resets them. Hashing is slow: call it off the main thread.
- `ParentConfirmationSheet` (`ParentConfirmationHost`/`Request`): the single confirmation (their
  Ctrus, the code, or the recovery key and a new code), and the action runs after it closes. It's needed for
  creating/editing/deleting profiles, skipping sessions, ending a session from Settings, Child Mode
  settings and the attempt log. Duplicating and reordering profiles don't need it. Creating needs it
  since iOS `ac37116`: a profile the child made and started first used to keep the parents'
  schedule from ever starting. For the same reason, in Child Mode `ScheduleReceiver` ends a
  session started by hand (any non-`SCHEDULED_IDS` profile) and starts the schedule; another
  schedule's or alarm's session is still left alone and the start is skipped.
- Ending a session: only a parents' Ctrus or the profile's child's Ctrus (if `childTagCanStop`)
  in every strategy's `stopBlocking`, plus Settings (parents) and emergency (cycle fixed at 4 weeks).
  No recover.ctrus.pt in Child Mode. Android has no shortcuts/widget/deep-link stop to disable.
- `ChildSessionLimit`: every session ends after 24 h of *real* time (or the schedule's
  duration, or 5 min before the same schedule's next unskipped session, posting its reminder).
  Driven by an exact alarm to `ScheduleReceiver.ACTION_CHILD_SESSION_LIMIT`, re-checked on app
  resume, boot and date changes; the schedule's own `ACTION_END` does nothing in Child Mode.
- Attempt log: `permissionRevoked` (service `onUnbind` / app resume, once per change),
  `appStopped` ("A session may have been stopped from the phone's settings": `ServiceStopWatch`, a new process in the
  same boot whose last exit was a user force stop (API 30+ `ApplicationExitInfo`), or a skipped
  boot such as safe mode, but not an ordinary reboot or the system killing it; iOS dropped this
  entry as unused there, Android keeps it on purpose), `clockChanged` (`clockWatch` TrustedClock,
  >5 min), `pinLockout`, and (iOS 960eb15) permissions going from on to off, checked on app
  resume by `childmode/PermissionWatch`: `alarmAccessRevoked` (Alarms & reminders, while any profile
  starts on a schedule), and while an Alarm mode profile exists `lockScreenAlarmTurnedOff`
  (full-screen notifications / MIUI "Show on Lock screen", for iOS's Live Activities) and
  `notificationsTurnedOff` (for iOS's Time Sensitive notifications). Anything still off with no
  entry gets one again (`logIfMissing`). The log (iOS 48ba661) groups every permission entry into
  one "Some Permissions May Have Been Turned Off" row with a page per case; an entry's page shows
  what happened, when, and while it's still off an "Open Settings" button (Accessibility through
  the disclosure). No icons, no advice section, titles in Title Case; wrong codes have no page;
  Clear is disabled while anything is still off. Home shows one pill: in Child Mode the log's
  ("Some permissions may have been turned off" while anything is off or a new permission entry
  is unseen, else the newest unseen entry's sentence), then the permissions pill for what the log
  doesn't cover (Xiaomi Autostart/pop-ups). Unseen entries are tracked by id. Parents' Ctrus are
  deleted with a red trash button, hidden for the last one (iOS 9b780d3).
- `ParentGuardActivity`: during a Child Mode session the service puts the parent confirmation
  over Ctrus's own Accessibility page (matched by the service description) or App info
  (`entity_header_title` / MIUI's details activity; on the newer Compose "SPA" Settings, seen on
  API 37, the tree is walked for the app name plus Settings' own `force_stop` string, since
  `findAccessibilityNodeInfosByText` finds nothing there). Confirming frees it until Settings is
  left, and ✕/Back goes Home. **Normal mode, during any session** (the user's call, 2026-11-01):
  Ctrus's App info page just goes Home (Force stop would end the alarm and every scheduled start).
  Only the page showing Force stop (app name + Settings' `force_stop` string) counts, so its
  notification/battery pages stay usable. Ctrus's own Accessibility page (the one with the
  service description; the list of services stays usable) goes Home too.

**Breaks and fixed-duration schedules count real time (`util/SessionClock`, the user's call,
2026-11-01).** Moving the date back used to stretch a break (5 min + 1 h), and moving it forward
ended a fixed-duration schedule early. `SessionClock.now()` = the phone's date when the session
started + `elapsedRealtime` since (re-anchored on a new session and after a reboot); break
start/end stamps, `isBreakActiveAt`, the break re-check, the session timer and the schedule's end
use it. Alarms stay wall-clock (`toWallClock` converts); one that fires early (date moved forward)
re-arms for the real end. Alarm mode's alarm still follows the phone's date. Verified on the
emulator: a 1-min break ended after 60 real s with the date moved back 1 h; a 1-h schedule kept
running with the date moved forward 3 h, its end re-armed for the real time.
- Leaving Child Mode (`ChildModeSwitcher`): each profile gets the parents' Ctrus and its own
  child's Ctrus as physical unlocks ("Ctrus N", URL else uppercase UID, no duplicates).
Section 14 normal-mode changes made here too: welcome/First Steps are `IntroCard`s with full stops,
schedule-aware home hint, "Ctrus N" tag names, theme-coloured start time, and in Normal Mode with
no profiles a back arrow/left-edge swipe to the mode choice. Unit tests: `ChildModeTest`.

**Alarm mode — "Alarm + Ctrus NFC" (spec `especificacao-despertador.md` v2, iOS branch `alarm-mode`).**
A fourth start mode (`strategy/AlarmBlockingStrategy`, id `alarm`, in `StrategyIds.SCHEDULED_IDS` with
`schedule`): starts on its own like Schedule (same `ScheduleAlarmScheduler`/`ScheduleReceiver`,
reminder and skips), but at the end time (`ProfileSchedule.alarmHour/alarmMinute`, default 07:00,
the next day when ≤ the start) an alarm rings that only the Ctrus or an emergency unblock stops,
ending the session. Never ends on a timer (`durationInHours` always null); breaks allowed.
- `alarm/WakeAlarmManager`: per profile, the main alarm + 30 spares a minute apart via
  `AlarmManager.setAlarmClock` → `AlarmReceiver` (records in SharedPreferences `wake_alarm`).
  `refresh`/`refreshAll` (Mutex) work out the date (running session's → an occurrence under way
  without a session → the next one) and re-arm on mismatch; called on app resume, every profile
  change, session start/end (`CtrusApp` observers) and with `rearm = true` on boot/update/clock
  change/exact-alarm grant. No 60 s "settle window" like iOS: Android's start alarm fires for any
  occurrence after now, so the alarm follows it. `onSessionEnded` (however it ended, Child Mode's
  limit too) silences it, sets the next one and deletes a `isOneTimeAlarm` profile.
- `alarm/AlarmService` (foreground, `mediaPlayback`): plays `res/raw/<tone>.m4a` on `USAGE_ALARM`
  in a loop + vibration every 1.5 s, checks every second and stops when nothing is due; keeps the
  spares 60 s ahead while ringing, so a killed service comes back within a minute. Its notification
  (channel `alarm`, silent) has a Snooze action and a full-screen intent to `alarm/AlarmActivity`
  (the only new screen: time, name, Snooze, slide → unlock → `MainActivity` with
  `EXTRA_ALARM_PROFILE_ID`, where the card expands and the Ctrus read starts after 0.6 s).
- Snooze (`enableSnooze`, `snoozeMinutes` 1–15): one global `snoozedUntil`, spares moved there. Limited to `snoozeLimit`
  1/2/3/unlimited (default 1, iOS 6b1cb42), counted per alarm in `AlarmRecord.snoozesUsed`; after the last one
  `allowsSnooze` goes false, which drops Snooze from the card, alarm screen and notification. The alarm
  screen's "Open Ctrus" is always on two lines (`alarm_open_ctrus_two_lines`, the user's call).
- D8: `startMissedAlarmSession` on resume starts a session (from the occurrence's start) that the
  start alarm missed, within 30 min of the alarm, when no session runs and Accessibility is on.
  Sliding a ringing alarm starts it regardless (Accessibility off, or ringing for longer), so the
  alarm only ever stops with the Ctrus (the user's call, 2026-11-01).
- Saving needs notifications, "Alarms & reminders", (14+) full-screen intents and, on Xiaomi, MIUI's
  "Show on Lock screen" (`XiaomiLockScreenUtil`, app-op 10020; also a Recommended row in Permissions)
  (`permissions/AlarmPermissionUtil`, checked in `MainActivity` before the parent confirmation).
  Without 10020 MIUI silently keeps the alarm screen off the lock screen (seen on the POCO).
- The alarm screen copies the Pixel Clock's (7.5, checked on the emulator): always dark, a large
  "hh:mm"/"HH:mm" time with no AM/PM, the profile name, and one track with a theme-coloured pill
  dragged left to Snooze or right to "Open Ctrus" (the spec's iOS 26.0 stop-button text). With
  snooze off (the Pixel can't turn it off, so nothing to copy) the snooze half goes: a shorter,
  centred track with the pill at its start and "Open Ctrus" after it. Vibration is a 1 s full-strength pulse asked for every 2 s from `AlarmService` (iOS 960eb15 copies the system "Alert" vibration): one
  repeating waveform was cancelled by the system when the alarm screen closed (POCO), leaving only
  the sound. While it rings, `AlarmService` brings it back 3 s after it's left
  (Home, Back, power button) unless Ctrus itself is on screen or the slide is still unlocking
  (`AlarmActivity.openingAppUntil`). The direct start relies on the bound Accessibility service's
  background-launch exemption; when the phone is locked a short-lived second full-screen notification
  is posted too, which works even without it. The user's call (2026-11-01), not in the spec.
  Calls and help come first: during a call (`AudioManager.mode` in call/communication/ringtone) the
  sound and vibration pause until it ends, and with the dialer/emergency dialer/SOS in front
  (`BlockSafetyPolicy.isPhoneOrEmergency`, from the service's `ForegroundApp`) the screen isn't
  brought back but the sound goes on (an open dialer mustn't quiet the alarm). `openNfcSettings`
  holds the bring-back for 60 s so NFC can be turned on. Nor is it brought back over a browser on a ctrus.pt page
  (getting a recover.ctrus.pt unlock code: `ForegroundApp.ctrusSiteBrowser`, read from the address bar,
  its keyboard included), and opening a ctrus.pt link from Settings holds it 60 s while the page loads. The alarm volume is never touched
  (the user's call: like iOS, it's the phone's own alarm volume).
Verified on the emulator (API 37): automatic start, ringing over the lock screen, Snooze from the
alarm screen, notification and card, ringing again after it, re-armed after an app update, slide →
auto Ctrus read, emergency → silenced and a one-time profile deleted, spares cancelled.
Not verified: a real NFC stop, DST night, reboot overnight, OEM battery savers (POCO/Samsung).

**Unlock cycles count real time (`util/TrustedClock`, spec Part A1).** The emergency (3 per 4
weeks — the 2-week choice and its gear menu were dropped in both modes, the user's call) and recovery (2 per 4 weeks, cycle starts on the first one used) cycles add up
`TrustedClock.trustedElapsedMillis()` into `emergencyCycleElapsed`/`recoveryCycleElapsed` instead
of comparing the phone's date, which came back early once the date was moved forward. The clock
uses `SystemClock.elapsedRealtime()` (keeps counting asleep) and, across a reboot, trusts the
date for at most 24 h; each cycle has its own key. Checked on app resume, session start/end
(`CtrusApp`), the emergency screen and Settings. The old `*_last_reset/unlock` keys are just
ignored, with no migration. Unit tests: `TrustedClockTest`, `ScheduleSkipTest` (`./gradlew :app:testDebugUnitTest`).

**Exact alarms: SCHEDULE_EXACT_ALARM only, never USE_EXACT_ALARM.** Google Play reserves
USE_EXACT_ALARM for alarm-clock/calendar apps, so it was removed. SCHEDULE_EXACT_ALARM ("Alarms &
reminders") is granted at install on Android 12–13 but **denied by default on 14+**, so:
- `ExactAlarmPermissionUtil` checks/requests it. Like Accessibility, it gates every start: manual
  and Ctrus NFC starts on Home (`requireStartPermissions` opens `PermissionsAlertSheet`, which
  lists both), and scheduled starts (`ScheduleReceiver` skips and notifies, same as when
  Accessibility is off). It also has its own row in Settings, tappable only while missing.
- Every alarm goes through `setWhileIdleBestEffort`: exact when allowed, inexact otherwise. Calling
  `setExactAndAllowWhileIdle` without the permission throws, and used to crash starting a break.
- Break ends are time-based, not alarm-based: `BlockingState.isBreakActiveAt()` stops pausing the
  block at `breakScheduledEndMillis`, the accessibility service re-checks at that moment, and
  `SessionRepository.finalizeExpiredBreak` closes the break at its scheduled end (not "now"), from
  the alarm, the session ticker, or the service, whichever comes first.
- `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` re-arms every alarm as exact once it's granted.
Verified on the emulator (API 37, with the permission denied through `appops --uid`): start blocked
with both rows shown, the toggle opens straight to Ctrus, alarms re-armed exact after granting, a
break starts without crashing, and an overdue 5-minute break closes at exactly 300 s.

**Xiaomi Autostart (MIUI/HyperOS).** Battery-optimization exemption is AOSP's Doze/App Standby
list; Xiaomi's own manager ignores it. With Autostart off, MIUI force-stops Ctrus when the screen
locks (`AutoLockOffClean` in `dumpsys activity exit-info`) and won't let the system restart it, so
the Accessibility service stays "on" but shows "This service is malfunctioning" and nothing is
blocked (seen overnight on a POCO F2 Pro during a scheduled session). `XiaomiAutostartUtil` reads
the hidden app-op 10008 by reflection; when it's off it gates starts like Accessibility (Home
sheet, Settings row, `ScheduleReceiver` skip + notification). Not Xiaomi or unreadable → no-op.
Switchly (reviewed for this) can't detect it either; it only shows per-brand instructions.
**No persistent/foreground-service notification as a keep-alive** — the user rejected it.
**Battery optimization keeps the direct prompt** (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` +
`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` in the manifest), the user's call (2026-11-14), even though
Play only allows it when the core function needs it. Switch to `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`
(no permission, the system list) and drop the permission only if Google rejects it.
Other brands get `OemBackgroundGuide` (Xiaomi, Huawei/Honor, Oppo/Realme/OnePlus, Vivo/iQOO,
Samsung, Asus, Tecno/Infinix/itel, and a generic guide for the rest; none on Pixel). The non-Xiaomi
managers it opens are never blocked outside Child Mode, but stay blockable in it, since a child could
use them against Ctrus (the user's call, 2026-11-09). Each guide has: per-brand steps plus a best-effort deep link, never gating. `BlockingHealthMonitor`
checks every ~15 min during a session (inexact `setAndAllowWhileIdle`) and posts one dismissible
"Blocking stopped" notification per session if Accessibility isn't running. **Xiaomi background pop-ups** (`XiaomiBackgroundPopupUtil`, app-op 10021, read the same way): without
it MIUI refuses every activity the service opens (`Permission Denied Activity`), so nothing looks
blocked. It gates exactly like Autostart (welcome checklist, Home sheet, Settings row, scheduled
starts). On the POCO it's turned off again by every USB install. Settings shows a
single "Manage Permissions" row; `ui/settings/PermissionsSheet` groups Required (Accessibility,
Alarms & reminders, Xiaomi Autostart) and Recommended (battery, brand guide, pop-up help).

## Localization

The app ships in English (default), Portuguese — Portugal (`values-pt-rPT`), and Spanish
(`values-es`), matching the iOS app's three languages exactly (`Ctrus/Localizable.xcstrings`:
`en` source, `pt`, `es` — Apple's unqualified `pt` locale *is* Portugal Portuguese, not Brazilian,
so it's a direct match). No in-app language switcher — like iOS, the app just follows the phone's
system locale automatically (no `Locale.setDefault`/`AppCompatDelegate` override anywhere; Android's
normal resource-qualifier resolution handles it), falling back to English for any other language,
including generic/Brazilian Portuguese (`pt` without `-rPT`) since only Portugal Portuguese was
requested.

**Translation source**: wherever the English copy in this port matches (or closely matches) an
iOS source string, the real iOS translation was copied over rather than retranslated — queried
directly from `Localizable.xcstrings`'s JSON (`localizations.pt/es.stringUnit.value`) rather than
guessed, so terminology stays consistent with the real app a bilingual user may already know
(e.g. "Cancelar"/"Eliminar", the "tu"/"tú" informal register throughout). Strings with no iOS
equivalent — Android-only UI like the Accessibility-service disclosure dialog, the Manage-profiles
screen, or the app picker's search field — were translated fresh, matching that same informal
register and the terminology already established by the reused strings (e.g. "Definições"/
"Ajustes" for Settings, "Apps" left as a loanword in both PT and ES exactly as iOS's own
translators chose to).

**`FocusMessages.kt`'s 42 rotating messages are deliberately left English-only** — verified
against `FocusMessages.swift`, which hardcodes the array with no `String(localized:)` wrapper, so
iOS itself never localizes these; matching that exactly is the correct port, not a gap.

**Architecture**: plain `stringResource()`/`pluralStringResource()` everywhere it's called from a
`@Composable`. Two non-Composable layers needed a Context-free way to carry localized text:
- `BlockingStrategy.displayNameRes`/`descriptionRes` are now `@StringRes Int` instead of raw
  `String` (`NfcBlockingStrategy`, `NfcManualBlockingStrategy`) — resolved via `stringResource()`
  only at the UI call sites that render them (`ProfileFormFields.StrategyFields`,
  `GuidedProfileCreationScreen.ReviewContent`).
- `util/UiText.kt` — a small `data class UiText(@StringRes resId, args)` plus a `@Composable
  UiText.resolve()` extension, used wherever a plain-Kotlin layer (the two strategy
  implementations' `StrategyResult.Error`/`NeedsInput` messages, `SessionOrchestrator`'s
  `_errorMessage`/`PendingRequirement.message`) needs to produce localized, sometimes-parameterized
  text without holding a `Context`. This is the standard Android pattern for keeping ViewModels
  and domain logic Context-free while still supporting localized strings with format args (e.g.
  `error_background_stops_disabled`'s `%1$s` for the profile name).

**Capitalization (iOS `4f9e6fc`)**: English titles, step headings, toggles, menus, buttons and
alert/notification titles use Title Case; sentences (descriptions, Home pills) don't. Portuguese and
Spanish always use sentence case: only the first word and names (Ctrus, Definições/Ajustes,
Acessibilidade/Accesibilidad, Android permission names such as "Alarmes e lembretes") are capitalized,
so "Modo criança" as a title and "no modo criança" mid-sentence.

**Plurals**: real `<plurals>` resources (`apps_count`, `domains_count`, `apps_selected_count`,
etc.) for one/other counts (App/Apps, Domain/Domains, "N selected", "N minutes reusable", …) —
iOS's own xcstrings just collapses these to an English `(s)` suffix trick (`"%lld app(s)
selected"`) rather than real ICU plural rules, but Android has first-class plural support so this
port uses it properly instead of copying that shortcut; the PT/ES wording still matches iOS's
existing translations' word choice and gender agreement (e.g. "app" is feminine — "selecionada(s)"
— matching iOS's own translated plural strings, which was cross-checked before writing the
Android `one`/`other` forms).

Regenerating the three `strings.xml` files (if new keys are added) uses a small one-off Python
script that was written for this pass (not checked into the repo — it lived in the session's
scratchpad) that queries `Localizable.xcstrings` for exact-string matches and emits all three
locale files from one Python dict keyed by resource name; there's no ongoing build-time dependency
on it, it was just the fastest way to author ~260 correctly-cross-referenced strings across three
languages in one pass without them drifting out of sync with each other.

As of the current pass:

- **`data/`** — Room persistence (`BlockedProfileEntity`, `BlockedProfileSessionEntity`),
  `ProfileRepository`/`SessionRepository` mirroring the static methods on
  `BlockedProfiles.swift`/`BlockedProfileSessions.swift`, `SessionTimeCalculator` ported from the
  iOS source (trimmed to the break-only case — see below).
- **`strategy/`** — exactly the two strategies `StrategyManager.pickerStrategies` offers: **Ctrus
  NFC** (`NfcBlockingStrategy`, NFC required to start and stop, same tag to stop) and **Manual +
  Ctrus NFC** (`NfcManualBlockingStrategy`, manual start, NFC to stop). The other iOS strategy
  classes (`ManualBlockingStrategy`, `NFCTimerBlockingStrategy`, `NFCPauseTimerBlockingStrategy`,
  `NFCSoftUnblockBlockingStrategy`, `ShortcutTimerBlockingStrategy`) are real Swift files but
  never reachable through the app's create/edit-profile UI — not ported. Because of this, pause
  state, soft-unblock grants, session timers, and `BlockedProfileSchedule` are all gone too (they
  only ever existed to serve the strategies/feature that got cut) — breaks are the *only* thing
  left that can put a session in a non-`isActive` "restrictions suspended" state.
- **`blocking/`** — `BlockDecisionEngine` resolves real deny-list/allow-list decisions from
  `BlockingStateHolder`, an in-memory cache reactively derived from Room (the in-process
  replacement for iOS's App-Group `SharedData` snapshot layer).
- **`scheduling/`** — `AlarmSchedulingGateway`/`ExpiryReceiver`, trimmed to the one thing that's
  actually reachable: auto-resuming blocking when a break (the Breaks section in the profile
  form) elapses.
- **`session/SessionOrchestrator`** — the `StrategyManager.swift` equivalent: owns the active
  session/profile, the once-a-second timer, focus-message rotation, break/emergency-unblock
  orchestration. No "Reset Blocking State" action — iOS's version clears `ManagedSettings`
  restrictions and ghost `DeviceActivity` schedules, neither of which exist in this trimmed
  architecture (blocking state is 100% derived reactively from Room), so keeping the Settings row
  would've been a button that does nothing — cut instead of faked.
- **`network/RecoveryCodeClient`** — calls the real production `recover.ctrus.net` worker
  (`/verify-code`), matching its request/response shape exactly.
- **`settings/AppPreferences`** — DataStore-backed emergency/recovery-unlock counters (with
  weekly reset), device id, intro-seen flag, review-prompt gate.
- **`picker/InstalledAppsRepository`** — the Android replacement for iOS's `FamilyActivityPicker`:
  real installed-app list via `PackageManager`, profiles store plain package names.
- **UI** — `HomeScreen` (3D mascot, styled profile cards, launcher bar — see above),
  `ProfileFormScreen` (full create/edit form — see above), `ActiveSessionScreen` (live
  timer/break/emergency, bound to `SessionOrchestrator`), `SettingsScreen` (theme, app icon, real
  recovery-code verification, device id).

**`nfc/`** — `NfcTagDecoder` + `NfcScanController` port the read side of NFCScannerUtil.swift:
`NfcAdapter.enableReaderMode` scoped to exactly when a scan is pending (started/stopped from a
`DisposableEffect` on `pendingRequirement` in `MainActivity`), preferring a well-known-type NDEF
URI record whose host is `ctrus.net` and falling back to the tag's UID hex, matching iOS byte for
byte — a tag written by the iOS app should read identically here. **Only reading is ported**:
`NFCWriter.swift` and `NFCScannerUtil.writeURL` have zero call sites anywhere in the iOS
Views/Components (confirmed by grep) — nothing in the shipped app ever writes an NFC tag, so
there's no write feature to build. `PendingRequirementDialog` shows live scan status (with
NFC-hardware-missing / NFC-disabled states, the latter deep-linking to
`Settings.ACTION_NFC_SETTINGS`) instead of the old "not wired up yet" placeholder.

**Bug fixed — the system's "tag read" screen sometimes appeared while Ctrus was in front** (seen
when adding a tag in profile creation, on a POCO F2 Pro / Android 12). Reader mode is claimed the
whole time `MainActivity` is resumed, but the tag used to be read in a coroutine *after* the
reader-mode callback returned, racing the NFC stack's presence check; and reader mode requested
while NFC was off never took effect once NFC was turned on from Quick Settings. Now
`NfcScanController` reads the tag synchronously inside the callback, sets a 1 s
`EXTRA_READER_PRESENCE_CHECK_DELAY`, re-claims reader mode when the adapter turns on and when the
window regains focus, and logs to the `CtrusNfc` tag. Verified on that device: 9 taps (some with
no scan pending) all went to Ctrus, none to the system.

**Only a real Ctrus can be registered (iOS `9fd42fd`).** Each Ctrus carries an NDEF external record
`ctrus.pt:sig` with a P-256 ECDSA/SHA-256 signature of `"ctrus-tag-v1:" + UID`, in CryptoKit's raw
r ‖ s form (`nfc/CtrusTagSignature` converts it to DER for Java; same public key as iOS).
`NfcTagRead.isGenuineCtrus` carries the result. Registering a tag (a profile's physical unlock,
the parents' Ctrus in setup/settings, the child's Ctrus) turns away tags without it, with "This
isn't a Ctrus." (`TagReadDialog(requiresGenuineCtrus = true)`, and `PhysicalUnlocksFields`);
checking a tag already registered still goes by UID/code only, so older tags keep working.
**Writing/signing tags is developer-only and never goes in this repo** (the user's call: on iOS
it's an untracked `CTRUS_DEVELOPER`-only writer). Unit tests: `CtrusTagSignatureTest`.

**`permissions/AccessibilityPermissionUtil`** + **`ui/intro/`** — the onboarding screen, following
Switchly's pattern: `AccessibilityDisclosureDialog` is a mandatory, checkbox-gated consent dialog
(Play policy requires prominent disclosure before sending the user to
`Settings.ACTION_ACCESSIBILITY_SETTINGS` — no attempted deep link to the specific toggle, just the
plain intent, matching Switchly) shown before `PermissionsIntroScreen` launches Settings;
status is re-checked via a `Lifecycle.Event.ON_RESUME` observer (`AccessibilityManager
.getEnabledAccessibilityServiceList`, falling back to `Settings.Secure` directly), not polling.
Gated on the same `showIntroScreen`-once-then-permanent-dismiss flag as
`HomeView.swift`/`AnimatedIntroContainer.swift`; the 3-second "still here?" nudge is ported too,
reworded for Android's actual flow (find-Ctrus-in-the-list) instead of iOS's Screen-Time-passcode
message, which doesn't apply here.

**`model3d/`** + **`ui/dashboard/RotatingModel3DView`** — the rotating 3D mascot, no longer
blocked: the user exported the actual Fusion 360 source (not the iOS `.usdz`) directly to
`app/src/main/assets/models/VF_Ctrus_Cima_FV.obj`+`.mtl` as one Body per named group, which
sidesteps the earlier "no usdz→glTF converter available" problem entirely. No maintained Android
library loads OBJ directly (Filament/SceneView need glTF; older engines like Rajawali are
unmaintained), so `ObjParser` is a small hand-rolled parser and `CtrusModelGlRenderer` a ~150-line
OpenGL ES 2.0 renderer (VBOs, one draw call per group, simple Lambert shading) — genuinely simpler
than pulling in and converting for a full 3D engine for one static, untextured model. Recoloring:
the source file's two materials are `Verde_PLA` (green — the fruit, recolored to the current theme
color every frame) and `Brnaco_PLA` (white — the segment dividers, always fixed), matching onto
groups named `V_Baixo`/`V_Cima` vs `B_Cima`/`B_Baixo`; the renderer picks accent-vs-static purely
by the `V_`/`B_` name prefix, so a re-export with the same group-naming convention (any color
variant — the source model happens to be the Lime-green one, but the app always recolors it) drops
in without code changes. Rotation is free drag (yaw unrestricted, pitch clamped ±80°) via a plain
`View.OnTouchListener` on the `GLSurfaceView`, `RENDERMODE_WHEN_DIRTY` (no idle auto-spin, matching
iOS). **Not yet visually verified on a device/emulator** — compiles clean, but nobody has actually
looked at the rendered model yet; check on first run that it appears, rotates smoothly, and
recolors correctly when the theme changes in Settings.

**Widget (iOS `48ba661`)**: `widget/CtrusWidgetProvider`, a plain `AppWidgetProvider` placed at 3×2 and resizable both ways (down to 2×2), the Ctrus centred (no
Glance): the Ctrus rendered from the 3D model (`drawable-nodpi/ctrus_3d_*.png`, copied from iOS's
`CtrusWidget/Assets.xcassets/Ctrus3D*.imageset`) on the theme's pastel, with the launcher's corner
radius on 12+. Tapping it opens the app; `ThemeManager.select` updates it, nothing else does.
Verified on the emulator: added from the picker, opens the app, follows a theme change.

**NFC is required** (`android.hardware.nfc` `required="true"`, iOS `8e0af1f`): Play doesn't offer
the app to phones without NFC. Sideloading still works, so the no-NFC states stay.

Still pending, in the order the plan tackles them next:
- The ongoing-notification replacement for iOS's Live Activity.
- Play In-App Review prompt.

**`icon/`** — app-icon switching is real: `AppIconController.select` enables exactly one of four
`<activity-alias>` entries in AndroidManifest.xml (Orange/Lime/Lemon/Dark, each targeting
`.MainActivity`, reusing the existing `drawable/ic_app_icon_*` art directly rather than duplicating
it into `mipmap/`) and disables the rest via `PackageManager.setComponentEnabledSetting`, the
Android analog of iOS's `UIApplication.setAlternateIconName`. `.MainActivity` itself no longer
carries the LAUNCHER intent-filter (moved onto the aliases) — it keeps only the `ctrus.net` deep
link filter. Selection persists via `AppPreferences.selectedAppIcon`/`setSelectedAppIcon`, wired
into `SettingsScreen`'s existing icon picker. **Known Android platform limitation, not a bug**:
most launchers only redraw the home-screen icon after the next launcher refresh or app
relaunch/reboot — the underlying alias switch is applied immediately (verified in the merged
manifest: exactly one alias `enabled="true"` at a time), but don't expect an instant icon flip the
moment you tap a swatch in Settings.

Deliberately out of scope (dead/inapplicable code on the iOS side, or no Android equivalent worth
building) — see the plan file for the full reasoning: the iOS Home dashboard's Activity/heatmap
card (feature-flagged off in the shipped iOS app), the Debug screen, AppIntents/Shortcuts, CSV
export (confirmed unused in the iOS source itself), and — per the rule above — every strategy
outside `pickerStrategies` and the whole `BlockedProfileSchedule`/soft-unblock-grant subsystem.

The launcher icon and app-icon preview assets (`res/drawable/ic_app_icon_*`,
`res/mipmap/ic_launcher*`) are the real ported Ctrus artwork, not placeholders. **Source of truth
is `Ctrus/Assets.xcassets/AppIcon{Orange,Lime,Lemon,Dark}Preview.imageset/*.png` on the iOS
side** — those are Xcode's pre-rendered flat exports of the actual layered `.icon` bundles
(`Ctrus-icon-*.icon/`, Apple's iOS 26 "Liquid Glass" composited-icon format: per-layer PNGs +
`icon.json` describing scale/translation/fill/blend per layer). The `.icon` bundles' raw layer
PNGs are NOT usable directly — they're uncomposited inputs to Xcode's icon renderer, not finished
icons — so always copy from the `*Preview.imageset` flat exports, never the `.icon` bundle
`Assets/` folders. If the iOS artwork changes again, re-copy from there (same filenames, direct
`cp`, no image processing needed) rather than assuming what's already in the Android repo is
current — it drifted out of date once already (an 11-day-stale copy caught in this session).

## Build

Builds clean: `./gradlew :app:assembleDebug` succeeds (verified using Android Studio's
bundled JBR as JAVA_HOME, since there's no separate system JDK). Only verified to
compile and package, not run on a device/emulator yet — visually check the screens
against the iOS app once you can launch it, since none of the layout has been eyeballed
outside of reading the source.

Toolchain is current-stable as of when this was last built: Gradle 9.7.0, AGP 9.3.1,
Kotlin 2.4.10, Compose BOM 2026.06.01. AGP 9 has Kotlin support built in, so there's no
separate `org.jetbrains.kotlin.android` plugin or `kotlinOptions` block — don't add them
back if a migration guide/older tutorial suggests it.
