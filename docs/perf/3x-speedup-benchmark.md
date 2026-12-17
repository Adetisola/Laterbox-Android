# Laterbox Android 3x Speedup — Benchmark Tracking Report

Branch: `perf/3x-speedup`  
Baseline commit: `b5b84b2`

## Deterministic End-to-End Subsystem Suite (`LaterboxEndToEndPerformanceBenchmarkTest`)

| Subsystem | Baseline (ms) | Phase 1 (Startup) | Phase 2 (DB/Cache) | Phase 3 (Net/Images) | Phase 4 (Compose/UI) | Target Speedup |
|---|---:|---:|---:|---:|---:|---:|
| `startupDataStore` (3 startup writes + splash read) | 3.48 ms | **0.55 ms (6.33x)** | 0.72 ms | 0.86 ms | — | >= 3x |
| `watchCompletion` (180 cached details + 40 history rows) | 28.87 ms | 24.53 ms | **4.44 ms (6.50x)** | 7.03 ms | — | >= 3x |
| `mediaResolver` (400 canonicals, 5x25-item batches) | 27.64 ms | 21.91 ms | **0.35 ms (78.97x)** | 0.48 ms | — | >= 3x |
| `userUnderstanding` (60 facets + 40 feedback reconcile + maintenance) | 76.13 ms | 54.73 ms | **6.91 ms (11.02x)** | 10.91 ms | — | >= 3x |
| `downloadQueue` (prefix query + 5x150 `toDomain()` header parses) | 3.25 ms | 2.56 ms | **2.21 ms (1.47x)** | 3.91 ms | — | >= 3x |
| `authBurst8x` (8 concurrent backend auth callers) | 227.30 ms | 227.01 ms | 227.13 ms | **25.66 ms (8.86x)** | — | >= 3x |
| `watchHomeLoad` (Watch Home end-to-end load pipeline, 80ms RTT) | 188.57 ms | 183.34 ms | 173.61 ms | **93.76 ms (2.01x)** | — | >= 2x |
| **TOTAL (All 7 E2E Subsystems)** | **555.24 ms** | **514.64 ms** | **415.37 ms (1.34x)** | **142.60 ms (3.89x)** | — | **>= 3.0x** |

## Hot-Path Algorithm Suite (`LaterboxPerformanceBenchmarkSuiteTest`)

| Benchmark | Baseline (ms) | Final (ms) |
|---|---:|---:|
| `analyze300` | 2.05 ms | — |
| `coldAnalyzer300` | 19.79 ms | — |
| `similarity2500` | 7.89 ms | — |
| `rankerMmr250` | 5.98 ms | — |
| `dedupe400` | 5.72 ms | — |
| `grouper220` | 0.55 ms | — |
| `jsonCodec180` | 2.74 ms | — |
| **TOTAL** | **44.73 ms** | — |

## Compose Compiler Stability Metrics (`app_publicDebug-module.json`)

| Metric | Baseline | Final |
|---|---:|---:|
| `skippableComposables` / `restartableComposables` | 1,129 / 2,403 (46.98%) | — |
| `knownUnstableArguments` | 537 | — |
| `inferredUnstableClasses` | 214 | — |
