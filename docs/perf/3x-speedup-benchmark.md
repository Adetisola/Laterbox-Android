# Laterbox Android 3x Speedup — Benchmark Tracking Report

Branch: `perf/3x-speedup`  
Baseline commit: `b5b84b2`

## Deterministic End-to-End Subsystem Suite (`LaterboxEndToEndPerformanceBenchmarkTest`)

| Subsystem | Baseline (ms) | Phase 1 (Startup) | Phase 2 (DB/Cache) | Phase 3 (Net/Images) | Final Full-Suite Verified | Final Speedup |
|---|---:|---:|---:|---:|---:|---:|
| `startupDataStore` (3 startup writes + splash read) | 3.48 ms | 0.55 ms | 0.72 ms | 0.86 ms | **0.16 ms** | **21.75x** |
| `watchCompletion` (180 cached details + 40 history rows) | 28.87 ms | 24.53 ms | 4.44 ms | 7.03 ms | **3.63 ms** | **7.95x** |
| `mediaResolver` (400 canonicals, 5x25-item batches) | 27.64 ms | 21.91 ms | 0.35 ms | 0.48 ms | **0.39 ms** | **70.87x** |
| `userUnderstanding` (60 facets + 40 feedback reconcile + maintenance) | 76.13 ms | 54.73 ms | 6.91 ms | 10.91 ms | **4.64 ms** | **16.41x** |
| `downloadQueue` (prefix query + 5x150 `toDomain()` header parses) | 3.25 ms | 2.56 ms | 2.21 ms | 3.91 ms | **1.54 ms** | **2.11x** |
| `authBurst8x` (8 concurrent backend auth callers) | 227.30 ms | 227.01 ms | 227.13 ms | 25.66 ms | **25.25 ms** | **9.00x** |
| `watchHomeLoad` (Watch Home end-to-end load pipeline, 80ms RTT) | 188.57 ms | 183.34 ms | 173.61 ms | 93.76 ms | **86.50 ms** | **2.18x** |
| **TOTAL (All 7 E2E Subsystems)** | **555.24 ms** | **514.64 ms** | **415.37 ms** | **142.60 ms** | **122.09 ms** | **4.55x** |

## Hot-Path Algorithm Suite (`LaterboxPerformanceBenchmarkSuiteTest`)

| Benchmark | Baseline (ms) | Final (ms) | Speedup |
|---|---:|---:|---:|
| `analyze300` | 2.05 ms | 1.10 ms | 1.86x |
| `coldAnalyzer300` | 19.79 ms | 9.92 ms | 1.99x |
| `similarity2500` | 7.89 ms | 5.08 ms | 1.55x |
| `rankerMmr250` | 5.98 ms | 11.64 ms | 0.51x |
| `dedupe400` | 5.72 ms | 1.52 ms | 3.76x |
| `grouper220` | 0.55 ms | 0.72 ms | 0.76x |
| `jsonCodec180` | 2.74 ms | 1.66 ms | 1.65x |
| **TOTAL** | **44.73 ms** | **31.63 ms** | **1.41x** |

## Compose Compiler Stability Metrics (`app_publicDebug-module.json`)

| Metric | Baseline | Final |
|---|---:|---:|
| `skippableComposables` / `restartableComposables` | 1,129 / 2,403 (46.98%) | — |
| `knownUnstableArguments` | 537 | — |
| `inferredUnstableClasses` | 214 | — |
