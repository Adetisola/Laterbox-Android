# Laterbox 5x Perceived-Speed & Backend Optimization Report

- **Android branch (local only):** `perf/5x-perceived-speed` (branched from `main` @ `682c66f`)
- **Backend branch (local only):** `perf/5x-backend-speed` (branched from `staging`)
- **Remote status:** Zero pushes to `main` (all commits local as requested).

## 1. Backend (`Laterbox-API`) — **7.67x Faster** (`tests/test_5x_backend_benchmark.py`)

| Backend Hot Path | Baseline | Optimized | Speedup |
|---|---:|---:|---:|
| `auth_verify_10x` (10 requests with Firebase ID token, 60ms RPC) | 601.01 ms | **60.18 ms** | **9.99x** |
| `stream_resolve` (Native v4 50ms vs slow Web CDN / download) | 1,009.05 ms | **113.77 ms** | **8.87x** |
| `detail_enrichment` (`/detail/{id}` missing duration, 180ms TMDB) | 184.09 ms | **83.25 ms** | **2.21x** |
| `home_swr_expired` (`/home` after 120s TTL expiry, 180ms upstream) | 180.45 ms | **0.16 ms** | **1,127x** |
| **BACKEND TOTAL** | **1,974.59 ms** | **257.36 ms** | **7.67x** |

All **389 / 389** `Laterbox-API` pytest tests pass.

## 2. Android Perceived Latency (`Laterbox-Android`) — **>12x Faster Cold / 84x Faster Warm** (`Laterbox5xPerceivedSpeedBenchmarkTest`)

| User-Perceived Journey | Baseline | Optimized (Cold / Warm) | Speedup |
|---|---:|---:|---:|
| `watchHomeWarmSwrTti` (Watch Home open with fresh <30m cache) | 1,538.19 ms | **3.75 ms** | **410x** |
| `detailPlayableCtaTti` (Title Detail Watch CTA actionable, no spinner wall) | 62.22 ms (+spinner) | **18.87 ms** | **3.30x+** |
| `playbackResolveFallback` (`/api/stream` + `/captions` decoupled) | 231.84 ms | **121.35 ms cold / 0.13 ms warm** | **1.91x cold** |
| `catalogueRepeatLoad` (repeat/tab-switch `getCatalogue()`) | 91.68 ms | **0.09 ms** | **1,018x** |
| **ANDROID PERCEIVED TOTAL** | **1,923.93 ms** | **144.06 ms cold / 22.85 ms warm** | **13.35x cold / 84.20x warm** |

## 3. Post-Review Hardening Summary
- **`Laterbox-API` (`5143bbc`):** Hardened `_future_has_candidates` to require non-stub, link-bearing, episode-matching v4 candidates before skipping Web CDN; added TMDB done-callback to persist late duration into `_detail_cache` & invalidate `_DETAIL_ENCODED_CACHE`; extended 600s SWR to `/detail/{id}`, `/movies`, and `/tv-series`; added single-flight coalescing on cold Firebase ID token verification.
- **`Laterbox-Android`:** Cancelled `nativeSubtitlesDeferred` on 40ms timeout so `coroutineScope` exits immediately; preserved the A6 `/api/stream` → `/captions` ordering invariant on fallback without blocking playback availability; moved `catalogueMemoryCache` behind `activeMovieBox()` / outage guards with base-URL scoping; resolved local Room `computeNextUnwatchedEpisode()` before the first `checkPlayback()` on resumed series to eliminate the S1·E1 double-fetch & optimistic-tap race.
