<p align="center">
  <b>🌐 English</b> · <a href="README.md"><b>🇨🇳 简体中文</b></a>
</p>

<h1 align="center">TypeFree</h1>

<p align="center">
  <img src="docs/logo.svg" width="96" height="96" alt="TypeFree Logo" />
</p>

<p align="center">
  <b>Local-First AI Voice Dictation &amp; Dual-Engine Keyboard (Android + Windows / macOS Companion)</b><br/>
  Zero-Key On-Device Offline AI (<code>sherpa-onnx</code> + <code>llama.cpp</code>) · BYOK Streaming Voice · Native C++ <code>librime</code> · GPL-3.0 Open Source
</p>

<p align="center">
  <a href="https://github.com/dengxuezhao/TypeFree/releases/latest"><img src="https://img.shields.io/badge/Release-v4.0.7-10B981?style=flat-square&logo=github" alt="Release v4.0.7" /></a>
  <a href="https://typefree.xuezhao.space/?lang=en"><img src="https://img.shields.io/badge/Website-typefree.xuezhao.space-0EA5E9?style=flat-square" alt="Website" /></a>
  <a href="https://discord.gg/4GwE7Rk4uZ"><img src="https://img.shields.io/badge/Discord-Join_Beta-5865F2?style=flat-square&logo=discord&logoColor=white" alt="Discord" /></a>
  <img src="https://img.shields.io/badge/Local_AI-sherpa--onnx_+_llama.cpp-F59E0B?style=flat-square" alt="Local AI" />
  <img src="https://img.shields.io/badge/Android-8.0+_(SDK_26~36)-brightgreen?style=flat-square" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/License-GPL_v3.0-blue?style=flat-square" alt="GPL-3.0" />
</p>

<p align="center">
  <a href="https://typefree.xuezhao.space/?lang=en"><b>🏠 Website</b></a> ·
  <a href="https://github.com/dengxuezhao/TypeFree/releases/latest"><b>📦 Download APK</b></a> ·
  <a href="https://typefree.xuezhao.space/pro.html?lang=en"><b>💎 Pro Lifetime ($19+)</b></a> ·
  <a href="https://discord.gg/4GwE7Rk4uZ"><b>💬 Discord Community</b></a> ·
  <a href="https://github.com/dengxuezhao/TypeFree/discussions"><b>🗣️ Discussions</b></a>
</p>

> 🖥️ **Windows & macOS Native Desktop v1.0 Launching Soon**: Native desktop input + global voice capsule + phone wireless mic, bidirectional clipboard & snap OCR. Join our **[Discord](https://discord.gg/4GwE7Rk4uZ)** for early beta access · Early-Bird Lifetime seats **`$19 / $35 / $49`** (one-time, zero subscriptions) → **[View Plans](https://typefree.xuezhao.space/pro.html?lang=en)**.

---

## 📸 Screenshots

<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/screenshots/voice-dictation.webp" alt="0.3s AI Voice Dictation" width="100%" /><br/>
      <sub><b>0.3s Clean Dictation &amp; Translate</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/keyboard-26key.webp" alt="Dual-Engine Keyboard" width="100%" /><br/>
      <sub><b>Smart QWERTY + Rime Engine</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/offline-ai.webp" alt="Zero-Key Offline AI" width="100%" /><br/>
      <sub><b>100% On-Device Offline AI</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/theme-bazaar.webp" alt="Custom Themes & 2D Studio" width="100%" /><br/>
      <sub><b>Switch Themes &amp; 2D Layouts</b></sub>
    </td>
  </tr>
</table>

---

## ✨ Why TypeFree?

Most AI voice keyboards lock dictation behind **$10–$15/month subscriptions** and route every keystroke through vendor clouds. TypeFree puts a **fast native keyboard** and **private offline / BYOK AI voice** in one open-source app:

- **100% Offline AI Dictation (Zero API Keys)**: Runs 8 open-source `sherpa-onnx` speech engines and a fine-tuned `Qwen 0.8B` text polisher inside an isolated `:local_ai` process — clean up filler words even in airplane mode at **$0 cost**.
- **BYOK Streaming Voice, Help Write & Ask AI**: Bring your own API key (Google Gemini Live, OpenAI, Groq, DeepSeek, or self-hosted LAN `Ollama` / `whisper.cpp`) for ~0.3s streaming dictation, instant translation, zero-screen-read **✍️ Help Write**, and in-keyboard **🔍 Ask AI**.
- **Floating Voice Capsule 2.0**: Works over any keyboard with tap-to-toggle or hold-to-talk gestures, live 2-line subtitles, one-tap Undo, failed-audio Retry, and a 200-item Smart Clipboard with OTP pills and Android 11+ inline password autofill.
- **Phone ↔ Windows / macOS Zero-Server Synergy (Official Full Edition)**: Mutual mTLS LAN encryption with automatic Bluetooth BLE L2CAP fallback — use your phone as a wireless desktop mic, share text/image clipboards, snap-to-desktop OCR, and sync settings end-to-end via WebDAV (`.tfsync`).
- **Smart English + Power-User CJK Rime Engine & Custom Themes**: Offline Smart English QWERTY (swipe-to-type, auto-correct, bigram predictions) alongside native C++ `librime 1.17.0 + Lua` (Pinyin, T9, 6 Shuangpin layouts, Wubi, Tiger, custom `.zip` schemas) plus synthesized mechanical switch sounds and 2D custom layouts ([`typefree-bazaar`](https://github.com/dengxuezhao/typefree-bazaar)).

### 🆕 What's New in v4.0.7

- **Floating Voice Capsule 2.0**: Zero-drift 1:1 dragging, unified tap/hold-to-talk gestures, live subtitles, instant mode pills, and one-tap Undo/Retry.
- **Instant Clipboard & Rime Stability**: Off-main-thread clipboard persistence + 512-entry LRU cache, fixing post-background candidate freezes and redundant cold-start redeploys.
- **Live Cross-Device Stats & WebDAV CRDT Sync**: 12s live multi-device stats sync across Android / macOS / Windows with conflict-free `.tfsync` CRDT merging.

> Full version history (v2.5.0 – v4.0.7) → **[CHANGELOG.md](CHANGELOG.md)**.

---

## 🏗️ Architecture Overview

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/diagrams/arch-ecosystem-concept-en-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="docs/diagrams/arch-ecosystem-concept-en-light.svg" />
    <img src="docs/diagrams/arch-ecosystem-concept-en-light.svg" alt="TypeFree Open-Core Cross-Platform and Zero-Server Ecosystem" width="100%" />
  </picture>
</p>

<details>
<summary>📐 Expand Android Dual-Engine Isolation &amp; Hybrid Privacy Routing Diagrams</summary>

#### Android Dual-Engine & `:local_ai` Process Isolation
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/diagrams/arch-android-engine-en-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="docs/diagrams/arch-android-engine-en-light.svg" />
    <img src="docs/diagrams/arch-android-engine-en-light.svg" alt="TypeFree Android Dual-Engine and Process Isolation Architecture" width="100%" />
  </picture>
</p>

#### Hybrid AI Routing & Zero-Trust Privacy Boundary
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/diagrams/arch-hybrid-ai-privacy-en-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="docs/diagrams/arch-hybrid-ai-privacy-en-light.svg" />
    <img src="docs/diagrams/arch-hybrid-ai-privacy-en-light.svg" alt="TypeFree Hybrid AI Routing and Zero-Trust Privacy Boundary" width="100%" />
  </picture>
</p>

</details>

---

## 🚀 Quick Start (5 Minutes)

1. **Install**: Grab the latest APK from [GitHub Releases](https://github.com/dengxuezhao/TypeFree/releases/latest) or [typefree.xuezhao.space](https://typefree.xuezhao.space/?lang=en) and follow the 4-step setup wizard.
2. **Use Offline Immediately**: Smart English, Rime input, gestures, and clipboard work offline out of the box. Download a `sherpa-onnx` ASR model + `Qwen 0.8B` in **Voice & AI → Offline Models** for zero-key dictation.
3. **Add Cloud AI (Optional BYOK)**: Save your own key in **Voice & AI → Models & API** and run **⚡ 1-Token Speed Test** to rank providers by real latency.

| Recommended Setup | Speech-to-Text (STT) | Polish / Write / Ask AI (LLM) | Best For |
| :--- | :--- | :--- | :--- |
| **100% On-Device Offline** | Local `SenseVoiceSmall` / `Paraformer` | Local `Qwen 0.8B` (`llama.cpp`) | $0 cost, audio never leaves device |
| **Global Single-Key Streaming** | Google `Gemini Live WebSocket` | `gemini-3.5-flash-lite` / `gemini-3.8-flash` | Real-time streaming (~0.5–1.5s) |
| **Global Fast Batch** | Groq `whisper-large-v3-turbo` | `gpt-4o-mini` / `gemini-3.5-flash-lite` | High multilingual accuracy |
| **DeepSeek Single-Key** | DeepSeek `/v1/tools/asr` | `deepseek-chat` | Simplest 1-key bilingual setup |
| **Self-Hosted LAN Offline** | Local `whisper.cpp` Server | Local `Ollama` (`qwen3:8b`) | Zero cloud egress, $0 cost |

> Full BYOK recipes (Gemini, Groq, OpenAI, Ollama, DeepSeek & more) → **[BYOK & API Setup Guide](docs/api-setup-guide_EN.md)**.

---

## 📦 Editions & Lifetime Pricing (Open-Core)

Both APKs share the same signing key so you can switch or upgrade in place without losing dictionaries or settings:
- **Official Full Edition (`TypeFree-vX.Y.Z.apk` · Recommended)**: Includes 100% of the free-forever core, a **14-day full Pro & synergy trial**, and in-app lifetime seat activation.
- **Pure FOSS Libre (`TypeFree-vX.Y.Z-foss-libre.apk`)**: Built 100% from this public GPL-3.0 repository with zero proprietary modules or licensing UI.

| Capability | Pure FOSS (`foss-libre`) | Official Full (Free) | Official Full (Pro Lifetime) |
| :--- | :---: | :---: | :---: |
| Smart English QWERTY + Pinyin / Shuangpin / T9 / Rime Codetables | ✅ Free | ✅ Free | ✅ Free |
| All 8 Offline ASR Models + `Qwen 0.8B` Polish + Unlimited BYOK AI | ✅ Free | ✅ Free | ✅ Free |
| ✦ Jev Context-Aware Reply Drafts, Memory & Redacted Vision | — | 🎁 14d + 30 runs | ✅ Unlimited |
| One-Tap `Qwen 2B / 4B` Local SLMs + Theme/2D Studio + Long-Range Insights | — | 🎁 14d trial | ✅ Lifetime |
| E2EE WebDAV (`.tfsync`) Multi-Device Sync & Self-Service Seat Transfer | — | — | ✅ Lifetime |
| Windows / macOS Native Desktop Companions, Synergy & Upcoming iOS | — | 🎁 14d trial | ✅ Shared Seats |

> 💎 **One-Time Pro Lifetime (Zero Subscriptions · Unbind & Transfer Anytime)**: Early-Bird **1 Device `$19` · 3 Devices ⭐ `$35` · 5 Devices `$49`** (Reg. `$29 / $55 / $79`, tax exclusive) → **[Compare Plans & Earn Free Codes](https://typefree.xuezhao.space/pro.html?lang=en)**.

---

## 📚 Documentation & Build from Source

| Document | Description |
| :--- | :--- |
| [🇨🇳 简体中文 README](README.md) | Simplified Chinese project overview |
| [📘 Complete Feature Guide](docs/features-guide_EN.md) | Gestures, Rime schema import, Voice Waterfall & FAQ |
| [🔌 BYOK & API Setup Guide](docs/api-setup-guide_EN.md) | Gemini Live, Groq, OpenAI, Ollama & DeepSeek recipes |
| [🎨 Theme & Dict Customization](https://typefree.xuezhao.space/docs/custom/en/) | Switch themes, 2D layouts & `.scel` converter skills |
| [📝 Full Changelog](CHANGELOG.md) | Complete release history (v2.5.0 – v4.0.7) |

<details>
<summary>💻 Expand Build &amp; Test Commands</summary>

```bash
git clone https://github.com/dengxuezhao/TypeFree.git
cd TypeFree
bash rime/src/main/cpp/fetch_librime_deps.sh
bash scripts/fetch_offline_deps.sh
./gradlew :core:test :app:testStandardDebugUnitTest
./gradlew :app:assembleStandardRelease
```

</details>

---

## 🔒 Privacy & Community

- **Zero Central Servers & Zero Telemetry**: No ads, no analytics, no TypeFree cloud relay. Offline AI stays inside `:local_ai`, BYOK connects directly to your chosen provider, sensitive/password fields auto-mute, API keys live in Android Keystore + AES-GCM, and `LocalPiiRedactor` masks PII locally.
- **License**: [GNU General Public License v3.0 (GPL-3.0)](LICENSE).
- **Community**: [Discord](https://discord.gg/4GwE7Rk4uZ) · [GitHub Discussions](https://github.com/dengxuezhao/TypeFree/discussions) · [GitHub Issues](https://github.com/dengxuezhao/TypeFree/issues) · Thanks to the [LINUX DO](https://linux.do/) open-source community.
