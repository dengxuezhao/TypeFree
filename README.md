<p align="center">
  <b>🇨🇳 简体中文</b> · <a href="README_EN.md"><b>🌐 English README</b></a>
</p>

<h1 align="center">TypeFree（灵言输入法）</h1>

<p align="center">
  <img src="docs/logo.svg" width="96" height="96" alt="TypeFree Logo" />
</p>

<p align="center">
  <b>把中文与形码打字体验打磨到位，再把剪贴板、手机电脑直连、客制化手感与免月租 AI 装进同一个本地输入法。</b><br/>
  原生支持 <b>Android · Windows · macOS</b> · 无中心服务器 · 无打字上传 · 无广告埋点 · 核心永久免费（Pro 一次买断，拒绝订阅）
</p>

<p align="center">
  <a href="https://github.com/dengxuezhao/TypeFree/releases/latest"><img src="https://img.shields.io/badge/Release-v4.1.4-10B981?style=flat-square&logo=github" alt="Release v4.1.4" /></a>
  <a href="https://play.google.com/store/apps/details?id=com.typefree.ime"><img src="https://img.shields.io/badge/Google_Play-TypeFree-34A853?style=flat-square&logo=google-play&logoColor=white" alt="Get it on Google Play" /></a>
  <a href="https://typefree.xuezhao.space/?lang=zh"><img src="https://img.shields.io/badge/Website-typefree.xuezhao.space-0EA5E9?style=flat-square" alt="Website" /></a>
  <img src="https://img.shields.io/badge/Platforms-Android_%7C_Windows_%7C_macOS-6366F1?style=flat-square" alt="Platforms" />
  <img src="https://img.shields.io/badge/Privacy-Zero_Server_%C2%B7_Zero_Telemetry-F59E0B?style=flat-square" alt="Zero Telemetry" />
  <a href="https://discord.gg/4GwE7Rk4uZ"><img src="https://img.shields.io/badge/Discord-Join_Community-5865F2?style=flat-square&logo=discord&logoColor=white" alt="Discord" /></a>
  <img src="https://img.shields.io/badge/License-GPL_v3.0-blue?style=flat-square" alt="GPL-3.0" />
</p>

<p align="center">
  <a href="https://typefree.xuezhao.space/?lang=zh"><b>⬇️ 官网三端下载</b></a> ·
  <a href="https://play.google.com/store/apps/details?id=com.typefree.ime"><b>▶ Google Play</b></a> ·
  <a href="https://github.com/dengxuezhao/TypeFree/releases/latest"><b>📦 GitHub Release (APK)</b></a> ·
  <a href="docs/features-guide.md"><b>📘 手机使用手册</b></a> ·
  <a href="https://typefree.xuezhao.space/docs/desktop/"><b>🖥️ 电脑版指南</b></a> ·
  <a href="docs/hidden-tricks-and-shortcuts-guide.md"><b>✨ 隐藏效率技巧</b></a> ·
  <a href="https://typefree.xuezhao.space/pro.html?lang=zh"><b>💎 免费与 Pro 对比</b></a> ·
  <b>QQ 群：<code>801143863</code></b>
</p>

### ⚡ 一眼看懂 TypeFree 有什么

- **⌨️ 免写 YAML 的全方案中文与形码底座**：原生 C++ `librime` + 智能英文双引擎。开箱自带全拼、原生九键 T9、6 套双拼，一键加装 **五笔 86 / 虎码 / 星空键道 6 / 仓颉**，支持直接导入 **小鹤音形** 等 `.zip` 方案包与明文词表热加载；内置本地神经整句重排、邻键按偏自动救回、**选错词 15 秒一键撤回恢复原编码重选**。
- **🛠️ 老手爱不释手的盲打效率机关**：全方案 `;` 快符（成对括号自动居中、空括号一次退格双删、`;mq` 秒出 `①`–`⑩`）、`/` 动态模板与前后 10 年日期农历漫游、`/fi` 剪贴板反查生僻字拆码、打字顺手敲 `125*8=` 自动算账、大写人民币转换、`u` 笔画/`uU` 偏旁拆字查读音、拼音反引号形码筛字与形码反引号通配符查码。
- **📋 智能剪贴板 2.0 与桌面悬浮便签**：200 条图文历史（单条 `6,000` 字完整保留代码/YAML 首尾缩进）、短信验证码与取件码顶栏胶囊一键贴、**「大爆炸」拆词自由划选组合**，电脑端支持把常用条目钉成**桌面悬浮置顶贴纸**。
- **📱 全形态屏幕适配 & 客制化轴音皮肤**：折叠屏/平板 `600dp` 宽窄双配列（展开自动切分体键盘）、外接物理键盘 `44dp` 单行候选条、零悬浮窗权限拖拽小键盘与**横屏游戏键盘**；内置 **25 套跨端皮肤**（含 `.tfpack` 动态音效包）、**5 款实时合成机械轴体音**、拖边线无级调高度与手机 2D 自由改键。
- **🔗 手机 ↔ Win / Mac 点对点直连 & 加密云同步**：同一 Wi‑Fi 或无网蓝牙扫码直连（零服务器中转）——**手机直接充当台式机无线麦克风**、双向图文剪贴板、手机拍文档自动 OCR 打进电脑光标、办公电脑“只进不出”单向锁；词库、置顶词与 `<= 512 KB` 自定义拼音词表支持经自有 WebDAV（`.tfsync`）端到端加密同步与历史快照回滚。
- **🤖 免月租离线语音、键盘内问 AI 与 ✦ 回复军师**：飞行模式可免费跑本机离线语音识别与口语去口水词（60 秒内改错一次自动记入热词，与打字词库互通），或填自己的 API Key `0.3s` 实时流式听写（附跨应用悬浮语音球）；键盘内可直接呼出不误发的 **🔍 问 AI 卡片**，以及按需本地打码脱敏读屏、结合联系人关系生成高情商草稿的 **✦ Jev 军师**。

<table>
  <tr>
    <td align="center" width="25%">
      <img src="docs/screenshots/keyboard-26key.webp" alt="原生 Rime 全方案打字与神经整句重排" width="100%" /><br/>
      <sub><b>全方案盲打 · 神经重排与邻键救回</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/theme-bazaar.webp" alt="机械轴音效、25 套皮肤与 2D 自由配列" width="100%" /><br/>
      <sub><b>机械轴音 · 25 套皮肤与 2D 自由改键</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/offline-ai.webp" alt="本地离线引擎与零出网隐私锁" width="100%" /><br/>
      <sub><b>零服务器 · 飞行模式可用本地引擎</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="docs/screenshots/voice-dictation.webp" alt="跨端语音协同、问 AI 与军师助手" width="100%" /><br/>
      <sub><b>键盘内问 AI · ✦ 军师与流式语音</b></sub>
    </td>
  </tr>
</table>

---

## ⬇️ 三端下载与 3 分钟上手

| 平台 | 下载入口 | 系统要求与说明 |
| :--- | :--- | :--- |
| **Android 手机 / 平板** | [官方网站高速直连](https://typefree.xuezhao.space/?lang=zh) · [Google Play](https://play.google.com/store/apps/details?id=com.typefree.ime) · [GitHub Releases](https://github.com/dengxuezhao/TypeFree/releases/latest) | Android 8.0+；日常打字、效率工具、离线语音与自带 Key 永久免费（新装赠 14 天跨端 Pro 体验） |
| **macOS 电脑** | [官方网站下载 `.dmg`](https://typefree.xuezhao.space/?lang=zh) | Apple Silicon（M1–M4）、macOS 14.0+；通过 Apple 官方公证，双击内置向导一键安装或升级 |
| **Windows 电脑** | [官方网站下载 `Setup.exe`](https://typefree.xuezhao.space/?lang=zh) | Windows 10 / 11（64 位 `x64`）；一键自动注册 64/32 位原生 TSF 输入法（亦提供免安装便携包） |

1. **装好就能爽快盲打**：跟随 3 步向导启用键盘，选定全拼、九键、双拼或一键安装五笔/虎码（也可导入自己的 `.zip` 方案包），全部输入功能离线即用。
2. **手机电脑扫码互通（可选）**：电脑端打开 `手机互联` 显示二维码，手机端扫码即可共享剪贴板、词库配置与无线麦克风（各设备各自的皮肤和输入方案互不顶掉）。
3. **开启本地或自有 Key AI（可选，零月租）**：想断网免费用语音可在 `本机离线引擎` 一键下载 `SenseVoiceSmall + Qwen 0.8B`；想用云端大模型可在 `模型与 API` 填入自己的 Key（自动拉取并匹配推荐模型，无中间商加价）：

<details>
<summary>🔌 展开查看推荐的离线 / 云端 API 模型搭配表（含零充值领国内免费额度教程）</summary>

| 你的使用偏好 | 听音识别（一阶段） | 文本处理 / 问 AI / 军师（二阶段） | 实际体验 |
| :--- | :--- | :--- | :--- |
| **完全免费、数据不出本机** | 本机 `SenseVoiceSmall` / `Paraformer` | 本机 `Qwen 0.8B`（免费） | `¥0` 接口费，飞行模式可用 |
| **国内 1 把 Key 实时全能** | 阿里云百炼 `paraformer-realtime-v2` | 通义千问 `qwen-turbo-latest` | 单 `sk-` Key 搞定流式听写与识图军师 |
| **口语高准度 + DeepSeek 文笔** | 火山豆包 `SeedASR 2.0`（或本机离线听音） | DeepSeek `deepseek-chat` | 边说边出字（或零语音上传）+ 自然书面表达 |
| **DeepSeek 最简 1 把 Key** | DeepSeek `/v1/tools/asr` | DeepSeek `deepseek-chat` | 只填 1 把 DeepSeek Key 通吃语音与键盘 AI |
| **海外 1 把 Key 实时流式** | Google `Gemini Live WebSocket` | `gemini-3.5-flash-lite` | 单 Key 实时双向流式 + 多模态支持 |

> 没有 Key？查看 **[零充值领取国内免费 API 额度与手把手配置指南（硅基流动 / 百炼 / 智谱免费模型）](docs/domestic-api-setup-guide.md)**。

</details>

---

## 💡 为什么要做 TypeFree？

挑主力输入法时，大多数人一直卡在三个遗憾里：
- **主流商业输入法**词库和周边工具齐全，但代价是打字记录上云、个性化广告与臃肿后台；
- **传统开源 Rime 客户端**干净自由、对双拼与形码友好，但手改 YAML 门槛高，缺少好用的九键、剪贴板分词、跨端协同和现代 AI 工具；
- **新兴 AI 键盘**只盯着语音卖 `¥60–¥100/月` 的订阅费，平时正经打字的手感、词库与码表支持却往往很粗糙。

TypeFree 从第一天起就先做一款**每天敲几千字都顺手的主力输入法**，再把跨端互联、客制化手感与不收月租的本地/自有 Key AI 做成原生内建能力。

---

## 🔍 核心能力细看

### 1. ⌨️ 打字底座：全拼、九键、双拼、形码与英文都不将就
- **整句更准、手滑能救**：内置 15.3 万精选中文词库（可按需一键扩充 58 万完整雾凇词库、腾讯词向量与 41448 大字集，生僻字分层不霸屏）、8 万高频多字短语表与 `7.6 MB` 本地 INT8 神经整句重排模型，单键响应 `< 12 ms`；全拼/双拼具备实时键帽触点几何 + 音系双层纠错，按偏邻键不用退格重打；超长句自动滑窗锁定稳定前文，点击拼音串即可把光标移回中间改字。
- **重度形码与双拼玩家友好**：五笔 86、虎码、星空键道 6、一码、仓颉五代一键安装，合法小鹤音形 `.zip` 方案包一键挂接（支持 `o*` 快捷指令、四码空码逆切分、连续置顶调序、累计打满 3 次防脏词自动造词，手机文件管理器或电脑编辑器保存明文词表 1 秒热生效）；6 套双拼支持切换“显示双拼原码 / 展开全拼”与反引号辅助码一秒筛同音字。
- **真正好用的中英混输与英文引擎**：内置 2.9 万带词频英文主表（保留 `GitHub`、`TypeScript`、`macOS` 原生大小写），支持手指滑行输入、空格后下一词联想、`1-edit` 邻键/换位容错、`做PPT` / `连WiFi` / `调API` 等混输词表、可选中英数字间自动补空格（「盘古之白」）及中文态 `CapsLock` 大写直出。

### 2. 🛠️ 效率百宝箱：少切面板、少摸鼠标的快捷机关
- **`;` 快符、成对括号与 15 秒反悔重选**：26 键上滑字母直接出标点/成对括号并把光标停在正中间，光标在紧邻空括号/引号中间按一次退格同时删两侧；空码敲 `;` 盲打符号与圆圈数字 `①`–`⑩`；刚按空格发现选错重码词，**15 秒内手机退格键上滑（电脑按 `Ctrl + Backspace` / `⌃⌫`）即可撤回已上屏错词并恢复刚才的拼音/编码重选**。
- **`/` 动态模板、查拆码与免开计算器**：空码敲 `/` 呼出快捷菜单——`/rq` 输出日期星期农历（未上屏前按 `-`/`=` 可在前后 ±10 年逐天翻查）、`/fi` 一键反查剪贴板生僻字拆码，个人常用语支持 `{{date}}`、`{{clipboard}}`、`{{cursor}}` 光标定位与语音暗号展开；输入框敲 `125*8=` 自动算出结果，电脑空码按单引号 `'1234.56`（手机拼音 `v1234.56`）秒转财务大写人民币，不会读的字敲 `uUhuohuo`（火+火）直接拆偏旁查字注音，还支持 `@` 邮箱后缀与网址无打扰触发补全。
- **剪贴板 2.0**：支持 200 条图文记录、`6,000` 字保缩进粘贴、短信验证码/取件码胶囊提取、**大爆炸分词自由圈选**，以及 macOS / Windows **桌面悬浮置顶贴纸卡片**。

### 3. 📱 跨设备与多形态硬件：折叠屏、外接键盘、游戏悬浮与点对点互联
- **多形态屏幕与外设自适应**：Android 按 `600dp` 宽度自动切换窄屏与折叠屏/平板宽屏独立配列（支持左右分体人体工学键盘与九键左右停靠），连上蓝牙/磁吸物理键盘自动变为 `44dp` 单行候选条；内置免申请系统悬浮窗权限的原生拖拽小键盘与**横屏游戏悬浮键盘**；电脑端提供不抢焦点的原生候选窗与光标旁轻量中/英状态微浮标。
- **手机 ↔ Windows / macOS 零服务器互联**：局域网双向 mTLS 扫码配对（Wi‑Fi 隔离或断网自动切蓝牙 BLE），支持台式机快捷键唤起**手机充当电脑无线麦克风**、双向图文剪贴板、手机拍照识字直传电脑光标与办公电脑“只进不出”单向隔离锁。
- **防误删端到端加密云同步**：通过你自己的坚果云 / Nextcloud / NAS WebDAV（`.tfsync` 本地加密）同步个人置顶词、自造词、常用语、API 密钥库与 `<= 512 KB` 自定义拼音词表，自动保留历史快照供一键回滚，且手机与电脑各自的皮肤和输入方案独立不互顶。

### 4. 🎨 客制化手感 & 🤖 克制好用的键盘内 AI
- **外观、轴音与键位工坊**：集市提供 25 套跨端皮肤（含动态立绘与多轨音效 `.tfpack` 包）、5 款 `44.1kHz` 实时合成机械轴体音（麻将音、青轴、静电容、带铜铃老式打字机、水滴音）、三档震感、微信式拖边线调键盘高矮垫高、手机 2D 自由坐标改键与离线二维码分享（配套 CLI 与搜狗 `.scel` 词库转换工具开源于 [`dengxuezhao/typefree-bazaar`](https://github.com/dengxuezhao/typefree-bazaar)）。
- **键盘内 AI 与语音（按需开启，绝不越界）**：
  - **🔍 顶栏问 AI**：答案显示在键盘内部卡片，绝不误发到聊天群，看完一键清空或引用；
  - **✦ Jev 回复军师**：平时绝不后台读屏，仅点击瞬间读取当前可见对话并在本机自动打码隐去手机号/身份证/银行卡/邮箱，结合联系人关系备注生成多风格回复草稿（绝不自动点发送）；
  - **✍️ 帮写、选中改写与免月租语音**：支持本机免费离线听写净写或自有 Key `0.3s` 流式听写、上滑麦克风实时外语快译、语音改错 60 秒自动记入热词，以及免切键盘的跨应用悬浮语音球。

---

## 🆕 `v4.1.4` 本次更新速览

- **整句重排与词库**：三端内置 `7.6 MB` 本地 INT8 神经整句重排模型（`TFNR-LT`）与 8 万高频多字短语表，重构低延迟扁平束搜索解码器，可在词库设置页查看实时启用状态。
- **双层纠错与超长句滑窗**：新增全拼/双拼键帽触点与音系双层纠错、九键扩展词极速索引及全拼/双拼/九键超长句滑窗前缀冻结，统一 8 份职场中英混输词表。
- **标点与词表同步**：全方案统一 `;` 快符引导与空成对括号/引号单次退格双删；`<= 512 KB` 自定义拼音词表（`user_*.dict.yaml`）纳入 `.tfsync` 跨端加密同步。
- **手机与桌面体验打磨**：Android 新增横屏游戏悬浮键盘、优化自由小窗贴底键盘布局、剪贴板升至 `6,000` 字并完整保留代码缩进；macOS 与 Windows 新增光标旁中/英微浮标、模型列表一键拉取自动匹配，并恢复中文态 `CapsLock` 大写直出。

> 完整历史版本记录（`v2.5.0 – v4.1.4`）请见 👉 **[CHANGELOG.md](CHANGELOG.md)**。

---

## 📦 永久免费版与 Pro 一次买断（Open-Core）

**日常打字、全部码表与盲打效率工具、智能剪贴板、本机离线语音及自带 API Key 在 Android、Windows、macOS 三端均永久免费。** 新装额外赠送 **14 天全功能 Pro 与手机电脑互联体验**，到期后自动回到永久免费基础版，绝不锁死键盘或限制打字。

| 功能范围 | 永久免费基础版（手机 + Win + Mac） | Pro 一次买断（多设备席位通用） |
| :--- | :---: | :---: |
| 全拼 / 双拼 / 九键 T9 / 五笔虎码 / 导入 `.zip` 方案 / 智能英文 | ✅ 永久免费 | ✅ 永久免费 |
| `;` 快符 / `/` 动态模板 / 计算器 / 拆字反查 / 200 条大爆炸剪贴板 | ✅ 永久免费 | ✅ 永久免费 |
| 内置神经整句重排 + 8 款离线语音识别 + `Qwen 0.8B` 离线净写 | ✅ 永久免费 | ✅ 永久免费 |
| 自带 API Key（`0.3s` 流式听写 / 问 AI / 帮写 / 改写）+ 近 7 天统计 | ✅ 永久免费 | ✅ 永久免费 |
| ✦ Jev 军师（按需本地脱敏读屏，生成高情商回复草稿与关系记忆） | 🎁 14 天体验 + 赠 30 次 | ✅ 不限次数永久解锁 |
| `Qwen 2B / 4B` 进阶本地模型 + 折叠屏分体配列 / 2D 皮肤工坊 + 年度统计 | 🎁 14 天体验 | ✅ 永久解锁 |
| 手机 ↔ 电脑点对点互联（无线语音麦 / 双向剪贴板 / 拍图识字 / 蓝牙通道） | 🎁 14 天体验 | ✅ 多机通用（手机与电脑各占 1 席） |
| 自有 WebDAV（`.tfsync`）端到端加密云同步 & 邮箱免密自助换机解绑 | — | ✅ 永久解锁 |

> 💎 **一次买断，终身使用（零订阅）**：**1 台设备 `¥48`** · **3 台跨端主力版 ⭐ `¥98`** · **5 台多机版 `¥148`**（支持绑定邮箱免密恢复、随时自助解绑换机与补差升级）→ **[查看详情与社区共创领码活动](https://typefree.xuezhao.space/pro.html?lang=zh)**。

---

## 📚 使用指南按需速查

| 你想解决什么问题？ | 直接看这篇 |
| :--- | :--- |
| 📱 **手机怎么调键盘高度、导入小鹤音形/五笔方案、开启悬浮语音球？** | [📘 Android 手机端使用手册](docs/features-guide.md) |
| 🖥️ **Mac / Windows 怎么安装授权、查全局快捷键、连手机、干净卸载？** | [🖥️ macOS & Windows 桌面端使用与排障指南](https://typefree.xuezhao.space/docs/desktop/) |
| ✨ **怎么一秒打 `①`–`⑩`、大写金额、前后 10 年查日期、通配符查字、15 秒撤回重选？** | [✨ 实用小功能与隐藏技巧大全](docs/hidden-tricks-and-shortcuts-guide.md) |
| 🔌 **没有 Key 怎么零充值领国内免费云端额度？怎么配 DeepSeek、百炼、豆包？** | [🔌 国内直连 API 与免费额度手把手指南](docs/domestic-api-setup-guide.md) |
| 🎨 **怎么换机械轴音效、改 2D 配列、用 AI 生成专属皮肤或转搜狗词库？** | [🎨 个性化定制指南与 AI 提示词示例](https://typefree.xuezhao.space/docs/custom/) |
| 🌐 **Looking for English documentation & global BYOK setup?** | [🌐 English README](README_EN.md) · [BYOK API Guide](docs/api-setup-guide_EN.md) |

---

## 🏗️ 系统架构与开源编译

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/diagrams/arch-ecosystem-concept-zh-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="docs/diagrams/arch-ecosystem-concept-zh-light.svg" />
    <img src="docs/diagrams/arch-ecosystem-concept-zh-light.svg" alt="TypeFree Open-Core 生态与零服务器互联全景" width="100%" />
  </picture>
</p>

<details>
<summary>📐 展开查看 Android 双引擎进程隔离与混合 AI 隐私路由架构图</summary>

#### Android 双引擎与 `:local_ai` 进程隔离
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/diagrams/arch-android-engine-zh-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="docs/diagrams/arch-android-engine-zh-light.svg" />
    <img src="docs/diagrams/arch-android-engine-zh-light.svg" alt="TypeFree Android 双引擎与进程隔离架构" width="100%" />
  </picture>
</p>

#### 混合 AI 路由与零信任隐私边界
<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/diagrams/arch-hybrid-ai-privacy-zh-dark.svg" />
    <source media="(prefers-color-scheme: light)" srcset="docs/diagrams/arch-hybrid-ai-privacy-zh-light.svg" />
    <img src="docs/diagrams/arch-hybrid-ai-privacy-zh-light.svg" alt="TypeFree 混合 AI 路由与零信任隐私边界" width="100%" />
  </picture>
</p>

</details>

<details>
<summary>💻 展开查看开源核心与 Android 基础版源码编译命令</summary>

```bash
git clone https://github.com/dengxuezhao/TypeFree.git
cd TypeFree
bash rime/src/main/cpp/fetch_librime_deps.sh
bash scripts/fetch_offline_deps.sh
./gradlew :core:test :app:testStandardDebugUnitTest
./gradlew :app:assembleStandardDebug
```

</details>

---

## 🔒 隐私底线与社区交流

- **零中心服务器与零埋点**：无广告 SDK、无第三方统计追踪；离线推理运行于独立隔离进程，自带 API 直连你选定的服务商官方接口；遇到密码框与银行支付界面自动停用剪贴板记录与悬浮球；API Key 经系统硬件密钥库加密保存，内置开源端侧脱敏引擎 `LocalPiiRedactor`。
- **开源许可**：本仓库开源代码基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 发布。
- **反馈与交流**：[GitHub Issues](https://github.com/dengxuezhao/TypeFree/issues) · [GitHub Discussions](https://github.com/dengxuezhao/TypeFree/discussions) · QQ 交流群 **`801143863`** · [Discord 社区](https://discord.gg/4GwE7Rk4uZ) · 特别致谢 [LINUX DO](https://linux.do/) 社区伙伴的支持与共创。
