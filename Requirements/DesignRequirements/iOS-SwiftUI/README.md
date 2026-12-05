# Tracky: native iOS design (SwiftUI, iOS 26 Liquid Glass)

Reference designs for a future native SwiftUI rewrite of the iOS app. The look follows the Android/Compose app:
project accent colors, mono-digit timers and task cards with progress bars. Every surface is built from stock
SwiftUI components and the iOS 26 Liquid Glass system.

**Open `tracky-ios.html` in a browser.** One self-contained file, no network needed.

- **Light / Dark** switch at the top right. You can also deep-link with `?theme=dark` or `?theme=light`.
- **Zoom** 60 / 80 / 100 %, or `?zoom=.6`.
- The jump bar scrolls to each section, and each frame's caption names the SwiftUI APIs to use.
- 43 screens, each shown in four layouts side by side: **iPhone portrait** (iPhone 16 Pro, 393 × 852 pt),
  **iPhone landscape** (852 × 393 pt), **iPad portrait** (11", 820 × 1180 pt) and **iPad landscape** (1180 × 820 pt).
  There is no separate iPad section: every layout lives with its feature. Combinations iOS doesn't have
  (rotated Lock Screen, Dynamic Island on iPad) are shown as dashed placeholders with the reason.

> The HTML is a mock-up. The glass effects are approximated with CSS `backdrop-filter`. The real
> `.glassEffect()` adds refraction, specular highlights and morphing that a browser can't reproduce.

---

## 1. Navigation: Android drawer → iOS

| Android (Compose)                        | iOS 26 (SwiftUI)                                                                 |
|------------------------------------------|----------------------------------------------------------------------------------|
| `ModalNavigationDrawer` / `NavigationRail` | `TabView` with `Tab`s, floating Liquid Glass tab bar (iPhone); `.tabViewStyle(.sidebarAdaptable)` → glass sidebar (iPad) |
| Drawer: Projects                         | **Projects** tab (root `NavigationStack`)                                        |
| Drawer: Archive                          | **Archive** tab                                                                  |
| Drawer: Reminders (no target yet)        | Dropped: not part of the iOS app                                                |
| Drawer: Settings, About & Feedback        | **Settings** tab → About & Feedback row                                          |
| Drawer: Trash                            | **Trash** tab                                                                    |
| Drawer: Tracky Pro                       | Settings → **Tracky Pro**, plus paywall `.sheet` wherever a Pro feature is tapped |
| `SearchTopAppBar`                        | `Tab(role: .search)`: trailing search tab whose field docks at the bottom         |
| Top app bar back arrow                   | `NavigationStack` back button (glass circle)                                     |
| `UserProfileButton`                      | Leading toolbar button with the user's initials (e.g. "JV") → **Account** sheet |
| Nav3 back stack / `Route`                | `NavigationStack(path:)` with a `Hashable` route enum per tab                    |
| Adaptive layouts (`TrackyAdaptive*`)     | `NavigationSplitView` (iPad), `ViewThatFits` / `horizontalSizeClass` for detail   |

Tabs: `Projects · Archive · Trash · Settings` + `Search`. Use `.tabBarMinimizeBehavior(.onScrollDown)`
on Projects so the bar shrinks while scrolling cards. Detail screens hide the tab bar with
`.toolbar(.hidden, for: .tabBar)` and put their primary action in a bottom glass toolbar.

## 2. Android pattern → iOS pattern

| Android                                      | iOS                                                                          |
|----------------------------------------------|------------------------------------------------------------------------------|
| Long-press → selection mode + `SelectionTopAppBar` | `.contextMenu(menuItems:preview:)` for single actions; `EditMode` + bottom `ToolbarItemGroup(placement: .bottomBar)` for bulk |
| Sort `ModalBottomSheet`                      | Toolbar `Menu` with `Picker("Sort by", …)` (checkmarks) + "Select Projects" / "Reorder" |
| Add-project bottom sheet / `EditTextScreen`  | No sheet: `+` pushes Project detail in edit mode for a new project; glass ✕ (`.cancellationAction`) and prominent ✓ (`.confirmationAction`) |
| `AlertDialog`                                | `.alert` (iOS 26 capsule buttons); destructive bulk actions use `.confirmationDialog` anchored to the button |
| Color picker dialog                          | "Project color" row in edit mode → system `ColorPicker`                      |
| Export via share intent                      | `ShareLink` + `Transferable` (PDF / JSON) → system share sheet               |
| Checkbox                                     | Round Reminders-style check (custom `ToggleStyle`)                           |
| Swipe / overflow per row                     | Long press or "Select" → `EditMode` multi-select; top text button Reactivate / Restore |
| Snackbar                                     | Inline banner or `.sensoryFeedback(.success)`; no toast component            |
| Empty states                                 | `ContentUnavailableView`                                                     |
| Foreground-service notification              | ActivityKit Live Activity + Dynamic Island (`iosApp/TrackyTimerWidget` exists) |
| RevenueCat paywall screen                    | `SubscriptionStoreView` (or RevenueCat `PaywallView`) inside a sheet         |
| Google / Apple social buttons                | `SignInWithAppleButton` (system) + Google button with `.buttonStyle(.glass)`  |

## 3. Liquid Glass usage rules

Glass is for the **navigation layer only**. Content stays opaque.

- **Glass:** tab bar, toolbar buttons and capsules, bottom toolbars, menus, partial-height sheets,
  confirmation popovers, the iPad sidebar. Use the system components; they are glass automatically on iOS 26.
- **Custom glass** (only where a custom floating control is unavoidable): `.glassEffect(.regular.interactive(), in: .capsule)`,
  grouped in a `GlassEffectContainer` so neighbours morph together.
- **Primary actions:** `.buttonStyle(.glassProminent)` (tinted with the app accent). Secondary: `.buttonStyle(.glass)`.
- **Never glass:** project cards, task cards, list rows, the calendar or charts. These are content.
- Toolbar items next to each other are merged into one capsule by the system. Use `ToolbarSpacer` to split groups.
- Content scrolls under the bars. iOS 26 adds the scroll-edge blur, so don't add custom gradients or dividers.

## 4. Color mapping

System semantic colors plus the Tracky tint. Set the app accent in the asset catalog (`AccentColor`) with
light and dark variants, so all glass-prominent buttons, links, toggles and selection pick it up.

| Role                     | SwiftUI                                         | Light       | Dark        |
|--------------------------|-------------------------------------------------|-------------|-------------|
| App accent (tint)        | `Color.accentColor`                              | `#475D92`   | `#B0C6FF`   |
| On accent                | custom `onAccent`                               | `#FFFFFF`   | `#152E60`   |
| Screen background        | `Color(.systemGroupedBackground)`               | `#F2F2F7`   | `#000000`   |
| Cards / rows             | `Color(.secondarySystemGroupedBackground)`      | `#FFFFFF`   | `#1C1C1E`   |
| Text                     | `.primary` / `.secondary` / `.tertiary`         | system      | system      |
| Separators               | `Color(.separator)`                             | system      | system      |
| Destructive              | `.red` (`role: .destructive`)                   | system      | system      |
| Project accent           | `ProjectAccent.color(argb:)` (already in `iosApp/Shared`) | per project | per project |
| On project accent        | `ProjectAccent.onAccent(useLightTextColor:)`    | white / `#1A1C1E` | same  |

Project accents are used for card fills, play/pause tiles, progress bars, timer digits, chart bars and the
calendar heat levels (opacity 18 / 36 / 60 / 100 %).

Feature lists on **Welcome** and **Paywall** reuse Android's `FeatureAccentColors`, cycled in list order:
Blue `#2196F3`, Green `#4CAF50`, Orange `#FF9800`, Purple `#9C27B0`, Pink `#E91E63`, Teal `#009688`,
Amber `#FFC107`, Indigo `#3F51B5`. They are identical in light and dark mode. Like Android, each feature is a card
(`secondarySystemGroupedBackground`, corner radius 22, continuous) with a 1.5 pt border in its accent, and the
SF Symbol is drawn in the accent on an 18 % accent circle. For timer text on light backgrounds, darken bright accents
(e.g. orange `#F39B19` → `#D9840C`) to keep contrast.

## 5. Typography

SF Pro replaces Inter and SF Mono replaces Roboto Mono, so nothing needs bundling.

| Use                         | SwiftUI                                                        |
|-----------------------------|----------------------------------------------------------------|
| Screen titles               | `.navigationTitle` (large / inline), `.navigationSubtitle` (iOS 26) |
| Hero timer (44 pt)          | `.font(.system(size: 44, weight: .semibold, design: .monospaced))` |
| Card timer (36 pt)          | `.font(.system(.largeTitle, design: .monospaced, weight: .semibold))` |
| Row durations               | `.font(.body.monospaced().weight(.semibold))`                  |
| Live timers                 | `Text(timerInterval:countsDown:)` / `TimelineView(.periodic(from:by:))` + `.monospacedDigit()` |
| Card meta labels            | `.font(.caption2.weight(.semibold))` + `.textCase(.uppercase)` |

Support Dynamic Type everywhere. Card timers should use `.minimumScaleFactor(0.6)` instead of truncating.

## 6. Screen inventory

Custom cards use 18 pt continuous corners (`.rect(cornerRadius: 18, style: .continuous)`), project cards and the duration hero 20 pt, grouped lists 20 pt.


| Section            | Screen                       | Android source                                  | Key SwiftUI                                         |
|--------------------|------------------------------|-------------------------------------------------|-----------------------------------------------------|
| Onboarding         | Welcome                      | `WelcomeScreen`                                 | `ScrollView`, `Label` features, `.safeAreaInset` CTA |
|                    | Notifications pre-prompt     | `NotificationPermissionScreen`                  | `UNUserNotificationCenter.requestAuthorization`     |
|                    | Paywall                      | `PaywallScreen`                                 | `SubscriptionStoreView`, `.prominentPicker`         |
| Auth               | Log in                       | `LoginScreen`                                   | `Form`, `SignInWithAppleButton`, `.textContentType` |
|                    | Create account               | `RegisterScreen`                                | `Form`, footer validation, `Toggle` terms           |
|                    | Account created              | `RegisterSuccessScreen`                         | `ContentUnavailableView`                            |
|                    | Forgot / set new password    | `ForgotPasswordScreen`, `ResetPasswordScreen`   | `Form`, `.newPassword`, `.onOpenURL`                |
|                    | Email verified               | `EmailVerificationScreen`                       | `ContentUnavailableView`, `.symbolEffect`           |
|                    | All auth screens · iPad landscape + portrait | same screens, `horizontalSizeClass == .regular` | Form inside a 540 pt card (grouped background) centered on a brand gradient from the app icon; toolbar at the window edge |
| Projects tab       | Overview                     | `ProjectOverviewScreen`                         | `LazyVStack(pinnedViews:)`, toolbar capsule         |
|                    | Sort & select menu           | `SortBottomSheet`                               | `Menu` + `Picker`                                   |
|                    | Context menu                 | long-press / `ProjectOverviewSelectionTopAppBar`| `.contextMenu(preview:)`                            |
|                    | Selection mode + delete      | selection app bar + delete dialog               | `EditMode`, bottom bar, `.confirmationDialog`       |
|                    | Search (projects only, results as project cards) | `ProjectOverviewSearchTopAppBar` | `Tab(role: .search)`, `.searchable`, `ProjectCard`  |
|                    | Empty state / project limit  | `EmptySection`, limit dialog                    | `ContentUnavailableView`, `.alert`                  |
| Detail             | Project detail, edit mode, new project, export | `ProjectDetailScreen`, `ProjectDetailExport` | accent-tinted header, `HStack` tiles, horizontal day tiles, `ProgressView`, export `Menu` of `ShareLink`s |
|                    | Task detail                  | `TaskDetailScreen`                              | Tinted header + duration card, `Grid` sessions table (read-only) |
|                    | Daily overview               | `DailyOverviewScreen`                           | custom heat-map `Grid`, `List`                      |
|                    | Archived project             | `ProjectArchiveDetailScreen`                    | read-only detail + bottom "Reactivate"              |
| Sheets & alerts    | Export share sheet           | `ProjectDetailExport`                           | `ShareLink`, `Transferable`                         |
|                    | Stranded timer review        | `strandedtimer`                                 | `.sheet` `.medium`, `.interactiveDismissDisabled()` |
|                    | Notifications are off        | `timerpermission`                               | `.alert` → notification settings URL                |
|                    | Account sheet                | `UserProfileButton`, logout dialog              | `.sheet` with detents, devices list                 |
| Other tabs         | Archive, Archive · selection | `ProjectArchiveScreen`                          | `ProjectCard` stack, long press / Select → `EditMode`, "Reactivate" text button |
|                    | Trash tab, Trash · selection, Settings, Log out | drawer, `ProjectTrashScreen`  | `ProjectCard` stack, `EditMode`, "Restore" text button, Settings-style `List`, `.alert` |
| System             | Live Activity, Dynamic Island| `TrackyTimerLiveActivity.swift` (exists)        | ActivityKit, `Button(intent:)`                      |

## 6a. Layouts per size class

Every screen is designed for all four layouts. The same SwiftUI view adapts; only the container changes.

| Screen type | iPhone landscape | iPad landscape | iPad portrait |
|---|---|---|---|
| Tab roots (Projects, Archive, Trash, Settings, Search) | Content inside the safe area (59 pt side insets), compact tab bar | `NavigationSplitView`: glass sidebar · list · detail | List · detail (sidebar from the toolbar button) |
| Pushed details (project, task, edit, calendar) | Same view, inside the safe area | Sidebar · project list · this view as detail | Detail only (`columnVisibility = .detailOnly`), readable width |
| Sheets | Full-height sheet within the safe area | Centered form sheet (`.presentationSizing(.form)`); share = popover | Same |
| Alerts | Centered | Centered on the window, not the column | Same |
| Onboarding & auth | Message left, actions right where the portrait stack doesn't fit | 540 pt card centered on the brand gradient | Same card |
| Lock Screen Live Activity | — (Lock Screen doesn't rotate) | Centered on the iPad Lock Screen | Same |
| Dynamic Island | — | — (no Dynamic Island on iPad) | — |

The project-tinted header on detail screens is always full-bleed: it runs edge to edge and extends under the
navigation bar (`.background(accent.opacity(0.16), ignoresSafeAreaEdges: [.top, .horizontal])`), while its
content respects the safe area / readable width.

Landscape-specific arrangements on iPhone: the long-press context menu places the preview and the menu side
by side, and Welcome / pre-prompt / Account created / Email verified put their buttons on the right.

## 7. Free vs Pro behaviour (from `basic_free_user_flow.md`)

- Pin / Archive / Export / Create subtask show a small `lock.fill` badge in menus for free users, and tapping one
  presents the paywall as a `.sheet`. The menu item is never hidden, so the feature stays discoverable.
- The sixth project shows the "Maximum number of projects reached" `.alert` ("Show Subscription Offers" / "Cancel").
- For free users the Archive tab shows a `ContentUnavailableView` upsell instead of the list.

## 8. Decisions made in this design (check these)

- **SF Pro / SF Mono instead of Inter / Roboto Mono:** native and Dynamic-Type friendly. Swap back if brand consistency matters more.
- **Project cards keep the full accent fill** from Android. That's the strongest brand element; everything around them is system styling.
- **Checkboxes are round** (Reminders style) instead of Material squares.
- **The Account sheet** (sync status + devices) is new. Android has no direct equivalent yet, but Pro cross-device sync needs a home.
- Prices on the paywall are sample values. Real ones come from StoreKit / RevenueCat.

## 9. Icons

Use SF Symbols only, one symbol per meaning across the whole app. Trash/delete is always `trash`
(outline: unselected tab, menus, toolbars, context menus) or `trash.fill` (selected tab, swipe action, Settings-style icon tile).
Never mix in other bin shapes.

Tab bar: unselected tabs show the outline symbols (`folder`, `archivebox`, `trash`, `gearshape`) in the default
label color; the selected tab shows the filled variant (`folder.fill`, …) tinted with the primary color. This is
the iOS default for `Tab` symbols, so pass the outline names and don't override `symbolVariants`.
