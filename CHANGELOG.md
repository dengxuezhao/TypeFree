# Changelog

All notable releases of **TypeFree** are documented here. For binary downloads and SHA-256 checksums, see [GitHub Releases](https://github.com/dengxuezhao/TypeFree/releases) and [`docs/releases/`](docs/releases/).

---

## v4.0.7

- **Floating Voice Capsule 2.0 UX Overhaul (Shared Open-Source Core & Official Full Edition)**
  - Three fixed-size zero-drift overlay windows with screen-absolute 1:1 finger-locked dragging and decelerating edge snap.
  - Unified tap-to-toggle and hold-to-talk (≥280 ms, release to send / slide inward or upward to cancel); 4s idle half-dock ear and smooth avoidance above third-party IMEs.
  - Live 2-line streaming subtitles, clickable `Dictate / Translate / Write / Edit` pills (tap active Translate pill again to cycle target languages), drag-to-bottom hide with notification restore, one-tap Undo, failed-audio Retry, and clipboard fallback Re-insert.
- **Instant Clipboard Opening & IME/Rime Reliability (Shared Core & Full Edition)**
  - Async system clipboard sync/persistence, 512-entry LRU cache with O(1) pre-filters in `ClipboardSmartExtractor`, bounded previews, and warm QWERTY/Clipboard layers.
  - Fixed clipboard header return-button clipping, post-background Compose candidate freeze, cold-start redundant Rime redeploys, misleading "pending deploy" status, and Shuangpin layout label sync.
- **Live 12s Cross-Device Stats Sync & WebDAV Partitioned CRDT Stats (Official Full Edition)**
  - Bidirectional Android ↔ macOS / Windows 365-day stats aggregation with multi-device peer filtering and OCR breakdown, plus conflict-free WebDAV `.tfsync` CRDT daily stats merging.

---

## v4.0.6

- **Near-Field & LAN Cross-Device Synergy Suite (Android ↔ Windows / macOS · Official Full Edition)**
  - Zero-server mutual mTLS LAN encryption with seamless automatic fallback to Bluetooth BLE L2CAP multiplexed near-field transport (`TfStreamMux` + GATT ACL keepalive) on AP-isolated Wi-Fi or offline environments.
  - Wireless phone microphone, Bidirectional Clipboard 2.0, Snap-to-Desktop Camera OCR, Desktop Local AI Compute Borrow, Office "Inbound-Only" isolation lock, and physical Wi-Fi NIC socket binding bypassing VPN TUN proxies.
- **On-Device SLM Per-Task Guards, Provider Vault & Zero-Idle Streaming ASR**
  - Dynamic per-task LoRA scale control in `llama.cpp` JNI (`Ask-AI` sets `loraScale = 0.0`) and GBNF grammar locking; Provider Vault automatic API key inheritance across LLM/STT slots; removed background idle WebSocket pools with deadlock-free ordering and custom `wss://` subpath preservation; `ImeDiagnosticLogger` v2 zero-PII snapshots; Android 16 (API 36) target SDK adaptation.
- **Codetable Prefix-Flood Suppression, `oqm` Auto-Heal, Clipboard Manager & Dynamic Weekday Themes**
  - Suppressed unwanted `~` prefix-completion floods on 1–3 char codes for imported Xiaohe codetables lacking `enable_completion: false`; healed legacy `oqm` `.custom.yaml` patches; added dedicated Clipboard & Phrase Manager, Big-Bang horizontal drag-selection, customizable T9 / 26-key swipe-down gestures, Android 11+ inline autofill scrolling, and Theme Engine v2.0 `todayColor` dynamic weekday themes.

---

## v4.0.1

- **Variable-Length Push-Topup (`Yi` / `XKJD6`), Self-Healing Rime `.zip` Importer & Simplified/Traditional Filter**
  - `SchemaInspector` natively recognizes 1–6 code variable-length push-topup schemas (`PUSH_TOPUP_CODE`); `SchemaPackageImporter` self-heals missing `symbols.yaml`, `essay.txt`, and reverse-lookup dependencies; unified `simplifier@traditionalize` across Full Pinyin, T9, and all 6 Shuangpin layouts; published 6 open-source schema packs on [`dengxuezhao/typefree-bazaar`](https://github.com/dengxuezhao/typefree-bazaar).
- **Xiaohe Bidirectional `Z` Wildcard Lookup & 5-Key Bottom Row Shift Guard**
  - Restored long-press `Z` wildcard lookup in idle and composing states while keeping literal backticks isolated on other schemas; unified English toggle under swipe-up Space `↑` on 4-code 5-key bottom rows.
- **Theme Engine v2.0, `.tfpack` 32-Key Pop-Out Packs & E2EE WebDAV Sync (Official Full Edition)**
  - Multi-layer SVG emblems, `.tfpack` 32-key half-pedestal skins, `Qwen 4B` scheduling, self-service Pro seat deactivation, and `.tfsync` E2EE WebDAV multi-device sync; open-source `tf-theme` / `tf-dict` CLIs and AI Skills in `typefree-bazaar`.

---

## v3.9.3 – v3.9.6

- **Shared Custom Pinyin Dictionary Importer & Serverless `TF2:` / `TFL2:` QR Sharing**: Direct `.dict.yaml` / `.tsv` / `.txt` import shared across Full Pinyin, T9, and 6 Shuangpin layouts, plus `typefree-dict-converter` and `typefree-theme-designer` AI Skills.
- **Pinyin / Shuangpin Emoji Suggestions & 827-Emoji Panel**: Offline 7,682-entry CLDR Chinese Emoji lexicon, skin-tone memory, prefix/negation guards, and 827 mainstream emojis.
- **Instant Floating Voice Bubble & Background Accessibility Engine**: Direct appearance in chat apps with off-main-thread scanning, target fingerprint lock, and password-page shield.
- **Samsung One UI Bottom Inset Fix & 0% Mute Key Sound**: Eliminated double bottom lift padding on Android 16 One UI and lowered minimum key sound volume to `0%`.

---

## v3.9.1

- **6 Built-In Shuangpin Layouts & Auto 27-Key `;` Row**: Xiaohe, Ziranma, Microsoft, Sogou, Intelligent ABC, and Ziguang Shuangpin sharing the Rime Ice lexicon, with automatic `;` key insertion on row 2 in Chinese mode where required.
- **1-Tap Tool Panel Scheme Switcher & 3-in-1 Keyboard Adjust**: Inline scheme bar plus live Key Height, Bottom Lift (0–56 dp), and Candidate Font Size sliders with unified panel height across layouts.
- **T9 Ergonomics, Built-In Emoji/Kaomoji Panel, Hold-Space Voice & Android 11+ Inline Autofill**: Rebalanced `3×3` T9 keypad, tiered linear haptics, multi-mirror lexicon download with offline fallback, and OriginOS / MagicOS Android 15–16 inset fixes.

---

## v2.5.0 – v3.9.0

- **v3.9.0**: 100% offline Smart English QWERTY (swipe-to-type, auto-correct, bigram prediction), Trilingual UI (`简体中文` / `English` / `繁體中文`), Measured Adaptive Top Bar, in-keyboard `Ask AI` & zero-screen-read `Help Me Write`, and zero-PII Expression Insights.
- **v3.8.0 – v3.8.3**: Full on-device offline ASR (`sherpa-onnx`) + `llama.cpp` local SLM pipeline, native T9 Pinyin, built-in open-source Tiger / Wubi 86 / XKJD6 presets, and T-Wing logo.
- **v3.0.0 – v3.5.1**: DeepSeek `/v1/tools/asr` single-key pipeline, zero-screen-read Help Me Write, Ask AI top-bar card, OTP pill paste, and Smart Clipboard 2.0 with Big-Bang word splitting.
- **v2.5.0 – v2.9.0**: Native C++ `librime 1.17.0` NDK integration, Rime Ice Pinyin, dual-mode keyboard height adjuster, and Gemini Live / Volcengine SeedASR 2.0 / Aliyun Bailian streaming voice with 1-Token latency benchmark.
