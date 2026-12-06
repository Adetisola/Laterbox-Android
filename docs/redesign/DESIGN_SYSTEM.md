# Laterbox Android — Design System Specification

## 1. Visual Identity & Theme Philosophy

Laterbox is a **warm, editorial, dark-friendly personal library and cinema product**. Light and Dark modes are designed independently—never inverted mechanically—and preserve clear surface separation without blurry glassmorphism or heavy drop shadows that tax the **Samsung Galaxy A02s (API 31, armv7a)** GPU.

### 1.1 Color Roles & Surface Hierarchy

| Token | Light Mode (*Warm Ivory*) | Dark Mode (*Carbon Charcoal*) | Role |
|---|---|---|---|
| `backgroundPrimary` | `#F8F7F3` | `#141414` | Root screen canvas |
| `surfacePrimary` | `#FDFCF9` | `#1C1C1B` | Primary cards, docked nav bar, sheets |
| `surfaceSecondary` | `#F1EFEA` | `#242422` | Chips, search fields, icon-button backdrops, grouped list sections |
| `surfaceElevated` | `#FFFFFF` | `#2B2B28` | Dialogs, menus, active segmented pill, popovers |
| `textPrimary` | `#191919` | `#EDEDEA` | Primary titles, body headlines |
| `textSecondary` | `#66645E` | `#A5A39D` | Subtitles, secondary labels, inactive nav items |
| `textTertiary` | `#7A7770` *(tuned for legibility)* | `#7D7B75` | Captions, dividers/metadata hints |
| `borderSubtle` | `#E6E4DD` | `#2C2C29` | Hairline `1.dp` structural dividers & card strokes |
| `borderFocused` | `#191919` | `#EDEDEA` | Active input/focus outline |
| `accentPrimary` | `#C85A32` *(Terracotta)* | `#E07048` *(Terracotta)* | Primary CTA, active nav indicator, active toggle/progress |
| `onAccentPrimary` | `#FFFFFF` | `#141414` *(high-contrast on `#E07048` or white on deep terracotta button `#C85A32`)* | Text/icons on primary accent buttons (verified `>= 4.5:1` contrast) |
| `accentContainer` | `#F9EBE5` | `#332019` | Soft selected backgrounds, active nav pill container |
| `statusDanger` | `#B8322A` | `#E55A50` | Destructive actions, failed states (paired with icon/text, never color alone) |
| `statusSuccess` | `#2E7D32` | `#4CAF50` | Completed downloads, verified sync/saved states |
| `statusWarning` | `#8F5200` | `#F59E0B` | Permission needed, offline notice, pending recovery |

---

## 2. Typography Roles (`Newsreader` · `Inter` · `JetBrains Mono`)

Never scatter all three typefaces on a single dense row. Each family has one strict job:

| Family | Tokens | Used For |
|---|---|---|
| **Newsreader** | `editorialDisplay` (28/34sp), `editorialTitle` (22/28sp), `wordmark` (20/24sp), `sheetTitle` (20/26sp) | Screen titles, `Home` greeting, editorial article/reader headlines, welcome hero, empty-state display headings |
| **Inter** | `detailTitle` (20/26sp), `titleLarge` (18/24sp), `cardTitle` (16/22sp), `bodyPrimary` (15/22sp), `bodySecondary` (13/18sp), `uiLabel` (14/20sp), `buttonLabel` (14sp SemiBold), `fieldLabel` (12/16sp) | Navigation labels, buttons, Inbox titles, synopsis, settings rows, Assistant messages, form fields |
| **JetBrains Mono** | `metadataMono` (11/16sp), `caption` (10/14sp), `badgeText` (10/12sp) | Domains, word count / read time, video durations, episode numbers (`S1 · E2`), timestamps, version tags |

---

## 3. Spacing, Radii, Elevation & Optical Alignment

### 3.1 Spacing Scale (`LaterboxSpacing`)
- Base scale: `xxs=2dp`, `xs=4dp`, `sm=8dp`, `md=12dp`, `base=16dp`, `l=20dp`, `xl=24dp`, `xxl=32dp`.
- Screen horizontal margin: `16.dp` (`16.dp` consistent vertical edge alignment between header, search field, section headers, and list dividers).
- Minimum interactive touch target: **`48.dp × 48.dp`** (`minTouchTarget = 48.dp`) on all buttons, icon buttons, chips, and clickable icons (visual icon `18.dp–22.dp`, container `>= 40–44.dp`, touch box `>= 48.dp`).
- Icon-to-label gap: `8.dp` inside buttons and rows; `6.dp` inside compact chips.

### 3.2 Corner Radii (`LaterboxShapeTokens`)
- `6.dp` (`Badge`): micro badges, unread dots, status pills
- `8.dp` (`Thumbnail`): favicons, article thumbnails, episode stills
- `12.dp` (`Button`, `Chip`, `IconButton`, `InputField`, `SegmentedTrack`): interactive controls
- `16.dp` (`Card`, `Dialog`, `MediaPoster`): editorial cards, movie posters, dialogs
- `24.dp` (`Sheet` top corners): modal bottom sheets
- **Docked Bottom Bar**: `0.dp` flat top edge with `1.dp` `borderSubtle` hairline divider (no floating pill shadow).

### 3.3 Elevation Rules
- **Flat-first with hairline separation**: Default cards and docked chrome use `0.dp` shadow elevation + `1.dp` `borderSubtle` (or tonal step `surfacePrimary` vs. `backgroundPrimary`), avoiding stacked borders-on-borders and dark-mode shadow halos.

---

## 4. Component State & Pattern Matrix

| Component | Required States | Surface Rule |
|---|---|---|
| **Docked Bottom Bar** | Selected (`accentContainer` pill + `accentPrimary` icon + SemiBold label), Unselected (`textSecondary`), Pressed ripple, Badge count (downloads) | Full-width docked at bottom; flush with `MiniPlayerBar` above it when playing. |
| **Segmented Control** | `2–3` segments max (`Discover \| Downloads \| Watchlist`; `Unread \| All \| Archive`; `Grid \| List`), equal touch height `>= 44dp` (48dp touch area), `surfaceSecondary` track, `surfaceElevated` active thumb | Horizontal, non-scrolling for 2–3 tabs; handles `1.3x–1.5x` font scaling via `maxLines = 1` + `minWidth` / responsive wrap. |
| **Editorial Inbox Row** | Unread (accent dot + primary weight), Read (muted weight), Selected (accent border + checkmark), Swiped/Long-pressed, Pending metadata | Clean list row with `1.dp` divider or flat `surfacePrimary` container; source favicon + title + mono metadata (`domain · age · read time`); no nested multi-border boxes. |
| **Action Buttons** | Default, Pressed, Disabled (`0.42f` alpha), Loading (`18dp` spinner), Destructive (`statusDanger`) | One primary CTA per screen/sheet (`LaterboxPrimaryButton`); secondary actions use `LaterboxSecondaryButton` or `OutlinedButton`. |
| **Empty / Error / Offline States** | First-use empty, Filtered/Search empty, Offline unavailable, Permission denied, Server/playback failure | Always state **cause + what still works + 1-tap recovery action** (never a blank screen or generic retry-only dead end). |

---

## 5. Accessibility & Galaxy A02s Performance Guardrails

- **Accessibility (enforced in every milestone)**:
  - All icon-only controls have descriptive `contentDescription` and `Role.Button`/`Role.Tab`/`Role.Switch` semantics.
  - Font scaling (`1.0f`–`1.5f`) tested on key layouts so buttons and segmented tabs never clip labels.
  - Status is never communicated by color alone (pair unread dot/status chip with text/weight/icon).
  - Respect `rememberReducedMotion()` across all animated visibility, tab indicators, and transitions.
- **Performance (Samsung Galaxy A02s, Android 12 / API 31, `armeabi-v7a`)**:
  - **Zero** `RenderEffect` / real-time Gaussian blur modifiers in UI chrome.
  - **Zero** `alpha` layer overdraw stacks or nested `Surface` shadows inside scrolling `LazyColumn`/`LazyRow`.
  - All `LazyColumn` / `LazyRow` / `LazyVerticalGrid` items supply stable `key` and `contentType`.
  - Coil image requests specify explicit display sizes / `Size` or aspect-ratio bounds (`poster`, `hero`, `favicon`) to prevent oversized bitmap decoding in 32-bit heap.
