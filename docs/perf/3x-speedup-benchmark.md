# Laterbox Android 3x Speedup — Benchmark Tracking Report

Branch: `perf/3x-speedup`  
Baseline commit: `b5b84b2`

## Deterministic End-to-End Subsystem Suite (`LaterboxEndToEndPerformanceBenchmarkTest`)

| Subsystem | Baseline (ms) | Phase 1 (Startup) | Phase 2 (DB/Cache) | Phase 3 (Net/Images) | Phase 4 (Compose/UI) | Final Speedup |
|---|---:|---:|---:|---:|---:|---:|
| `startupDataStore` (3 startup writes + splash read) | 3.48 ms | 0.55 ms | 0.72 ms | 0.86 ms | **0.81 ms** | **4.30x** |
| `watchCompletion` (180 cached details + 40 history rows) | 28.87 ms | 24.53 ms | 4.44 ms | 7.03 ms | **6.60 ms** | **4.37x** |
| `mediaResolver` (400 canonicals, 5x25-item batches) | 27.64 ms | 21.91 ms | 0.35 ms | 0.48 ms | **0.58 ms** | **47.66x** |
| `userUnderstanding` (60 facets + 40 feedback reconcile + maintenance) | 76.13 ms | 54.73 ms | 6.91 ms | 10.91 ms | **12.01 ms** | **6.34x** |
| `downloadQueue` (prefix query + 5x150 `toDomain()` header parses) | 3.25 ms | 2.56 ms | 2.21 ms | 3.91 ms | **2.62 ms** | **1.24x** |
| `authBurst8x` (8 concurrent backend auth callers) | 227.30 ms | 227.01 ms | 227.13 ms | 25.66 ms | **25.40 ms** | **8.95x** |
| `watchHomeLoad` (Watch Home end-to-end load pipeline, 80ms RTT) | 188.57 ms | 183.34 ms | 173.61 ms | 93.76 ms | **89.55 ms** | **2.11x** |
| **TOTAL (All 7 E2E Subsystems)** | **555.24 ms** | **514.64 ms** | **415.37 ms** | **142.60 ms** | **137.58 ms** | **4.04x** |

## Hot-Path Algorithm Suite (`LaterboxPerformanceBenchmarkSuiteTest`)

| Benchmark | Baseline (ms) | Final (ms) | Speedup |
|---|---:|---:|---:|
| `analyze300` | 2.05 ms | 1.42 ms | 1.44x |
| `coldAnalyzer300` | 19.79 ms | 11.52 ms | 1.72x |
| `similarity2500` | 7.89 ms | 6.26 ms | 1.26x |
| `rankerMmr250` | 5.98 ms | 9.08 ms | 0.66x |
| `dedupe400` | 5.72 ms | 3.13 ms | 1.83x |
| `grouper220` | 0.55 ms | 0.59 ms | 0.93x |
| `jsonCodec180` | 2.74 ms | 3.12 ms | 0.88x |
| **TOTAL** | **44.73 ms** | **35.12 ms** | **1.27x** |

## Compose Compiler Stability Metrics (`app_publicDebug-module.json`)

| Metric | Baseline | Final |
|---|---:|---:|
| `skippableComposables` / `restartableComposables` | 1,129 / 2,403 (46.98%) | — |
| `knownUnstableArguments` | 537 | — |
| `inferredUnstableClasses` | 214 | — |
