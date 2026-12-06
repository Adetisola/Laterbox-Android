# Laterbox Android — Information Architecture & Experience Loop

## 1. The Laterbox Experience Loop

Laterbox connects **reading/saving**, **organizing**, **remembering**, **watching**, and **intelligence** into one natural loop:

```
  Discover ──▶ Capture ──▶ Organize ──▶ Remember ──▶ Enjoy ──▶ Learn
     ▲                                                           │
     └───────────────────── (respectful, calm) ──────────────────┘
```

- **Discover**: `Home` & `Watch` surface personalized recommendations, New Episodes, and Surprise Me when real signals exist (or curated trending on cold start).
- **Capture**: Instant **Save (`+`)** across `Home`, `Inbox`, `Collections`, Share Sheet, Quick Settings Tile, and Process Text—without a floating composer blocking content.
- **Organize**: Assign to Collections via streamlined pickers (existing + recent collections first) or explore `Collections` in Grid/List view.
- **Remember**: Live-preview Reminder composer linked directly to saved articles, movies, series, and collections + Smart Reminders.
- **Enjoy**: Distraction-free Article Reader, YouTube Transcripts, Offline Downloads, and Landscape/PiP/Mini-Player video playback.
- **Learn**: On-device + hybrid User Understanding refines future `Home`, `Watch`, `Inbox` resurfacing, and contextual `Assistant` help—never via guilt or fake streaks.

---

## 2. Top-Level Navigation Architecture

### 2.1 Docked 4-Tab Phone Shell (No Phone Drawer)
- **Bottom Navigation Bar (Docked, `64.dp` + system nav inset)**:
  1. **`Home`** *(Start Destination)* — Calm Resume-First personal hub.
  2. **`Inbox`** — Editorial queue with `Unread | All | Archive` filter segment.
  3. **`Watch`** — Entertainment hub with `Discover | Downloads | Watchlist` segmented tabs (+ visible `Viewing History` entry in `Watchlist`).
  4. **`Collections`** — Personal library with Grid/List toggle, item previews, counts, and clear separation between **Quick Save (`+`)** and **New Collection**.
- **Tablet / Wide Layout (`isWideTablet`)**: Retains a compact persistent side navigation rail mapped to the exact same 4 destinations + top utilities (`Assistant`, `Notifications`, `Settings`) so tablet users retain parity without drawer duplication.
- **Phone Drawer Retired**: `ModalNavigationDrawer` is removed on phones. Every prior drawer action has an explicit home:
  - `New chat` / recent conversations → Top-bar **Assistant** sparkle icon + conversation drawer/sheet inside `ChatScreen`.
  - `Notifications` / `Weekly Recap` → Top-bar **Bell** icon.
  - `Settings` → Top-bar **Profile/Settings** avatar/gear button.
  - `Archive` → `Inbox` segmented filter (`Unread | All | Archive`).
  - `Downloads` → `Watch` segmented tab (`Downloads`).
  - `Watch Search`, `Watch History`, `Watchlist`, `Popular Movies`, `Popular Series`, `Recently Added`, `Top Rated` → `Watch` search bar, quick category chips, `Watchlist` tab (with visible `Viewing History` row), and `MoviesCatalogue` route.

### 2.2 Persistent Top-Bar Contract
Across `Home`, `Inbox`, `Watch`, and `Collections`, the unified header presents:
- **Left**: Newsreader destination title (or compact greeting on `Home`).
- **Right (uniform `48.dp` hit-target icon buttons)**:
  - **Quick Save (`+`)** on `Home`, `Inbox`, and `Collections` (distinct from **New Collection** on `Collections`).
  - **Assistant (`Sparkles`)** — persistent across all 4 primary tabs.
  - **Notifications (`Bell` with unread badge)** — opens `NotificationHistory` (with `Weekly Recap` link).
  - **Settings / Profile** — opens `Settings`.

---

## 3. Single Bottom-Inset & Media Chrome Ownership Contract

To eliminate double padding, clipping on 3-button vs. gesture navigation, and overlap with the IME keyboard or mini-player:

1. **Sole Inset Owner**: `LaterboxNavGraph`'s root shell owns `WindowInsets.navigationBars` (bottom) and `WindowInsets.ime` for all bottom chrome (`LaterboxBottomBar`, `MiniPlayerBar`, `RemoteFloatingNoticeDeck`, `LaterboxToastHost`).
2. **Child Screen Contract**: Top-level tab screens (`Home`, `Inbox`, `Watch`, `Collections`) **must not** call `.navigationBarsPadding()` at their scroll-container bottom. Instead, they read `LocalLaterboxBottomChromePadding.current` (computed dynamically from the single measured bottom chrome stack) and apply it as `LazyColumn`/`LazyVerticalGrid` `contentPadding(bottom = ...)`.
3. **Full-Screen Modals & Sheets**: `SaveLinkBottomSheet`, `SavedItemDetailSheet`, `ArticleReaderSheet`, `CustomReminderPickerDialog`, and `ChatScreen` composer handle `WindowInsets.navigationBars.union(WindowInsets.ime)` inside their own root when the shell bottom bar is hidden.
4. **Immersive Playback & PiP**: `MoviePlayerScreen` / `PlayerActivity` and `MediaPlayerScreen` hide the shell bottom bar and mini-player completely, apply `displayCutout` / safe padding only to overlay controls, and restore the mini-player cleanly upon exiting to `MainActivity` or leaving PiP.

---

## 4. Deep-Link, Intent & Legacy Route Preservation Map

Every external and internal entry point continues to work identically after retiring the phone drawer and moving tabs:

| Incoming Route / Intent | New Behavior |
|---|---|
| `LaterboxDeepLinks` (`https://laterbox.xyz/movie/{id}`, `/series/{id}`, legacy provider routes) | Navigates directly to `MovieDetail` with clean Back stack to `Home` / `Watch`. |
| `ShareReceiverActivity` (`ACTION_SEND`), `ProcessTextActivity` (`ACTION_PROCESS_TEXT`), `QuickSaveActivity` / `QuickSaveTileService` | Opens streamlined translucent Quick Save sheet; saved items appear immediately in `Inbox` (`Unread`/`All`) and `Home` Recent Inbox. |
| `NotificationOpenActivity` (`EXTRA_OPEN_LINK_ID`, `EXTRA_OPEN_DESTINATION`, `EXTRA_CHAT_INITIAL_PROMPT`) | Opens `SavedItemDetailSheet`, `MovieDetail`, `NotificationHistory`, `WeeklyRecap`, or `ChatScreen` directly. |
| Legacy `"downloads"` route | Routes into `Watch` with `Downloads` segmented tab pre-selected (`watch?tab=downloads` or mapped route). |
| Legacy `"archive"` route | Routes into `Inbox` with `Archive` filter pre-selected (`inbox?filter=archive` or mapped route). |
| Legacy `"movies"` route | Routes into `Watch` with `Discover` segmented tab pre-selected. |
| `"movies/watchlist"`, `"movies/viewing_history"`, `"movies/catalogue?..."` | Preserved intact and reachable directly from `Watch` UI (no drawer needed). |

---

## 5. Contextual Assistant Handoff Contract (`AssistantContextPayload`)

- **Payload Variants** (strictly scoped to the current entity—never includes unrelated user data):
  - `SavedItem(linkId, title, domain, excerpt)` — from `SavedItemDetailSheet`
  - `Article(linkId, title, readingProgress, selectedExcerpt)` — from `ArticleReaderSheet`
  - `Media(providerId, titleId, title, mediaKind, season, episode)` — from `MovieDetailScreen`
  - `Collection(collectionId, name, itemCount, sampleTitles)` — from `CollectionDetailScreen`
- **Transparency & Navigation**: `ChatScreen` renders a removable context chip showing the attached item/title above the composer, and pressing Back returns cleanly to the exact originating sheet/screen state.

---

## 6. Critical End-to-End Journey Maps

1. **Discover → Capture → Organize → Enjoy**:
   - External Share / `+` Quick Save → `SaveLinkBottomSheet` (surfaces recently used collections first + 1-tap Reminder option) → Saved to `Inbox` (`Unread`) & `Home` Recent Inbox → Tap to read in `ArticleReaderSheet` or watch trailer/title in `MovieDetailScreen` → Mark read / Archive (with Undo) or add to Collection.
2. **Discover → Watch → Mini-Player / PiP → Resume**:
   - `Home` (`Continue Watching` / `Picked for You`) or `Watch → Discover` → `MovieDetailScreen` (1 primary `Watch` CTA + `Download` / `Watchlist` / `Remind` / `Ask Assistant`) → `MoviePlayerScreen` → System PiP or Back to docked `MiniPlayerBar` flush above the 4-tab bar → Resume seamlessly from `Home` `Continue Watching`.
3. **Remember**:
   - From `SavedItemDetailSheet`, `MovieDetailScreen`, or `CollectionDetailScreen` → Tap **Remind** → Pinnit-style live notification preview sheet (Title + optional Note + Schedule date/time + Repeat) → Alarm scheduled via `ReminderReceiver` → Notification tap routes directly to item/movie via `NotificationOpenActivity`.
