# PhoneXR 0.2.0: device workload measurements

Analysis date: 2026-12-08. Ten user-supplied JSONL sessions, recorded December 6–7 (UTC). No application code changes in this analysis.

## Method

All 10 files parsed completely. Each contains session_start and session_end; no error events or render_probe.error values. FPS = sum of frame counts / sum of window_s. Timing means weighted by analyzed_frames. Warm measurements retain only windows whose start (elapsed_s - window_s) is >= 10 seconds. Per-window p95 values are not combined into a session p95. Short 10-second runs have no complete post-warmup windows.

Device: Xiaomi 25069PTEBG, Android 16, Mali-G720 MC7. Display reports 60 Hz. All sessions set max_hands=2; this is a limit, not the number actually detected. XR viewports together are 1256x1635 pixels, not two full-resolution phone screens. Requested camera resolutions match delivered sizes.

## All sessions

Rates below use post-warmup windows, except marked short runs, which use all samples and cannot establish sustained speed. Duration is total recorded sample-window duration. Camera column is distinct preview bitmaps drawn, not verified physical presentation FPS. Render is onDrawFrame callbacks, not GPU completion/presentation rate.

| File | Mode | Duration, s | Video FPS | Tracking FPS | Render callbacks/s | Inference ms | Preparation ms | Result latency ms |
|---|---|---:|---:|---:|---:|---:|---:|---:|
| PhoneXR-1796583745279-67458d62.jsonl | GPU; requested=640x480; max_hands=2; mode=camera_only | 46.00 | 30.04 | 0.00 | 0.00 | — | — | — |
| PhoneXR-1796583814688-65ea4245.jsonl | GPU; requested=640x480; max_hands=2; mode=tracking | 35.72 | 30.09 | 20.94 | 0.00 | 43.80 | 5.54 | 65.98 |
| PhoneXR-1796583862592-182bc2b3.jsonl | GPU; requested=640x480; max_hands=2; mode=camera_xr_light | 32.83 | 30.04 | 0.00 | 60.03 | — | — | — |
| PhoneXR-1796583903784-f2c255b4.jsonl | GPU; requested=640x480; max_hands=2; mode=tracking_xr_light | 52.12 | 30.05 | 24.14 | 60.05 | 38.19 | 4.95 | 59.98 |
| PhoneXR-1796583963835-bdbf04de.jsonl | GPU; requested=640x480; max_hands=2; mode=tracking_xr_heavy | 60.15 | 30.03 | 26.43 | 60.03 | 34.53 | 5.33 | 53.32 |
| PhoneXR-1796645699375-c70687f3.jsonl | GPU; requested=640x480; max_hands=2; mode=tracking | 136.90 | 30.01 | 17.99 | 0.00 | 51.93 | 6.92 | 76.23 |
| PhoneXR-1796645846628-2357776c.jsonl | GPU; requested=640x480; max_hands=2; mode=tracking_xr_heavy | 93.11 | 30.02 | 21.44 | 60.04 | 43.34 | 6.91 | 67.66 |
| PhoneXR-1796645943264-88dad3ec.jsonl | GPU; requested=640x480; max_hands=2; mode=tracking_xr_heavy (short, no warmup excluded) | 10.21 | 30.08 | 21.55 | 62.70 | 43.72 | 6.51 | 68.07 |
| PhoneXR-1796645957801-43a3f8ac.jsonl | CPU; requested=640x480; max_hands=2; mode=tracking_xr_heavy (short, no warmup excluded) | 10.50 | 29.99 | 11.33 | 62.35 | 83.26 | 5.57 | 104.34 |
| PhoneXR-1796645972843-fe7352a4.jsonl | GPU; requested=1280x720; max_hands=2; mode=tracking_xr_heavy | 40.91 | 30.02 | 22.97 | 60.04 | 40.38 | 16.56 | 73.26 |

## Interpretation

- Video stays near 30 FPS in every tested mode, including CPU tracking and 1280x720. Render callbacks stay near 60/s after warmup. No collapse to 10 video FPS occurred under this synthetic workload.
- December 6 runs used USB power, 45–46% battery, 34.2–35.3 C battery temperature. December 7 runs were unplugged at 13–15% battery and 33.8–37.2 C. Power-saving state and CPU/GPU clocks are not logged. Do not attribute differences solely to the rendering workload or temperature.
- All reported thermal statuses are 0. This means no thermal throttling status was reported, not proof of constant clocks or unlimited thermal headroom. Longest run is only 137 seconds.
- December 6 two-hand-dominant windows (>=90% frames with two detections): light XR 24.73 tracking FPS over 32.71 s; heavy XR 26.77 over 40.80 s. The no-XR run has only 1.02 s of comparable two-hand-dominant data after warmup, too little for a fair comparison.
- December 7 one-hand-dominant windows (>=90% frames with a hand, zero two-hand frames): no XR 17.50 FPS over 69.10 s; heavy XR 21.37 over 74.73 s. Both still configured to search for up to two hands. This repeated association is interesting, but does not prove that drawing extra graphics speeds up inference.
- Heavy 1280x720: 22.97 tracking FPS after warmup, but preparation costs 16.56 ms versus 6.91 ms in the longer heavy 640x480 run. Result latency is 73.26 versus 67.66 ms. Process CPU is 156.75% versus 132.20% of one logical core. More camera pixels did not produce a timing advantage in these measurements; visual benefit is unmeasured.
- Short CPU heavy run: 11.33 tracking FPS overall, versus 21.55 in adjacent short GPU heavy run. Warmup and short duration prevent sustained conclusions, but CPU has no observed advantage here.
- Sampled process PSS spans about 131–363 MiB across modes. This alone neither proves a leak nor long-run memory stability.
- The 30 FPS tracking target is not sustained: best longer heavy run averages 26.43 FPS after warmup (two-hand-dominant subset 26.77). Individual approximately one-second windows near 30 FPS are not sustained 30 FPS.
- cpu_render_submit_mean_ms measures wall time inside the Java rendering callback, including possible GL driver blocking and scheduling. It is not GPU execution time or CPU busy time; do not subtract it from 16.67 ms to estimate remaining GPU budget. Initial render counts can include startup before the sample timer, so all-run figures >60/s are not evidence of display throughput >60 Hz.

## Next decision

The synthetic camera + hands + render combination works on the device; this is enough to proceed toward a minimal real two-eye camera renderer, but not to claim full XR/game performance. Before optimizing recognition in isolation, retain a baseline and measure actual stereo composition/lens correction together with tracking. A controlled A/B/A experiment (tracking, tracking+heavy, tracking) with the same hand scene, power state, brightness, and orientation can test the surprising speed association. Compare max_hands=1 with one visible hand separately. Follow with a 10–15 minute combined run to measure sustained behavior. No benchmark padding or keep-awake shader should be added based only on the current association.

## Source IDs

- PhoneXR-1796583745279-67458d62.jsonl: libfile_7bc5acad76048191aa05873e3c9cfc35
- PhoneXR-1796583814688-65ea4245.jsonl: libfile_b03aa7ff78908191952eb046d7ac441e
- PhoneXR-1796583862592-182bc2b3.jsonl: libfile_46de35a6197c819185c6f6d8114222ec
- PhoneXR-1796583903784-f2c255b4.jsonl: libfile_34ba55f3431c8191811fe5b5d9b85301
- PhoneXR-1796583963835-bdbf04de.jsonl: libfile_92ec79113a508191bf3e7be66c8a9075
- PhoneXR-1796645699375-c70687f3.jsonl: libfile_785a5d5228e481918dd56ef7cb21b392
- PhoneXR-1796645846628-2357776c.jsonl: libfile_9341117674348191869b8d652d85b9ca
- PhoneXR-1796645943264-88dad3ec.jsonl: libfile_cef58face6308191b268b160df934e57
- PhoneXR-1796645957801-43a3f8ac.jsonl: libfile_8a63e7a4f3a08191b763650beecb8395
- PhoneXR-1796645972843-fe7352a4.jsonl: libfile_f1fa82941b3081918fa2be077c179562

