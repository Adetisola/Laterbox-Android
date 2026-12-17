# Laterbox Round 2 — Cross-Repo UX Research & Implementation Specification

- **Date**: 2026-12-17
- **Scope**: `Laterbox-Android` (`main`), `Laterbox-API` (`main`), and `Laterbox-Website` (`control-centre`).
- **Research Method**: Active persistent-Chrome (Playwright MCP) reading of authoritative UX articles and official engineering documentation across three domains (Settings IA, Video Player HUD & Microinteractions, and Control-Plane Dashboards).

---

## 1. Authoritative Articles & Documentation Read (Persistent Chrome)

| Domain | Source Title & URL | Date Accessed | Key Principles Applied to Laterbox |
|---|---|---|---|
| **Settings UX** | Nielsen Norman Group — *Progressive Disclosure* (`https://www.nngroup.com/articles/progressive-disclosure/`) | 2026-12-17 | Strict 2-level hierarchy: Level 1 grouped hub (3–4 bounded mental-model sections), Level 2 focused sub-screens; keep frequent controls (Theme) immediately accessible without duplicating them in sub-screens. |
| **Settings UX** | Android Developers — *Settings* (`https://developer.android.com/develop/ui/views/components/settings`) & Material Design 3 — *Lists Guidelines* (`https://m3.material.io/components/lists/guidelines`) | 2026-12-17 | Group related rows under clear section headers instead of one flat 9-row list; remove redundant controls (`Appearance` duplicate theme switcher); keep root screen scannable. |
| **Video Player HUD** | Eleken — *Video Player UI: Best Examples, Patterns & UX Tips (2026)* (`https://www.eleken.co/blog-posts/video-player-ui`) | 2026-12-17 | Content-first transparent HUD controls over a bottom gradient scrim (no heavy opaque button pills); 48dp touch ergonomics; non-intrusive secondary quick actions. |
| **Microinteractions** | Nielsen Norman Group — *Microinteractions in User Experience* (`https://www.nngroup.com/articles/microinteractions/`) | 2026-12-17 | Instant state feedback via **outlined → filled** icon transitions + accent tint + subtle toast confirmation; effortless undo by tapping the active icon again. |
| **Control Plane UX** | Pencil & Paper — *Dashboard Design UX Patterns* (`https://www.pencilandpaper.io/articles/ux-pattern-analysis-data-dashboards`) | 2026-12-17 | Separate operational triage (kill switch + live health) from deep configuration (catalog sync, pipeline policies, model routing) via tabbed progressive disclosure. |
| **Control Plane UX** | Nielsen Norman Group — *Dashboards: Preattentive Processing* (`https://www.nngroup.com/articles/dashboards-preattentive/`) | 2026-12-17 | Preattentive visual cues (e.g., subtle dirty-state dot indicators on modified sidebar sections in Control Centre) let operators spot pending draft changes in <5 seconds without opening modals. |

---

## 2. Cross-Repo Architecture & Implementation Plan

### A. `Laterbox-API` — Episode-Scoped & Timestamped EI v3 Reaction Signals
- **`ei/v3_models.py`**:
  - Extend `EiV3Event` with optional `seasonNumber: Optional[int] = Field(default=None, ge=0, le=200)` and `episodeNumber: Optional[int] = Field(default=None, ge=0, le=5000)` (already has `positionMs`, `durationMs`, `actualWatchDurationMs`, and `metadata`).
  - Extend `FeedbackEventV3` with optional `seasonNumber`, `episodeNumber`, `positionMs`, and `durationMs` so both `/ei/v3/ingest` and `/ei/v3/feedback` accept episode-level + timestamp context with full backward compatibility.
- **`ei/v3_understanding.py`**:
  - Normalize episode-suffixed `targetKey` (e.g., `moviebox:123:s2:e6` → base `moviebox:123`) when joining `resolved_catalog` so episode likes/dislikes seamlessly enrich series genres, themes, creators, and negative preferences without catalog misses.
  - Record episode/timestamp reaction context cleanly in deterministic understanding updates.
- **Verification**: Add focused pytest unit tests in `tests/test_ei_v3_episode_reactions.py` and run via `uv`.

### B. `Laterbox-Android` — Player Transparent HUD, Episode+Timestamp Reactions & Settings Simplification
1. **Filled Reaction Icons (`res/drawable/` & `LaterboxIcons.kt`)**:
   - Add `ic_huge_thumbs_up_filled.xml` and `ic_huge_thumbs_down_filled.xml` vector drawables + `LaterboxIcons.ThumbsUpFilled` / `LaterboxIcons.ThumbsDownFilled`.
2. **Migration-Free Episode-Scoped Local Storage + EI v3 Ingestion**:
   - Store episode reactions in `title_feedback` using collision-free episode keys (`mediaKey = "${baseMediaKey}:s${season}:e${episode}"`, `compositeId = "${item.compositeId}:s${season}:e${episode}"`, `canonicalId = null`) and add exact-key `observeTitleFeedbackByMediaKey` / `deleteTitleFeedbackByMediaKey` in `IntelligenceDao.kt` so episode likes/dislikes **never collide** with series-level likes/dislikes and require **zero Room schema migration**!
   - Log `TITLE_LIKE` / `TITLE_DISLIKE` signals via `IntelligenceSignalLogger.logTitleFeedback(...)` with `seasonNumber`, `episodeNumber`, `positionMs`, `durationMs` in `metadataJson`, and serialize `seasonNumber`, `episodeNumber`, `positionMs`, `durationMs` in `EiV3EventPayload.fromEntity(...)` (`LaterboxEiModels.kt`) keeping `targetKey` as the series/movie `stableMediaKey` so cloud EI v3 joins the catalog cleanly!
3. **Transparent HUD Quick Actions in `MoviePlayerScreen.kt` + `MoviePlayerViewModel.kt` + `PlayerActivity.kt`**:
   - Unified transparent HUD bottom-left cluster (no opaque background pills, crisp white/accent icons over the existing bottom gradient scrim, `48.dp` touch targets):
     - **Ambient** (transparent HUD icon; accented when enabled)
     - **Thumbs Up** (outlined when inactive → **filled** terracotta when liked; toggles off on re-tap; records episode/movie + current `exoPlayer.currentPosition` & `duration`)
     - **Thumbs Down** (outlined when inactive → **filled** danger/accent when disliked; toggles off Like; records episode/movie + current playback timestamp)
     - **Share** (transparent HUD icon; pauses briefly if playing and opens native Android share sheet via `LaterboxShareHelper.shareMovieDetails(...)` with canonical `laterbox.xyz` URL)
   - Hidden cleanly for generic local videos (`isGenericLocalVideo || summary == null`).
4. **Settings Screen Simplification (`SettingsScreen.kt` & `AppearanceProfileSettingsScreen.kt`)**:
   - Organize `SettingsScreen` into **3 clear, scannable sections** with `SettingsSectionHeader`:
     - **Experience**: `Appearance` (with concise summary), `Reading & Behaviour`, `Movies & TV`, `Media & Downloads`
     - **Intelligence & Insights**: `Your Week in Laterbox`, `Reminders & AI`, `Capture & Shortcuts`
     - **Data & About**: `Data & Storage`, `Starter Guide`
   - Remove the duplicate `Theme` selector from `AppearanceProfileSettingsScreen.kt` (keeping Theme at the top of `SettingsScreen` as the single source of truth, and letting `Appearance` focus cleanly on Reader Font Size & typography preview!).
   - Keep `AboutLaterboxSection` & `insights_metrics_row` intact so existing Settings tests (`SettingsCollectionsAndReminderUiTest`, `PrivacyNoticeAndSettingsRestructureTest`) remain 100% green while making the hierarchy dramatically calmer and easier to scan!

### C. `Laterbox-Website` (`control-centre` branch) — Control Centre UX Refinements
- Consult `node_modules/next/dist/docs/` per `AGENTS.md` before editing.
- **`ExperienceIntelligenceSection.tsx`**: Replace the 7-card 1,177-line vertical wall with a clean **3-tab operational switcher** (`Health & Kill Switch` | `Catalog & Pipeline` | `Models & Routing`) while preserving all state, validation, draft/publish wiring, and live metrics!
- **`ControlCentreShell.tsx`**: Add preattentive unsaved-draft dot indicators on sidebar navigation items whose sections have pending edits, so operators see at a glance which sections are dirty before opening the Publish Diff modal.
- **Verification**: Run `npm test` and `npm run build` in `/home/ubuntu/Laterbox-Website`.
