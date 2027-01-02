# Changelog

All notable releases of **TypeFree** are documented here. For binary downloads and SHA-256 checksums, see [GitHub Releases](https://github.com/dengxuezhao/TypeFree/releases) and [`docs/releases/`](docs/releases/).

---

## v4.1.4

- **INT8 Neural Sentence Rescorer (`TFNR-LT`), Flat-Beam Decoder & 80K Multi-Word Phrase Table (Shared Decoder Core & Official Full Edition)**
  - Bundled a `7.6 MB` 4-layer INT8 causal Transformer prefix-tree rescorer (`typefree-zh-neural-lt.tfnr`) across Android, macOS, and Windows with prefix-tree KV-cache reuse, mid-lattice beam pruning, ARM64 `sdot` acceleration, and real-time model status inspection in Lexicon settings.
  - Refactored `librime` `Poet` into a contiguous flat-beam search with pre-expanded `Table::Query` spelling indices and tiered T9 span homophone quotas (`p95 < 12 ms` per keystroke), paired with an `80,000`-entry zero-single-char high-frequency phrase table (`t9_phrases`) and retired the redundant `t9_base` copy.
- **Two-Tier Spatial/Phonetic Typo Rescue, Sliding-Window Prefix Freeze & Unified Punctuation**
  - Added `QwertySpatialScorer` + `PinyinShuangpinTypoRescuer` two-tier Pinyin/Shuangpin typo recovery, `T9SupplementalDigitIndex` (`.t9idx` v2 CRC32-verified BCD index for instant OTA extended-word recall on 9-key), and reversible sliding-window prefix freezing for ultra-long Pinyin, Shuangpin, and T9 sentences.
  - Unified `;` quick-symbol guide across all schemas (`SemicolonGuidePolicy`), added single-backspace deletion of adjacent empty paired brackets/quotes (`EmptyPairBackspacePolicy`), and aligned workplace CN-EN mixed-language terms (`做PPT`, `PDF文件`, `连WiFi`, `调API`, etc.) across all 8 full-Pinyin, Shuangpin, and T9 `cn_en` tables.
- **Custom Pinyin Wordlist Sync & Android / Desktop Experience Improvements**
  - Added `.tfsync` encrypted cross-device sync (with tombstones and SHA-256 incremental hot-reload) for `<= 512 KB` `user_*.dict.yaml` custom Pinyin dictionaries and fixed deletion of filenames carrying a pre-existing `user_` prefix.
  - Android: added landscape game floating keyboard mode, Jev accessibility setup guidance, MagicOS freeform window inset alignment, Bluetooth/physical keyboard Chinese input routing fixes, and `6,000`-character indentation-preserving clipboard items.
  - macOS & Windows: added a caret-adjacent CN/EN mode micro-badge, restored `CapsLock` uppercase direct output in Chinese mode, added 1-click provider model list fetching & recommended slot auto-matching, and fixed macOS BLE Mach-port wakeups and Windows large custom dictionary editor timeouts.

---

## v4.1.1

- **153k Chinese Lexicon, Word-Level `.gram` Models, `librime` Bayesian Smoothing & Smart English / Passive Triggers (Shared Open-Source Core & All Platforms)**
  - Upgraded bundled Chinese lexicon to `153,001` cleanroom weighted entries and decoupled 9-key T9 onto a dedicated `63,009`-entry `t9_ice` table (sharing `rime_ice` personal dictionary); bundled the `10.1 MiB` word-level `typefree-zh-hans-lt.gram` model with optional `31 MB` `typefree-zh-hans-plus.gram` download (retiring character-only `bgc-compact`); aligned T9 preedit 1:1 with consumed key count, defaulted Shuangpin schemas to raw double-pinyin codes with an optional expand toggle, and added C++ `librime` Bayesian UserDB prior smoothing & aged-entry pruning.
  - Upgraded English lexicon to `29,200` frequency-ranked words with post-space bigram next-word prediction, 1-letter context narrowing, and 1-edit QWERTY neighbor/transposition/omission typo tolerance; added non-intrusive `@` email domain, `http(s)://`/`www.` URL, and custom prefix passive trigger completion across all schemas (zero Space/Enter/digit hijacking), while isolating shape-code schemas from ordinary n-gram next-word prediction.
- **Android Foldable Dual-Slot Layouts, Physical QWERTY Toolbar, Zero-Permission Floating & One-Handed Mode**
  - Added independent `< 600dp` narrow and `>= 600dp` wide layout & bottom-lift slots (with wide T9 `420dp` left/center/right docking and automatic temporary 26-key Pinyin routing when unfolding); added external Bluetooth/magnetic physical QWERTY keyboard detection with a `~44dp` single-row candidate toolbar, zero-permission native `SoftInputWindow` floating keyboard with per-orientation position memory, `LEFT / RIGHT / OFF` one-handed mode, and tap-to-move-caret inside Pinyin preedit.
- **macOS & Windows Clipboard 2.0, Resident Memory Optimization, Word/WebView2 Focus & BLE Sleep/Sync Hardening (Official Full Edition)**
  - Added Clipboard 2.0 BigBang word splitting and desktop floating pinned sticky cards across macOS and Windows; reduced macOS companion resident memory growth and cut idle 400ms pasteboard UDS polling traffic by 99.84%; fixed Microsoft Word `_WwG` + embedded WebView2 hybrid focus switching and floating zero-composition stability on Windows; fixed laptop sleep/wake BLE peripheral advertising recovery and added `16..32 KB` chunked backpressure flow control for large BLE full-sync transfers.

---

## v4.1.0

- **macOS & Windows Native Desktop v4.1.0 Joint Formal Release (Official Full Edition)**
  - Released Apple Notary-notarized macOS (`InputMethodKit` + SwiftUI menu-bar companion) and dual-arch 64/32-bit Windows (`C++17 TSF` + Fluent 2 non-activating WPF candidate window) `v4.1.0` formal installers sharing the unified `core-daemon` JVM engine, 15ms fail-open keystroke path, full Rime schemas, offline `sherpa-onnx` ASR + `llama.cpp` polish, BYOK streaming voice/rewrite/help-me-write/Jev Copilot, and LAN mTLS / BLE phone wireless mic, bidirectional clipboard, and snap OCR.
- **Google Play Production Full-Feature Launch, Passwordless Email Seat Sync & Auto-Model Matching**
  - Opened LAN/BLE desktop synergy and optional floating voice capsule (with prominent in-app disclosure) on Google Play Production, upgraded to `com.android.billingclient:billing:9.2.1` (physically isolated from `standard` OSS and `cnDirect` flavors), and added first-party passwordless 6-digit email OTP seat binding & device transfer (`TFPRO1.` offline ECDSA P-256 certificates).
  - Added automatic multi-stage ASR / Polish / Copilot model matching upon API key verification, plus full Simplified Chinese / Traditional Chinese / English localization across onboarding, floating capsule, LAN connect, OCR, and live translate.
- **Appearance Bazaar Hybrid `.tfpack` 1-Click Install, T9 Blank-Legend & Commemorative Theme `trilight` (`v1.1.0`)**
  - Enabled 1-click Appearance Bazaar preview, background download, SHA-256 verification, and hot-reload of full rich `.tfpack` archives (day/night backdrops, key sprite atlases, overhang satellites, desktop candidate badges, and multi-track custom audio) across Android, macOS, and Windows with pure-vector graceful degradation; extended blank-legend (`无刻`) themes to the 9-key T9 letter grid with a tactile key-5 homing bar.
  - Published the 3-platform launch commemorative day/night hybrid theme **Trilight / 三曜同航** (`trilight` `v1.1.0`) to the official Appearance Bazaar.

---

## v4.0.10

- **Customizable AI Action Presets, Inline Panel Typing & Federated Lexicon**
  - Added a redesigned management sheet for custom AI action capsules and multi-language translation slots across Help Me Write, Voice Rewrite, and Jev Copilot; added inline keyboard typing inside all three AI panels (supporting Xiaohe/Huma/Pinyin candidates with zero-height-jitter top-bar alignment) and deterministic micro-typography toggles.
  - Federated keyboard personal lexicons (including `en_personal`) with voice correction, adding two-tier dynamic cloud recall (`12 + 6`, zero injection on misses), `0.8B` on-device context boosting & spare-slot borrowing, automatic promotion after 2 consistent voice edits (writing back to non-pinned user dictionaries), and one-tap top-bar undo.
  - Added `PersonalContextBus` zero-plaintext user phrase slots (`[我的槽位:...]`) with 0ms local multi-slot switching, strict `AI_FORBIDDEN` blocking for credentials/tokens/secrets, gating against unrelated/code/date templates, and semantic phrase candidates on Pinyin/Shuangpin (suppressed on shape-code schemas to preserve 4-code flow).
  - Forwarded `chat_template_kwargs.enable_thinking` on OpenAI-compatible custom gateways, added optional non-intrusive upgrade entries for installed offline `0.8B / 2B / 4B` (LoRA-only `v5`) and `SenseVoiceSmall` (`v5.1`) models, throttled download progress callbacks to 250ms, and unified GiB/MiB size labels.
- **Top Bar Refresh, T9 Side Symbol Ordering, Lexicon CRUD & Xiaohe Fixes**
  - Refreshed the idle top bar with borderless icons, dynamic short capsules (`Ask AI` / `Rewrite`), and a right-edge hide-keyboard button; split Emoji and Symbol into separate peer entries in the tool panel and top-bar customizer (fixing 12-grid scrolling and preview label crowding); fixed clipboard icon overlap on `123` numeric panels and T9 horizontal numeric-symbol switching.
  - Added customizable ordering/add/remove/reset for the T9 main and 9-grid numeric left symbol bars, plus a compact New/Edit Common Phrase dialog with cursor-position dynamic variable insertion.
  - Added full lexicon CRUD with instant hot-reload across Pinyin/Shuangpin and shape-code schemas (search, 100-item pagination, inline edit, pin toggle, pending-promotion pool, batch TSV import/export, and `en_personal`), single-entry edit/delete & merge/replace import for double-check rules, 26-key `DUAL_LOOKUP_OCUL` gesture, and opt-in two-tier auto-learn for English words and Chinese codetable phrases (with `>4`-code inline phrase exemption).
  - Fixed Xiaohe YinXing comma top-up (`w` + `,` commits `我，`) and `Prism/5.0` schema switching reliability between Xiaohe and Pinyin.
- **Theme Engine v3, 5 New Built-In Themes & Bazaar Sync (25 Themes / 7 Layouts)**
  - Added Theme v3 material/font/acoustic wave synth support and `homing_bars` true blank-legend mode (hiding A–Z legends while keeping tactile F/J homing bars), alongside 5 new built-in themes (`tfpack-night-spider`, `cupertino-native`, `borderless-minimal`, `topre-stealth-blank`, `pixel-handheld-8bit`; third-party IP themes excluded on Play).
  - Added server-side `hiddenBuiltinThemeIds` soft-retirement (active users retain their theme until switching away) and synced the official Bazaar snapshot to 25 themes, 7 layouts, and 6 open-source schemas (including community theme `tidal-post` and 5 retired built-in IDs).
- **Cross-Device Sync Scope Isolation & Screenshot Relay (Official Full Edition)**
  - Isolated active theme and active input schema across phone and desktop during LAN and WebDAV sync, and triggered automatic mobile hot-reload after LAN dictionary sync.
  - Added automatic screenshot sync to desktop (original image over Wi-Fi; `>200 KB` downsampled to `<=160 KB` JPEG over Bluetooth-only links) and full phone-to-PC LAN AI compute borrowing when the desktop uses a custom OpenAI-compatible gateway.

---

## v4.0.9

- **Settings UI Overhaul, Instant Search, Inline Dual-Edge Resize & 123/Symbol/Emoji Redesign (Shared Open-Source Core & Official Full Edition)**
  - Overhauled Android settings layout across Keyboard, Voice & AI, API Pipeline, Clipboard & Phrases, Local/Cloud Snapshots, Offline Models, and unified visual Quick Symbols + Gestures, plus global instant Settings Search (Chinese, pinyin initials, and feature keywords).
  - Added WeChat-style inline dual-edge continuous keyboard height (`85%..125%`, default `108%`) and bottom-lift (`0..64dp`, default `36dp`) resize overlay with fixed outer stage anti-jitter.
  - Redesigned horizontal and 9-grid `123` number panels with dedicated split Emoji (Emoji + Kaomoji) and categorized Symbol panels, restored regular T9 letter weight, added official `wechat-split-symbol-emoji` layout, customizable spacebar side symbols, dedicated Text-Edit tool panel, inline preedit (QQ compatible), and per-rule toggles for 28 safe full-Pinyin typo corrections.
- **Desktop-Aligned Mobile Direct Commands & Unified Theme Spec (Shared Core & Full Edition)**
  - Aligned mobile direct commands with the desktop registry (multiline `$cmd(...)` templates, `ddcmd` editor action sequences, safe URL actions, same-code multi-command preservation, and management UI / batch import detection).
  - Unified cross-platform `.tftheme.json` / `.tfpack` / `TF2:` spec (`desktop` candidate window extension) and synced the official Bazaar snapshot to 24 themes, 7 layouts, and 6 open-source schemas.
- **Clock-Skew-Safe Tombstone Incremental Sync (Official Full Edition)**
  - Upgraded WebDAV and LAN sync with field-level LWW, a content tombstone ledger, local/cloud rolling encrypted snapshots, and clock-skew protection so cross-device deletions stay deleted without stale-peer resurrection.

---

## v4.0.8

- **T9 Long-Sentence Smoothness, 1,200-Candidate Pagination & T9 Slash Commands (Shared Open-Source Core & Official Full Edition)**
  - Expanded candidate grid pagination from a fixed 60-item ceiling to 80 initial + 80-item steps up to 1,200 candidates (`祎` and other lower-frequency homophones now reachable), auto-resetting to compact window on collapse.
  - Tuned T9 octagram beam width, expanded `spelling_hints` to 64, eliminated redundant JNI `getContext` calls, and added reversible 28-digit sliding clause checkpoints plus 3-tier progressive Backspace acceleration (`1 -> 3 -> 8` chars/tick while composing).
  - Enabled T9 numeric `/77` (`/rq`), `/75` (`/sj`), `/65` (`/nl`), `/97` (`/xq`), `/24` (`/ai`) and custom snippet digit matching.
- **41448 Big Charset, Single-Tap `/` Menu, 4-Format Batch Phrases & R8 APK Slimming (Shared Core & Full Edition)**
  - Added on-demand `41448` big charset download/uninstall and 3-tier grammar model comparison (including Wanxiang LTS direct mirror) in onboarding and lexicon settings.
  - Added single-key `/` discovery menu, dynamic template variables (`{{date}}`, `{{time}}`, `{{lunar}}`, `{{clipboard}}`, `{{cursor}}`), starter phrase packs, redesigned Common Phrases toolbar, and auto-detected 4-format batch phrase import/export (TSV, Rime, JSON, CSV).
  - Added native PangIME context-trigger dark dicts, `ocul` dual-lookup, `shadow.yaml` disambiguation, flicker-free LCP prefix replacement, Unicode Emoji 18.0, toggleable full-Pinyin typo correction, GitHub Issues `#31/#35/#36/#54/#56/#58/#60` fixes, and AGP 8.10.1 + R8 optimization (~10 MB smaller APK).
- **QR Full Lossless Sync & `.tfsync` Coverage Completion (Official Full Edition)**
  - Closed `.tfsync` gaps for Rime user/pinned/blocked rules and custom themes/layouts, and added chunked mTLS LAN full lossless migration after QR pairing.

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
