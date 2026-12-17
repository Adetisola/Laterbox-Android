# Laterbox Android — Complete Screen Inventory & Information Architecture Proposal

- **Date**: 2026-12-17
- **Scope**: Cross-repo verified across `Laterbox-Android` (`main`, `6fa9e1b`, v1.0.98 / code 98), `Laterbox-API` (`main`), and `Laterbox-Website` (`control-centre`).
- **Supplied Screenshots Cross-Check**: All 13 screenshots from `Screenshots.zip` (captured 2026-12-17, 11× `720×1600` PNG + 2× `648×2064`/`648×2125` long JPG) were extracted and inspected at full resolution alongside every `*Screen.kt` and modal sheet in the codebase.

---

## 1. Supplied Screenshots Verification Matrix

| # | Screenshot File | Screen / State Shown | Confirmed Findings vs. Non-Issues |
|---|---|---|---|
| 1 | `Screenshot_20261217-171409.png` | Watch → Discover (scrolled: Picked For You, Popular in Your Interests, Recommended Discoveries) | **Confirmed**: Bottom bar morphs Watch cluster width to cram icon-only Downloads + Watchlist next to Watch. **Non-issue**: WhatsApp floating bubble on right is OS-level; `DEBUG · STAGING` bar is internal flavor only; Santa hat/snow are remote-configured Festive Experience. |
| 2 | `Screenshot_20261217-173646.png` | Watch → Discover (top: Hero Carousel, Category chips, Continue Watching) | **Confirmed**: Clean hero + Continue Watching; bottom bar inline-expanding Watch cluster crowds adjacent tabs; `Watch now` CTA uses white text on `#E07048` (3.15:1 WCAG AA fail). |
| 3 | `Screenshot_20261217-173658.png` | Home (Good evening, Quick Save link bar, Recent Inbox, Continue Watching, Your Watchlist, Collections) | **Confirmed**: Quick Save `Save Link` button is 36dp tall (<48dp) with hardcoded `Color.White` on `#E07048`; computed `greetingSubtitle` is unused; overall hierarchy is strong and worth tightening slightly. |
| 4 | `Screenshot_20261217-173708.png` | Inbox (All / Unread / Media Ready / Scheduled / Articles, 1 saved link) | **Confirmed**: Floating header stack (`topChromeHeightDp ~ 176dp`) consumes excessive vertical height; `Archive read` and banner dismiss buttons are 28–32dp (<48dp); Inbox expands Downloads into bottom bar. |
| 5 | `Screenshot_20261217-173716.png` | Downloads (1 downloaded series, filter chips, Storage button) | **Confirmed**: Clean layout; Watch bottom bar cluster expanded; large empty area below single item is normal for 1 download, though row density can be slightly tighter. |
| 6 | `Screenshot_20261217-173725.png` | Watchlist (3 saved titles, 2-col grid, filter chips) | **Confirmed**: Filter chips are ~28–30dp tall (<48dp) without `Role.Tab`; `Viewing History` callback is wired `null` in NavGraph; Watch bottom bar expanded. |
| 7 | `Screenshot_20261217-173735.png` | Profile (guest "Laterbox Reader", History, Library: Liked titles & Watchlist, Collections) | **Confirmed**: `Liked titles` and `Watchlist` cards in Library are ~200dp+ tall each with ~60% empty dark space on the right, pushing `Collections` almost completely off-screen! |
| 8 | `Screenshot_20261217-173821_Laterbox.png` | Downloads (populated: 9 saved · 716.2 MB, Ready to download strip, 4 series rows) | **Confirmed**: Populated state looks good; compacting card padding & clarifying episode/size metadata improves scan speed. |
| 9 | `Screenshot_20261217-173839_Laterbox.png` | Downloaded Series Detail (`My Hero Academia`, Season 1, 3 episodes) | **Confirmed**: Clean episode rows; code audit reveals triple bottom padding in `DownloadedSeriesDetailScreen.kt`. |
| 10 | `Screenshot_20261217-173847_Laterbox.png` | Profile (personalized "Timi" with avatar, History, Library, Collections) | **Confirmed**: Same oversized Library cards (`Liked titles` 8 titles, `Watchlist` 14 titles) pushing `Collections` to the very bottom edge of the viewport. |
| 11 | `Screenshot_20261217-173852_Laterbox.jpg` | Settings (long capture: Theme, 9 categories, About Laterbox, On-Device Insights) | **Confirmed**: Duplicate Sparkles icon on both `Your Week in Laterbox` and `Reminders & AI`; `Starter Guide` row is currently broken due to `LaterboxNavGraph.kt:3282` brace bug. |
| 12 | `Screenshot_20261217-173904_Laterbox.png` | Your Week in Laterbox (Weekly Recap) | **Confirmed**: Clean editorial bento cards; code audit reveals missing `navigationBarsPadding()` at bottom, raw M3 `FilterChip` (Roboto font), and missing TalkBack `contentDescription` on 7-day bar chart. |
| 13 | `Screenshot_20261217-174002_Laterbox.jpg` | Title Detail (`Ted`, long capture) | **Confirmed (HUGE UX FINDING)**: On a TV Series, `Cast` and `More Like This` sit **above** `Seasons & Episodes`! Users must scroll past 2 entire carousels just to reach episodes. Also white text on `#E07048` `Continue S2·E6` fails WCAG AA contrast. |

---

## 2. Navigation & Information Architecture Proposal

### 2.1 Locked 4-Tab Phone Shell (`Home | Inbox | Watch | Profile`)
```
┌──────────────────────────────────────────────────────────┐
│                 Laterbox Android Shell                   │
├──────────────┬──────────────┬──────────────┬─────────────┤
│     Home     │    Inbox     │    Watch     │   Profile   │
│  (Resume &   │ (Saved Links │ (Segmented:  │ (Identity,  │
│  Quick Save) │  & Reading)  │  Discover |  │  History,   │
│              │              │  Downloads | │  Liked,     │
│              │              │  Watchlist)  │  Watchlist, │
│              │              │              │  Collections│
│              │              │              │  & Settings)│
└──────────────┴──────────────┴──────────────┴─────────────┘
        ▲ Assistant Dock Lip + FloatingAssistantHud (preserved unchanged)
```

### 2.2 Key IA Refinements & Reasoning
1. **Eliminate Bottom-Bar Width Morphing**:
   - **Before**: Tapping `Watch` expanded its bottom-bar cluster from `weight(1f)` to `weight(2.35f)` to cram icon-only `Downloads` and `Watchlist` buttons next to `Watch`; tapping `Inbox` expanded `Downloads` beside `Inbox`. This shifted neighboring tabs horizontally, lacked text labels for sub-destinations, and violated Android spatial predictability.
   - **After**: `LaterboxDockedBottomBar` renders 4 calm, equal-weight, spatially fixed destinations (`Home | Inbox | Watch | Profile`).
   - **Watch Sub-Navigation**: `WatchContainerScreen` renders a sleek, full-width `LaterboxSegmentedControl` (`Discover | Downloads | Watchlist`, with live active-download count badge on `Downloads`) right below the top bar. Legacy routes `downloads` and `movies/watchlist` continue to work seamlessly (either directly or by routing into `Watch` with the matching segment pre-selected).
   - **Inbox → Downloads**: Keep `Inbox` focused on reading/saving; users reach `Downloads` in 2 taps via `Watch → Downloads` (or via a clean `Downloads` entry in Settings / `SavedItemDetailSheet` offline playback), without crowding the bottom bar.
2. **Tablet Side Panel Parity (`LaterboxPersistentSidePanel`)**:
   - Align `LaterboxPersistentSidePanel` with the phone shell so tablet users have `Home`, `Inbox`, `Watch`, `Downloads`, `Watchlist`, `Profile`, `Notifications`, and `Settings` (fixing the missing `Home` and `Profile` destinations).
3. **Collections Stay in Profile**:
   - Per product direction, `Collections` remain housed in `Profile` (with compact Library cards above them so Collections are immediately visible without excessive scrolling) and reachable via `Inbox` top-bar folder icon and `Home` Collections shelf.
4. **Assistant Entry Point Preserved**:
   - Per user direction, `AssistantDockLip` and `FloatingAssistantHud` remain unchanged.

---

## 3. Complete Screen & State Inventory (All 31 Screens + 4 Key Sheets)

| Screen | Route / Entry | Primary Purpose & Main Action | States Covered | Priority Issues Found |
|---|---|---|---|---|
| **HomeScreen** | `home` (Tab 1) | Resume activity & quick-save links | Loading, First-run empty, Search empty, Populated | P0: `Save Link` 36dp height & dark contrast; P1: unused `greetingSubtitle`. |
| **InboxScreen** | `inbox` (Tab 2) | Triage/read/filter saved links (`Unread\|All\|Archive`) | Loading, Empty/scope, Search empty, Multi-select, Refreshing | P0: 28–32dp dismiss/archive targets; P1: dense 176dp header, dead `headerHeightPx` nested scroll. |
| **WatchContainerScreen** | `movies` (Tab 3) | Unified cinema hub (`Discover\|Downloads\|Watchlist`) | Segment switching, Search expand | P0: Unused `segmentOptions`; wire live `Discover\|Downloads\|Watchlist` segmented control. |
| **MoviesScreen** | Inside `Watch` (`DISCOVER`) | Hero, Continue Watching, EI v3 personalized rails, genre browse | Loading skeletons, Offline/fixtures, Filtered, Error/retry, Empty | P1: `collectAsStateWithLifecycle()`, clean up category chip touch targets. |
| **DownloadsScreen** | `downloads` / `Watch` (`DOWNLOADS`) | Offline series/files library, queue & storage | Loading, Empty library/queue, Search empty, Multi-select, Storage sheet | P1: `collectAsStateWithLifecycle()`, tighter visual hierarchy. |
| **MoviesWatchlistScreen** | `movies/watchlist` / `Watch` (`WATCHLIST`) | Manage saved movies/TV watchlist | Loading, Empty, Filtered empty, Search | P0: ~28dp filter chips missing `Role.Tab`; P1: wire `onOpenViewingHistory`, `scrollToTopSignal`, clean dead focus state. |
| **ProfileScreen** | `profile` (Tab 4) | Identity, History, Liked, Watchlist, Collections, Settings | Guest/named, Empty history/collections, CRUD dialogs | P0: ~24dp Privacy/Terms links; P1: Oversized ~200dp Library cards pushing Collections off-screen; wire `scrollToTopSignal`. |
| **MovieDetailScreen** | `movies/detail/{p}/{id}` | Title overview, Play/Resume, Download, Episodes, Cast, Related | Loading skeleton, Error/retry, Trailer, Episodes loading/retry, Bulk download | P0: Contrast on `onAccentPrimary`; P1: **Move Seasons & Episodes ABOVE Cast & More Like This** for TV Series; fix `.navigationBarsPadding()` clipping. |
| **MoviePlayerScreen** | `PlayerActivity` | Fullscreen/PiP video playback, gestures, skip, subtitles | Buffering, Error/retry, PiP, Locked, Skip, Up-next | P0: 3 sub-48dp (`40.dp`) player controls. |
| **CollectionDetailScreen** | `collection/{id}/{name}` | Browse/filter links & titles in a collection | Loading, Empty, Filtered empty | P0: Hardcoded `Color.White` on `accentPrimary`, 32dp filter chips, missing `Role.Button`. |
| **NotificationHistoryScreen** | `notification_history` | Review/open reminders & digests | Loading, Empty, Populated | P0: Missing bottom nav inset, `24.dp` icon button; P2: `8.dp` card radius → `16.dp`, add `Weekly Recap` quick entry. |
| **WeeklyRecapScreen** | `weekly_recap` | 7-day activity insights & shareable card | Loading, Quiet week, Populated, Sharing | P0: Missing bottom nav inset, missing TalkBack `contentDescription` on 7-day Canvas chart; P2: replace M3 `FilterChip` with `LaterboxFilterChip`, standardize card radius. |
| **LikedTitlesScreen** | `movies/liked` | Browse & manage liked titles | Empty, Populated | P1: `.navigationBarsPadding()` clips scroll; `GridCells.Fixed(3)` cramps 360dp phones → adaptive grid. |
| **DownloadedSeriesDetailScreen** | `downloads/series/{key}` | Play/manage downloaded TV episodes | Season groups, Delete dialogs | P1: Fix triple bottom padding. |
| **MoviesViewingHistoryScreen** | `movies/viewing_history` | Hierarchical watch history & hidden titles | Loading, Empty/tab, Drill-down, Clear dialogs | P2: Replace raw M3 `AlertDialog` with `LaterboxConfirmDialog`, edge-to-edge bottom padding. |
| **MoviesCatalogueScreen** | `movies/catalogue?...` | Full multi-facet catalogue search & filter | Loading, Search history, Error/retry, Pagination | P2: `collectAsStateWithLifecycle()`. |
| **SettingsScreen** | `settings` | Theme quick switcher, 9 categories, About, Insights | Populated | P0: Starter Guide broken by NavGraph brace bug; P1: Duplicate Sparkles icon on Weekly Recap & Reminders/AI. |
| **CaptureShortcutsSettingsScreen** | `settings/capture_shortcuts` | Accessibility shortcut, clipboard, quick tile | Enabled/disabled, Onboarding, Excluded apps | P1: Re-check system accessibility state on `LifecycleResumeEffect`. |
| **MoviesSettingsScreen** | `settings/movies_tv` | History, player gestures, autoplay, quality, subtitles | Populated, Subtitle styler | P0: Viewing History row `<48dp` min height. |
| **AppearanceProfile / RemindersAi / ReadingBehavior / MediaDownloads / DataStorage** | `settings/*` | Grouped preferences | Populated | P2: Respect `LocalLaterboxBottomChromePadding` for mini-player clearance; clean unused params. |
| **ChatScreen** | `chat?...` | Full-screen AI Assistant | Disclosure, Empty, Streaming, Error, Voice, Confirm | P0: `16.dp` clickable chip near L1175. (Dock entry point left unchanged per user direction.) |
| **MediaPlayerScreen** | Overlay | Local audio/video viewer | Playing, Error | P2: Add `navigationBarsPadding()` on bottom controls. |
| **DeveloperToolsScreen** | `settings/developer_tools` (internal) | Staging/prod switch, diagnostics | Probing, Lock confirm | P2: `collectAsStateWithLifecycle()`. |
| **CollectionsScreen / ArchiveScreen / AboutPrivacy / AppStorage** | Retired/redirected | Redirected to Profile / Inbox / Settings / DataStorage | Preserved for tests/embedded sections | No regression; fix `CacheCategoryColor` token in `AppStorageSettingsScreen`. |
| **OnboardingSheet** | Global overlay | 1-step welcome & Starter Guide | First-run, Starter Guide revisit | **P0 CRITICAL**: Unreachable due to `LaterboxNavGraph.kt:3282` brace bug! |
| **SavedItemDetailSheet** | Global modal | Link details + inline Article Reader pager | Loading, Populated, Media ready, Error | P0: Two `24.dp` clickable controls (`L767`, `L845`). |
| **ArticleReaderSheet** | Embedded / modal | Distraction-free Newsreader article view | Loading, Loaded, Error/retry | P0: `Web ↗` button `<48dp`; P1: Remove `1.3f` fontScale cap so `1.5f` works. |
| **SaveLinkBottomSheet** | Global modal | Quick link capture, collection & reminder | Idle, Validating, Saving | Healthy; preserves `imePadding()`. |
