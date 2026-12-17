# Round 3 — Proactive Cross-Repo UX, AI Explainability & Engineering Overhaul

**Date:** 2026-12-17  
**Scope:** Local uncommitted improvements across `Laterbox-Android` (`main`), `Laterbox-API` (`main`), and `Laterbox-Website` (`control-centre`).

---

## 1. Research Foundation (Primary UX & AI Sources)

This round goes beyond user-requested items by grounding proactive fixes in four authoritative primary sources audited in full via Chrome/Playwright:

1. **Nielsen Norman Group — *3 Guidelines for Search Engine "No Results" Pages*** (`nngroup.com/articles/search-no-results-serp/`)
   - Clearly explain what happened without dead-ending the user.
   - Always provide **actionable recovery paths** (1-tap popular category/discovery shortcuts, query refinement, or filter reset) directly inside the empty state.
   - Normalize noisy input (leading/trailing whitespace, smart quotes, repeated spaces) before returning empty states or hitting upstream search.
2. **Nielsen Norman Group — *Designing Empty States in Complex Applications: 3 Guidelines*** (`nngroup.com/articles/empty-state-interface-design/`)
   - Differentiate **first-use / completely empty** states from **filtered-empty** states.
   - Hide redundant chrome/counters (`"0 saved"`, storage summaries) when a surface is completely empty so the primary CTA owns visual hierarchy.
   - Provide a 1-tap **"Reset filters"** CTA whenever a filter combination yields 0 items.
3. **Google PAIR — *People + AI Guidebook: Explainability + Trust*** (`pair.withgoogle.com/chapter/explainability-trust/`)
   - Surface concise, **human-language explanations** ("why am I seeing this?") right at the point of recommendation rather than hiding them or leaking raw system keys (`genre:Sci-Fi`, `original_language:Korean`, `industry:K_DRAMA`).
   - Keep explanations scannable (1 short line) and aligned with actual user signals (including episode-level likes/dislikes and watch progress).
4. **Enterprise Operator Dashboards & Command Palettes** (Linear, Vercel, Stripe operational console patterns)
   - **5-second operational triage rule:** Put live operational status, revision, and health metrics **above the fold**, ahead of decorative/geographic visualizations.
   - **Global `Cmd+K` / `Ctrl+K` Quick-Jump Command Palette:** Let operators jump between 15+ configuration sections or trigger primary draft actions (`Review & Publish`, `Discard draft`) from the keyboard without scrolling the sidebar, while surfacing per-section dirty/error indicators inline.

---

## 2. Proactive Cross-Repo Backlog

### A. `Laterbox-API` (`/home/ubuntu/Laterbox-API`)
1. **Humanize EI v3 Recommendation Copy (`ei/v3_composer.py`)**
   - Strip raw internal dimension prefixes (`genre:`, `original_language:`, `industry:`, `theme:`, `mood:`, `era:`, etc.) and convert snake_case/UPPER_SNAKE tokens (e.g. `K_DRAMA` → `K-Drama`) before interpolating `eiHeroPicks` `hero_reason`.
   - Populate concise, non-empty `reasoning` strings on non-personalized fallback rails (`_build_non_personalized_composition`).
   - Enrich `RECENT_EVENTS` sent to the Gemini composer prompt with `season`, `episode`, and `watchProgressPct` when present so episode reactions inform curation.
2. **In-Memory Reaction Telemetry in Admin Overview (`ei/v3_repository.py`, `ei/routes.py`)**
   - Aggregate `reactionCounts` (`titleLikes`, `titleDislikes`, `episodeLikes`, `episodeDislikes`, `total`) from already-in-memory `_events_by_scope` under `repo_v3._lock` — **zero extra Firestore reads**.
3. **Search Query Normalization & Whitespace Short-Circuit (`api.py`)**
   - Collapse repeated whitespace and normalize curly/smart quotes before calling upstream search or suggestions; cleanly return an empty result payload for whitespace-only queries instead of hitting upstream.
4. **Accurate, Human-Friendly Inbox Resolver Responses (`inbox_resolver.py`)**
   - Fix Instagram upstream 5xx returning mislabeled `detail="no_media"` → `detail="upstream_error"`.
   - Fix Spotify non-track URLs (albums/playlists) returning `"spotify_api_unavailable"` → `"unsupported_spotify_url"`.
   - Include a concise, human-friendly `message` field on `_unsupported(...)` responses while preserving the existing `reason` code for backward compatibility.

### B. `Laterbox-Website` — Control Centre (`/home/ubuntu/Laterbox-Website`, branch `control-centre`)
1. **Global `Cmd+K` / `Ctrl+K` Quick-Jump Command Palette (`ControlCentreShell.tsx`)**
   - Gated on `Boolean(principal)` (signed-in operators only).
   - Opens via `Cmd+K` / `Ctrl+K` keyboard shortcut or a subtle `⌘K` trigger button in the top header.
   - Filters all `ALL_NAV_ITEMS` (title, group, description) plus contextual quick actions (`Review & Publish` and `Discard draft` when `dirty`), displays dirty/error indicators per section, and supports `ArrowUp` / `ArrowDown` / `Enter` / `Escape`.
2. **5-Second Operational Triage Layout (`OverviewSection.tsx`)**
   - Promote the **Operational Status** summary (headline, status badge, active revision, and interactive metric cards) **above** `NigeriaActivityMap` so operators see system health immediately on load.

### C. `Laterbox-Android` (`/home/ubuntu/Laterbox-Android`)
1. **Home (`HomeScreen.kt`)**
   - Render the already-computed `greetingSubtitle` cleanly beneath `greetingTitle` in `titleContent` (single-line ellipsis, `textSecondary`) so contextual daily status is visible.
   - Promote **Overdue Reminders** above `Watchlist` when `upcomingReminders.any { it.isOverdue }` so urgent reminders are never buried below 3 sections.
2. **Watch / Discover (`MoviesScreen.kt`)**
   - Keep rail headers clean and title-only (`subtitle = null`, zero visual clutter), tighten vague default rail titles to short self-explanatory copy (`"Discover Something New"`, `"Trending For Your Taste"`), and honor `slot.customTitle` for personalized rails (`new_episodes`, `picked_for_you`, `recommended_discoveries`, `popular_in_your_interests`).
   - Upgrade `FilterChipPill` height from `38.dp` → `44.dp` (`>=48dp` touch target compliance).
3. **Search & Catalogue (`MoviesCatalogueScreen.kt`)**
   - Upgrade search bar container (`44.dp` → `48.dp`), clear `IconButton` (`40.dp` → `48.dp`), `QuickFilterStripPill` & `ActiveDismissibleChip` (`36.dp` → `44.dp`), and `CatalogueFilterSection` chips (`38.dp` → `44.dp`).
   - Add 1-tap popular discovery shortcut pills (`Movies`, `TV Series`, `Anime`, `Top Rated`) inside the zero-result empty state per NN/g guidelines.
4. **Inbox (`InboxScreen.kt` & `LaterboxControls.kt`)**
   - Fix `topChromeHeightDp` initial fallback (`176.dp` → `112.dp` when search is collapsed) to eliminate initial vertical jump, and remove dead `headerHeightPx` tracking.
   - Upgrade `LaterboxFilterChip` (`34.dp` → `44.dp`), `Archive read` chip (`32.dp` → `44.dp`), and suggestion banner CTAs (`Save` / `Add`) to `44.dp` min height.
5. **Downloads (`DownloadsScreen.kt`)**
   - Hide the redundant `"0 saved"` + `Storage` metadata row when `isCompletelyEmpty`.
   - Add a 1-tap `"Reset filters"` action button inside `empty_filter_state`.

---

## 3. Guardrails Preserved
- No commits, pushes, tags, deploys, or APK releases.
- `versionCode` (98) and `versionName` ("1.0.98") unchanged.
- `LaterboxDockedBottomBar` inline-expanding contextual sub-icons and `AssistantDockLip` preserved untouched.
- Zero Room schema version bumps; zero extra Firestore reads.
