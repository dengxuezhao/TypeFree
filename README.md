<p align="center">
  <b>简体中文</b> | <a href="README_EN.md">English</a>
</p>

# TypeFree

<p align="center">
  <img src="docs/logo.svg" width="108" height="108" alt="TypeFree Logo" />
</p>

<p align="center">
  <b>Android 原生「智能英文 / librime 中文码表全键盘 + 端侧离线 / BYOK AI 语音与创作」双引擎输入法</b><br/>
  纯原生 <b>Kotlin + Jetpack Compose + Material 3 + C++ librime 1.17.0 + sherpa-onnx + llama.cpp</b> 构建。<br/>
  全面践行 <b>本地优先 + BYOK (Bring Your Own Key)</b> 理念，GPL-3.0 开源、零订阅门槛、零中心服务器、零隐私埋点。
</p>

<p align="center">
  <a href="https://github.com/dengxuezhao/TypeFree/releases/latest"><img src="https://img.shields.io/badge/Release-v4.0.7-10B981?style=flat-square&logo=github" alt="Release v4.0.7" /></a>
  <img src="https://img.shields.io/badge/Engine-librime_1.17.0_+_Lua-0EA5E9?style=flat-square" alt="librime 1.17.0" />
  <img src="https://img.shields.io/badge/Local_AI-sherpa--onnx_+_llama.cpp-F59E0B?style=flat-square" alt="Local AI" />
  <img src="https://img.shields.io/badge/UI-简体中文_%7C_English_%7C_繁體中文-6366F1?style=flat-square" alt="Trilingual UI" />
  <img src="https://img.shields.io/badge/Language-Kotlin_2.0-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Android-8.0+_(SDK_26~36)-brightgreen?style=flat-square" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/License-GPL_v3.0-blue.svg?style=flat-square" alt="License: GPL v3.0" />
</p>

<p align="center">
  🏠 <a href="https://typefree.xuezhao.space"><b>官方网站 (typefree.xuezhao.space)</b></a> ·
  📦 <a href="https://github.com/dengxuezhao/TypeFree/releases/latest"><b>GitHub Releases 下载</b></a> ·
  📘 <a href="docs/features-guide.md"><b>完整功能使用手册</b></a> ·
  🔌 <a href="docs/domestic-api-setup-guide.md"><b>国内 API / DeepSeek 配置指南</b></a> ·
  🌐 <a href="README_EN.md"><b>English README</b></a><br/>
  💬 功能建议与 Bug 反馈 QQ 群：<b>TypeFree输入法反馈群（<code>801143863</code>）</b>
</p>

> 🎉 **Windows 与 macOS 原生桌面端 v1.0 首发预告 & 双端公测抢先体验**
> **TypeFree Windows 与 macOS 原生桌面端 v1.0 首个正式版即将发布**——内置原生 C++ `librime 1.17.0` 桌面输入法 + 全局悬浮语音胶囊，并支持与 Android 端零服务器加密互联（**手机无线语音麦克风 / 双向剪贴板 / 手机拍图 OCR 直传电脑 / 办公单向隔离模式 / 局域网 mTLS + 蓝牙 BLE 近场免配网直连**）。
> 📥 **目前 Windows 与 macOS 双端首个公测安装包已在官方 QQ 群 `801143863`（TypeFree输入法反馈群）开放抢先下载体验**，欢迎进群获取测试包并反馈使用体验！（多设备 Pro 席位跨 Android / macOS / Windows 直接混绑通用）。

---

## 为什么做 TypeFree？

传统手机输入法往往在「**高效打字**」与「**现代 AI 语音/写作**」之间顾此失彼：
- 开源 Rime 输入法打字极客、隐私干净，但缺乏现代智能英文滑行输入与流式 AI 语音体验；
- 商业 AI 语音键盘绑定月费订阅、数据过厂商云端，且对双拼、音形、五笔、键道等高效中文码表支持薄弱。

**TypeFree 把两套引擎做进了同一个轻量原生开源输入法里**：
- **想打字时**：原生 C++ `librime 1.17.0`（含 `librime-lua`）+ 26 键三向手势 / 9 键拼音（T9）+ **智能英文 QWERTY（滑行输入、自动纠错、下一词预测）** + 中英混输与离线联想 + 零干扰码表增强 + 200 条智能剪贴板，完全离线、丝滑跟手；
- **想说话或求助 AI 时**：既可**零 Key 纯端侧离线运行**（`sherpa-onnx` 离线语音 + `llama.cpp` 本地 Qwen 0.8B 净写/基础改写），也可用你自己的 API Key 直连 Gemini Live / DeepSeek / 阿里云百炼 / 豆包 / OpenAI / 本地 Ollama，边说边写、选中划词 `🔍 问 AI`、零读屏 `✍️ 帮写` 一步到位。

---

## 🆕 v4.0.7 核心升级亮点

- **🎙️ 悬浮语音胶囊 2.0 交互重磅升级（纯开源底座同步包含）**
  - 重构三固定窗口零漂移架构与屏幕绝对坐标 1:1 跟手拖动，支持**短按开关录音**与**长按按住说（≥280ms）松手即发**（向内/上滑不断触取消）、闲置 4 秒自动贴边半藏、第三方键盘弹出平滑避让、实时双行字幕、胶囊内快切模式与重复点击 `译·xx` 循环切换翻译语言、拖至底部靶区临时隐藏 + 独立通知栏一键恢复，以及上屏撤回 / 报错音频重试 / 未聚焦补插全链路。
- **⚡ 剪贴板秒开性能重构与输入引擎稳定性修复**
  - 剪贴板系统同步与持久化全面迁至后台 IO 线程，新增 512 条 LRU 智能提取缓存、后台预热与双层保活切换，大幅缩短打开延迟；修复切后台/锁屏返回后极少数设备 Compose Recomposer 冻结导致候选栏消失的问题，以及 Rime 冷启动重复部署、`词库` 页误显 `待部署` 与双拼布局标签同步问题。
- **📊 跨端 12 秒实时双向统计与 WebDAV 按日分片 CRDT 同步（官方完整版）**
  - 官方完整版新增 Android ↔ macOS / Windows 12 秒实时双向统计汇聚与 WebDAV `.tfsync` 按日分区 CRDT 每日统计同步，反复同步不覆盖、不翻倍。

### 早期版本 v4.0.6 核心升级亮点

- **📋 独立「剪贴板与常用语管家」二级页、九键 `/` 短语折叠展开与顶栏防挤压**
  - 「通用 → 剪贴板与常用语」新增独立二级管理页，统一管理常用语、`/xx` 编码快捷码、语音触发口令与剪贴板保留策略（旧版置顶剪贴记录自动无损迁移）；九键（T9）左侧标点栏首屏新增 `/` 引导键，支持按数字键自动折叠匹配字母短码（如敲 `/99` 直接匹配 `/yx`），配套 3D 独立侧栏键帽与中文标点视觉居中优化；修复键盘内剪贴板面板顶栏在小屏与多操作按钮下的挤压溢出问题。
- **⌨️ 小鹤 `oqm` 全码字开关自愈、第三方转换码表补全防刷屏与双拼真实布局显示**
  - 修复关闭小鹤音形 `oqm`（`flypy_full`）全码字时 `.custom.yaml` 补丁兼容性（支持旧版 `engine/translators/-` 损坏补丁自动自愈与 `librime` 编译前备份回滚）；精准抑制导入默认开启 `enable_completion` 的第三方/转换版定长音形码表时单键或二三简码涌出的 `~` 预测补全刷屏与无效展开箭头（完整保留真空码顺延提示与 `ok*` / `os*` 扩展编码补全）；修正双拼方案在设置页与速查卡的真实双拼布局标签显示。
- **🔑 Provider Vault 凭证自动继承、端侧 SLM `Ask-AI` LoRA 旁路与 Android 16（API 36）适配**
  - 在服务商凭证保险箱填入 Key 后，未配置的 STT / LLM 槽位与在线模型列表拉取自动继承对应服务商密钥与自定义网关地址；端侧 `llama.cpp` 推理层新增任务级 LoRA 动态旁路（`🔍 问 AI` 自动旁路语音净写 LoRA 释放基座问答能力，切换时自动清理 KV/前缀缓存）与 GBNF 语法采样器；完成 `compileSdk = 36` / `targetSdk = 36`（Android 16）适配与模型下载通知三语本地化。
- **🔗 局域网 mTLS + 蓝牙 BLE L2CAP 免配网跨端互联套件 & 七日纸上手帐主题（官方完整版内置）**
  - 官方完整版新增 Android ↔ Windows / macOS 零服务器加密互联套件（局域网双向 mTLS + 校园网/酒店 AP 隔离下自动回退蓝牙 BLE L2CAP 近场直连，涵盖手机无线语音麦、双向剪贴板 2.0、手机拍图 OCR 直传电脑、借用电脑大模型算力、办公「仅入站」单向隔离模式与全局 VPN TUN 物理网卡旁路），并新增随星期自动换色的「七日纸上手帐」动态主题（`todayColor` 槽位）。**Windows 与 macOS 原生桌面端 v1.0 首个公测包现已在官方 QQ 群 `801143863` 开放抢先下载体验！**

### v4.0.1 ~ v4.0.2 重点回顾

- **⌨️ 原生变长顶功（逸码 / 键道 6）、Rime 方案自愈导入、九键三向手势与内置方案繁简补齐**
  - `SchemaInspector` 原生识别逸码（`yi`）及同类 1～6 码变长单字顶功方案（`PUSH_TOPUP_CODE`）；`SchemaPackageImporter` 导入桌面或 GitHub Rime `.zip` 时自动自愈缺失的 `symbols.yaml`、`essay.txt` 与外部反查依赖；雾凇全拼、九键 T9 与全部 6 种双拼统一补齐 `simplifier@traditionalize` 繁简转换，并支持九键三向手势（`↑/↓/⏱`）、剪贴板大爆炸横滑连选、Android 11+ 多账号自动填充横滑、流式 ASR 按需连接与零隐私诊断快照 v2。
- **🎯 小鹤双向 `Z` 万能键反查 & 四码 5 键底排防误切英文**
  - 小鹤音形补齐空闲态（`` `bo `` 知形查音）与组字态（`ji\`` 知音查形）长按 `Z` 万能键反查，同时严格保持符号面板及其他方案直出反引号；移除四码 5 键底排空闲单击 `⇧ Shift` 误切英文逻辑，统一通过上滑空格键 `↑` 切换中英文。官方完整版同步提供二级分类方案工具箱、全拼/九键/双拼通用模糊音（含退格重打习惯提示）、小鹤长按句号临时双拼与金融安全密码键盘避让加固。
- **🎨 主题引擎 v2.0、`.tfpack` 32 键破框皮肤与 WebDAV 加密云同步（官方完整版内置 & 创作者套件开源）**
  - 官方完整版升级主题引擎 v2.0（多层分色矢量挂件、`.tfpack` 32 键半高底座探头破框皮肤包、9 键/26 键样式对齐）、`Qwen 4B` 端侧模型调度优化、本机席位解绑，以及基于坚果云 / Alist / NAS 标准 WebDAV 的 `.tfsync` 端到端加密多设备同步（覆盖设置、热词、`.userdb` 自造词频、皮肤配列等）；创作者 CLI（`tf-theme` / `tf-dict`）与双 AI Skill 在 [`dengxuezhao/typefree-bazaar`](https://github.com/dengxuezhao/typefree-bazaar) 完全开源。

### v3.9.3 ~ v3.9.6 重点回顾

- **📥 全拼 / 双拼 / 九键通用自定义词库直装 & 零服务器无损扫码直装（`TF2:` / `TFL2:`，官方完整版）**
  - 「键盘 → 词库」支持直接导入 `.dict.yaml` / `.tsv` / `.txt` 个人或行业词表（UTF-8/GB18030 自动解码），在雾凇全拼、九键 T9 与全部 6 种双拼下共享生效；配套开源 `typefree-dict-converter` 与 `typefree-theme-designer` 双 AI Skill，支持搜狗 `.scel` 一键转码及官方完整版皮肤/2D 配列离线二维码直装。

- **😊 拼音 / 双拼 Emoji 智能提示 & 827 主流表情面板**
  - 全拼、九键与 6 种双拼在中文拼写中和上屏后联想栏自动提示匹配 Emoji（基于 7,682 条简繁中文 Unicode CLDR + 聊天词表，支持连点连发、肤色偏好记忆、Rime 分步选词前缀保护与否定前缀防误触；形码/自定义方案与密码/网址/邮箱框零打扰）；内置 Emoji 面板扩充至 827 个主流表情并新增旅行分类。
- **🎙️ 悬浮语音胶囊聊天页直出 & 后台防卡顿重构**
  - 打开微信/QQ 等聊天页无需先点输入框收起键盘即可自动弹出胶囊；独立后台线程 + 延后列表两阶段扫描杜绝大群卡顿，录音锁目标指纹防切页误写，整页密码屏蔽且绝不上传未聚焦文本。
- **🔧 三星 One UI 底部留白/透字修复 & 按键音效支持 0% 静音**
  - 动态扣减系统预留导航栏空间并加装键盘同色不透明底垫，彻底修复三星 One UI（Android 16）底部双倍留白与漏字；按键音效音量下限降至 `0%`（静音）。

### v3.9.1 亮点回顾

- **🀄 内置 6 种主流双拼 + 自动 27 键 `;` 分号排布**
  - 开箱内置 **小鹤双拼（默认）、自然码、微软双拼、搜狗双拼、智能 ABC、紫光双拼**，全部共享雾凇开源词库与中英混输词表。
  - 针对用 `;` 键打 `ing` 的微软、搜狗和紫光双拼，中文输入时第二行 `L` 右侧自动补出 `;` 键（27 键排布），切到英文自动恢复标准 26 键。
- **🎛️ 工具面板一步切方案 & 三合一「键盘调节」**
  - 点开左上角工具面板的「输入方案」，顶部直接展开快选条，一下即可在全拼、九键、6 种双拼及已导入形码方案间切换，无需跳回设置页。
  - 新增三合一「键盘调节」面板，支持边看边调 **按键高度（5 档）、底部垫高（0~56dp）与候选词字号（标准 / 大 / 特大）**；统一对齐 26 键、九键、英文与数字面板总高度，切换键盘零跳动。
- **📱 九键（T9）人体工学重排、内置表情面板与空格长按说话**
  - 加宽九键左侧符号栏、收窄右侧功能栏，中间 `3×3` 主键区更大且居中顺手；未打字时右侧直达「表情」（输入时自动变「重输」），空闲连点 `1` 键快速轮换 `， 。 @ ？ ！`。
  - 内置统一 **Emoji / 颜文字 / 符号面板**（支持长按选肤色与无痕免记录）；支持 **长按空格直接语音输入**、**0 延迟分级线性马达震动** 与 **屏幕宽度自适应字号缩放**。
- **🔐 Android 11+ 系统密码自动填充 & 词库多线路容灾加固**
  - 支持 Android 11+ 顶栏内联密码自动填充（兼容系统密码本、Bitwarden、1Password 等）。
  - 首次引导支持后台多线路加速下载完整词库，扩展词库断网失败时自动回退内置词库（修复九键断网退化为纯数字问题）；适配 OriginOS 7 / MagicOS 11 等 Android 15/16 底部地球栏内边距与 vivo/iQOO 引导选择器焦点握手。

<details>
<summary>📖 展开查看 v3.9.0 ~ v2.5.0 历史里程碑</summary>

- **v3.9.0**：纯离线智能英文 QWERTY（滑行输入、自动纠错、下一词预测）；简/英/繁完整三语界面；实测自适应图标折叠顶栏；选中划词「🔍 问 AI」键盘内解答卡与零读屏「✍️ 帮写」；本地零隐私表达洞察与 Token 可观测性。
- **v3.8.3**：完整端侧离线语音（`sherpa-onnx`）与 `llama.cpp` 本地小模型链路；雾凇全拼/小鹤双拼中英混输与离线联想；官方小鹤音形原包 `.zip` 一键导入；可选「上滑回退键清空输入框」。
- **v3.8.1 / v3.8.2**：内置虎码官方字词（`tigress`）/ 单字（`tiger`）、五笔 86、星空键道 6 一键开源预设；全新 T-Wing 图标。
- **v3.8.0**：原生九键拼音（T9 九宫格，共享雾凇开源词库、左侧音节筛选栏 + 3×4 大键数字盘）、26 键三向手势与顶部居中紧凑角标、系统大字体防扭曲保护。
- **v3.5.1**：DeepSeek 官方语音识别（`/v1/tools/asr`）单 Key 全链路闭环。
- **v3.5.0**：✍️ 帮写升级零读屏纯净创作台；🔍 顶栏动态「问 AI」键盘内安全解答卡。
- **v3.0.0**：顶栏验证码/取件码双胶囊粘贴、智能剪贴板 2.0 与大爆炸拆词。
- **v2.9.0**：键盘高度双模调节（5 档等比缩放 `STRETCH` + 5 档底部垫高 `LIFT`）。
- **v2.7.0**：集成原生 C++ `librime 1.17.0` NDK 引擎、雾凇拼音、`⊞` 4×2 快捷面板、流式边说边写（`StreamingComposer`）与无痕模式。
- **v2.6.1 / v2.5.0**：Google Gemini Live、火山豆包 SeedASR 2.0、阿里云百炼实时流式三通道语音引擎与 `1-Token` 实测测速。

</details>

---

## ✨ 生态与系统架构全景

### 1. 四端 Open-Core 生态与零服务器互联

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/diagrams/arch-ecosystem-concept-zh-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="docs/diagrams/arch-ecosystem-concept-zh-light.svg" />
    <img src="docs/diagrams/arch-ecosystem-concept-zh-light.svg" alt="TypeFree 四端 Open-Core 生态与零服务器互联全景" width="100%" />
  </picture>
</p>

### 2. Android 双引擎与 `:local_ai` 进程隔离架构

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/diagrams/arch-android-engine-zh-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="docs/diagrams/arch-android-engine-zh-light.svg" />
    <img src="docs/diagrams/arch-android-engine-zh-light.svg" alt="TypeFree Android 双引擎与进程隔离架构" width="100%" />
  </picture>
</p>

### 3. 混合 AI 路由与零信任隐私边界

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/diagrams/arch-hybrid-ai-privacy-zh-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="docs/diagrams/arch-hybrid-ai-privacy-zh-light.svg" />
    <img src="docs/diagrams/arch-hybrid-ai-privacy-zh-light.svg" alt="TypeFree 混合 AI 路由与零信任隐私边界" width="100%" />
  </picture>
</p>

> 每一项功能的详细操作步骤、26 键默认上滑/长按速查表与 `o*` 指令大全，请查阅 👉 **[《TypeFree 详细功能使用手册》](docs/features-guide.md)**。

---

## 📦 内置方案与多格式 Rime 方案导入

TypeFree 内置原生 `librime 1.17.0` + `librime-lua` 引擎，兼顾开箱即用与自由扩展：

- **开箱内置（开源词库：`rime_ice` 雾凇拼音 + 智能英文）**
  - **智能英文 QWERTY**：纯离线英文词典、滑行输入、自动纠错、下一词预测、自动大写与双击空格句号；
  - **雾凇全拼（`rime_ice`）**：26 键整句全拼，支持应用内一键 SHA-256 校验下载 58 万完整词库；
  - **九键拼音（`t9`）**：原生九宫格整句拼音（共享雾凇开源词库），自带左侧实时拼音音节筛选栏与 3×4 大键数字盘。
- **内置 6 种主流双拼方案（复用雾凇开源词库）**
  - 开箱内置 **小鹤双拼（`double_pinyin_flypy`）、自然码（`double_pinyin`）、微软双拼（`double_pinyin_mspy`）、搜狗双拼（`double_pinyin_sogou`）、智能 ABC（`double_pinyin_abc`）、紫光双拼（`double_pinyin_ziguang`）**（不含任何非开源私有词库）。
  - 针对使用 `;` 键作为韵母的微软、搜狗与紫光双拼，中文输入下自动切换 27 键（第二行补 `;`），英文模式下自动恢复 26 键。
- **应用内一键安装开源码表与集市开源方案（`键盘 → 词库管理`）**
  - **星空键道 6（`xkjd6`，GPL-3.0）**、**五笔 86（`wubi86`，LGPL-3.0）** & **虎码官方字词（`tigress`）/ 单字（`tiger`）**：纯开源版与官方完整版均内置一键校验部署（`xkjd6` 支持 `librime-lua` 与顶功输入，五笔/虎码支持四码自动顶屏）；
  - **逸码（`yi`，GPL-3.0，原生 1～6 码变长单字顶功 `PUSH_TOPUP_CODE`）**、**仓颉五代（`cangjie5`）**、**速成五代（`quick5`）**、**朙月拼音（`luna_pinyin`）** & **袖珍简化字拼音（`pinyin_simp`）**：官方完整版支持应用内一键下载部署；纯开源版（`foss-libre`）可直接从 [`typefree-bazaar/releases/tag/schemas-v1`](https://github.com/dengxuezhao/typefree-bazaar/releases/tag/schemas-v1) 下载对应 `.zip` 后通过「导入 Rime 方案包 (.zip)」安装，引擎原生识别变长顶功规则。
- **支持导入的方案与词库格式**
  - **自定义拼音词库直装（`.dict.yaml` / `.tsv` / `.txt`）**：直接挂载至共享 `cn_dicts/`，雾凇全拼、九键 T9 与全部 6 种双拼同步生效；配套 [`dengxuezhao/typefree-bazaar`](https://github.com/dengxuezhao/typefree-bazaar) `tf-dict` 支持一键转换搜狗 `.scel`、CSV/TXT 术语表与桌面 Rime 目录；
  - **完整 Rime 方案包（`.zip` 双轨自愈导入）**：同时兼容明文词库轨道与预编译二进制轨道（`build/*.table.bin`），自动容错缺失的 `symbols.yaml` / `essay.txt` / 外部反查依赖，声明 `traditionalization` 或 `simplification` 开关的方案可直接联动全局简繁切换；
  - **独立分词库挂载** & **多方案并存切换**：在工具面板或「键盘 → 方案与布局」自由切换，非对应方案的专属指令自动隔离互不干扰。
- **小鹤音形用户导入指引**
  - 为严格遵守小鹤官方版权与授权协议，本仓库与公开安装包**不包含任何小鹤音形官方私有形码码表**。
  - 请自行前往小鹤官方渠道下载合法的 **Rime 挂接包（`.zip`）**，无需解压，在 **「键盘 → 词库管理 → 导入 Rime 方案包 (.zip)」** 中直接导入即可自动启用四码顶功、5 键宽次选底排（上滑空格 `↑` 切中英）、长按 `Z` 万能键双向反查（`` `bo `` / `ji\``）、`;` 快捷符号、`o*` 指令与本地造词增强。

---

## 🚀 5 分钟快速上手

1. **安装与启用**：前往 **[官方网站](https://typefree.xuezhao.space)** 或 **[GitHub Releases](https://github.com/dengxuezhao/TypeFree/releases/latest)** 下载最新 APK（推荐完整版 `TypeFree-vX.Y.Z.apk` 或纯开源版 `TypeFree-vX.Y.Z-foss-libre.apk`），打开主应用按引导完成「启用输入法 → 切换输入法」（如需全局悬浮语音胶囊，可按需开启无障碍服务）。
2. **纯打字与端侧离线语音零 Key 可用**：智能英文、离线中文打字、26 键手势、剪贴板、计算提示与 Rime 方案导入开箱即用；在 **语音与 AI → 离线模型** 下载本地语音模型与 `Qwen 0.8B` 后，断网也能完成语音听写、口语净写与基础改写。
3. **接入云端 AI 语音与创作（可选 BYOK）**：进入 **语音与 AI → 模型与 API**，在凭证保险箱填入任一厂商 Key 并点选一键预设即可使用；支持 **⚡ 1-Token 实测测速** 自动按当前网络真实延迟排序，并可按「混合智能 / 仅离线 / 仅云端」自由路由。

### 推荐语音与模型组合对照

> 实际响应时间受设备算力、网络环境、语音时长与模型服务端排队波动影响，以下为常规短句（3–10 秒）体感参考，云端模型建议在应用内使用 **⚡ 测速** 实测。

| 使用场景 | 语音识别引擎（STT） | 润色 / 帮写 / 问 AI（LLM） | 交互方式与体感延迟参考 | 特点 |
| :--- | :--- | :--- | :--- | :--- |
| **手机端侧纯离线（零 Key）** | 本地 `SenseVoiceSmall` / 流式 `Paraformer`（`sherpa-onnx`） | 本地 `Qwen 0.8B` 净写模型（`llama.cpp`） | 手机端独立进程推理，断网可听写、净写与基础改写 | 零 API 费、数据完全不出手机 |
| **海外单 Key 流式** | Google `Gemini Live WebSocket` | `gemini-3.5-flash-lite` / `gemini-3.8-flash` | 流式边说边出字（首字通常 0.5–1.5s，受海外链路影响） | 单 Key 覆盖流式听音与创作问答 |
| **国内双阶段流式** | 阿里云百炼 / 火山豆包 `SeedASR 2.0` | `doubao-seed-2-1-lite` / `deepseek-chat` | 流式实时出草稿，松手后润色定稿（定稿通常 0.8–2s） | 国内直连稳定、边说边看反馈快 |
| **DeepSeek 单 Key** | DeepSeek 官方 `/v1/tools/asr` | `deepseek-chat` | 整段音频上传识别 + 润色（通常 1.5–3.5s，视语音长度） | 1 把 Key 通吃语音与文本，配置最简 |
| **海外非流式备选** | Groq `whisper-large-v3-turbo` | `gpt-4o-mini` / `gemini-3.5-flash-lite` | 整段音频上传识别 + 润色（通常 1–2.5s，受海外链路影响） | 识别准确度高、组合成熟 |
| **局域网全离线** | 本地 `whisper.cpp` Server | 本地 `Ollama`（如 `qwen3:8b`） | 取决于本地主机 GPU / CPU 算力 | 数据不出内网、¥0 API 成本 |

详细国内配置教程见 👉 [国内直连 API 与 DeepSeek 配置指南](docs/domestic-api-setup-guide.md)。

---

## 📚 文档导航

| 文档 | 内容说明 |
| :--- | :--- |
| [🌐 English README](README_EN.md) | Complete English documentation for TypeFree v4.0.6 |
| [📘 详细功能使用手册](docs/features-guide.md) | 全功能操作说明、4 标签导航指引、26 键手势速查表、`o*` 指令表与 FAQ |
| [🔌 国内直连 API 与 DeepSeek 配置指南](docs/domestic-api-setup-guide.md) | DeepSeek、豆包、百炼千问与硅基流动详细申请与混搭配置步骤 |
| [⚙️ GitHub 自动化与构建指南](docs/github-automation-guide.md) | CI 门禁、Release 流水线与 Issue 分诊说明 |

---

## 📦 安装包选择与版本差异（Official Full vs. FOSS Libre）

TypeFree 采用 **Open-Core（开源核心底座 + 官方增值扩展）** 模式：本仓库完整开源核心打字、离线推理、隐私脱敏与 BYOK 语音管线源码（GPL-3.0）；在 [GitHub Releases](https://github.com/dengxuezhao/TypeFree/releases/latest) 与[官方网站](https://typefree.xuezhao.space) 同时提供两款同签名安装包（可随时直接覆盖升级，保留全部词库与配置）：

- **官方完整版（`TypeFree-vX.Y.Z.apk` · 默认推荐下载）**：与官网首页下载包完全一致（基于自有著作权构建，已预先排除第三方 GPL 传染插件）。永久免费包含全部核心打字、离线听音、`Qwen 0.8B` 净写与自有 API 直连，并内置 **14 天全功能早鸟体验** 与应用内 **TypeFree Pro 永久席位激活入口**，无需重装即可原地解锁进阶特性。
- **纯开源构建版（`TypeFree-vX.Y.Z-foss-libre.apk` · 纯自由软件备选）**：100% 由本仓库公开 GPL-3.0 源码直接编译，不含任何闭源扩展或商业激活模块，专供 F-Droid 收录及纯 FOSS 环境选用。

| 能力模块 | 纯开源版 (`foss-libre`) | 官方完整版（免费基础档） | 官方完整版（Pro 一次买断席位） |
| :--- | :---: | :---: | :---: |
| 全拼 / 双拼 / 九键 T9 / 音形码表 / 智能英文 QWERTY | ✅ 永久免费 | ✅ 永久免费 | ✅ 永久免费 |
| 全部 8 款开源离线语音识别 + `Qwen 0.8B` 端侧离线净写 | ✅ 永久免费 | ✅ 永久免费 | ✅ 永久免费 |
| 自有 API Key（BYOK）无限次流式语音、帮写、划词问 AI、耗时瀑布图 | ✅ 永久免费 | ✅ 永久免费 | ✅ 永久免费 |
| 近 7 天零隐私表达洞察统计 + 曜石黑手账海报 | ✅ 永久免费 | ✅ 永久免费 | ✅ 永久免费 |
| 场景回复建议助手、军师记忆 v3 与脱敏截图理解（已实现） | — | 🎁 新装 14 天畅玩 + 30 次赠送 | ✅ 无限次永久解锁 |
| `Qwen 2B / 4B` 端侧微调大模型在线一键直下（已实现） | —（支持手动导入 `.gguf`） | 🎁 新装 14 天畅玩 | ✅ 永久解锁 |
| 主题引擎 v2.0、`.tfpack` 32 键破框皮肤与长周期洞察热力图（已实现） | — | 🎁 新装 14 天畅玩 + 每日试戴 | ✅ 永久解锁 |
| WebDAV（`.tfsync`）端到端加密多设备云同步与本机席位解绑（已实现） | — | — | ✅ 永久解锁 |
| Android ↔ Windows / macOS 跨端互联（局域网 mTLS + 蓝牙 BLE 无线麦 / 剪贴板 / 拍图 OCR）与原生桌面端 v1.0 | — | 🎁 新装 14 天畅玩 | ✅ 多设备席位跨 Android / macOS / Windows 直接混绑通用（**双端首个公测包已在 QQ 群 `801143863` 开放体验，v1.0 正式版即将发布**） |

> 详细席位阶梯说明与公测共建免费领码通道见：[typefree.xuezhao.space/pro.html](https://typefree.xuezhao.space/pro.html)。

---

## 💻 源码编译与测试

项目采用多模块结构（`:core` 纯 JVM 引擎层 + `:rime` C++ NDK 层 + `:localai-native` `llama.cpp` JNI 层 + `:app` Android UI 与服务层）：

```bash
# 1. 克隆仓库
git clone https://github.com/dengxuezhao/TypeFree.git
cd TypeFree

# 2. 拉取并校验上游 librime 1.17.0 C++ 依赖源码（首次编译需要）
bash rime/src/main/cpp/fetch_librime_deps.sh

# 3. 拉取并校验端侧离线 AI 依赖（sherpa-onnx AAR 与 llama.cpp 锁定提交，首次编译需要）
bash scripts/fetch_offline_deps.sh

# 4. 运行核心层与 Android 单元测试
./gradlew :core:test :app:testStandardDebugUnitTest

# 5. 编译开源标准版 Debug / Release APK
./gradlew :app:assembleStandardDebug
./gradlew :app:assembleStandardRelease
# 输出路径: app/build/outputs/apk/standard/release/
```

> **版权与合规说明**：本仓库与公开安装包严格遵循 GPL-3.0 协议，仅包含开源词表（雾凇拼音、星空键道 6、五笔 86、虎码预设、开源英文词典）及复用开源词库的社区双拼键位映射，不含任何受限私有商业/EULA 码表资产，并通过 `.gitignore` 与 CI 门禁持续防误提交。用户可在应用内「键盘 → 词库管理」自由导入个人合法获取的第三方官方 Rime 方案包。

---

## 🔒 隐私声明

1. **零中心服务器**：不收集用户输入内容、无埋点统计、无广告 SDK、无第三方追踪器。
2. **端侧离线与直连个人端点**：启用离线模型后，语音识别与端侧小模型推理完全在本地独立 `:local_ai` 进程完成，音频与文本不出设备；使用云端模型时，请求仅直连用户在本地填写的 API 服务地址或自建内网服务。
3. **零读屏创作与端侧脱敏引擎**：**✍️ 帮写** 与 **🔍 问AI** 全程零读屏、零截屏；内置端侧隐私脱敏引擎（`LocalPiiRedactor`），支持身份证、银行卡、密钥与口令本地识别防护。
4. **无痕与敏感界面熔断**：密码框、支付及银行应用自动禁用悬浮球、词频学习与统计记录；本地 API 凭证采用 Android Keystore + AES-GCM（`SecretVault` / `EncryptedSharedPreferences`）加密存储。

---

## 📄 开源许可证与反馈

本项目基于 **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)** 开源。

- **GitHub 反馈与贡献**：欢迎通过 [GitHub Issues](https://github.com/dengxuezhao/TypeFree/issues) 提交缺陷报告与功能建议，或直接发起 Pull Request。
- **QQ 反馈交流群**：功能建议、日常使用交流或 Bug 反馈，欢迎加入 **TypeFree输入法反馈群**（QQ 群号：`801143863`）。
- **社区认可与致谢**：本项目认可并支持 [LINUX DO](https://linux.do/) 社区的开源分享精神，感谢社区为独立开发者提供技术交流与开源项目展示平台。
