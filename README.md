# AI私人助理（Android App）

**说一遍今天谈的事 → 自动转文字 → 自动归档成「对象 / 记录 / 待办」→ 到点闹钟提醒，还能一键加进手机日历。** 不填表单、不选分类，说完就有。

- 代码仓库：https://github.com/manchuyi0319/pocket-assistant
- 安装包：到本仓库 Releases 下载 `assistant-vX.Y.Z.apk`，在手机浏览器里点开下载的 APK 安装（首次要允许「安装未知应用」）。
- 数据只存在手机本地（App 私有存储），不需要服务器、不需要登录。
- 语音识别与整理走 DeepSeek API（用户自己的 API Key，按量计费）。
- 本仓库源码**不含任何个人 / 业务数据，也不内置任何示例记录**：装好就是空的，只带界面、品牌 LOGO 和一份操作说明书。

## 界面

- **宣纸风格**：米黄宣纸底 + 纸纹、墨色正文、宋体标题、朱砂印章点缀；主按钮靛墨蓝，说话圆钮做成朱红印章。
- **LOGO**：`assets/logo-source.png`（用户提供的 AI 私人助理 LOGO）→ `tools/make_icons.py` 生成各密度桌面图标、自适应图标前景、启动页（宣纸底 + LOGO），并产出 `assets/logo-datauri.txt` 供页面内嵌。
- **首次安装引导**（4 步，约 1 分钟）：欢迎 → 填 DeepSeek API Key（可当场「测试并继续」/ 跳过）→ 允许麦克风 → 通知与精确闹钟 → 怎么用。**可左右滑动翻页、点底部圆点跳步**，也可点按钮前进/上一步；完成后写入标记，不再自动弹出；设置 →「新手引导」可重看。
- **操作说明书**：设置 →「操作说明书」，10 节折叠面板（它是什么 / 第一次使用 / 怎么记 / 待办闹钟 / 手机日历 / 档案汇总 / 备份换机 / 费用隐私 / 常见问题 / 更新）。

## 怎么用

1. 首次打开跟着引导走；或右上角齿轮 → 填 DeepSeek API Key →「保存设置」→「测试连接」看到"正常"即可。
2. 首页点朱红圆钮开始说话，说完再点一下（或侧滑返回也能结束录音）。App 会：
   - 用 DeepSeek ASR 把录音转成文字（每段最多 110 秒，自动分段；单次最长时长可在设置里选 1 / 2 / 3 / 5 / 10 分钟，默认 5 分钟）；
   - 用 `deepseek-flash` 把口语整理成结构化内容（对象 / 通道 / 标题 / 要点 / 待办）；
   - 自动建新档案或归到已有对象（简称和全称会归成同一个，例如「餐饮协会」和「市餐饮行业协会」），并弹出「已归档」结果页。
3. 麦克风权限第一次点圆钮时由系统弹框申请；点过拒绝的，App 会弹出引导层，可「重新授权」或「去系统设置」。
4. 不想说就用「打字 / 粘贴」框：输入或粘贴文字，点「整理归档」。
5. 设置里可关掉「转完直接整理」，改成先停在文字框、核对后再点整理。

## 到点闹钟 & 手机日历

- **待办闹钟**：待办填了「截止日期」就自动排闹钟；「提醒时间」不填就用「默认提醒时间」（默认 09:00，设置可改）。到点弹出高优先级通知并响铃振动，点通知直接进 App。改时间、勾完成、删待办都会自动重排或撤掉；手机重启后自动重排。
- **权限**：Android 13+ 第一次保存带日期的待办时会问通知权限；没给的话首页顶部有横幅，设置 →「提醒」里也能一键开启并查看状态。Android 12+ 还需要「闹钟和提醒」（精确闹钟）权限，首页和设置都会提示并跳系统设置。
- **加入手机日历**：待办弹层的「把这件待办加进手机日历」、记录弹层的「把这天加进手机日历」，会打开系统日历并预填标题、时间、备注，在系统日历里点保存才写入（不需要给 App 日历读写权限）。
- **返回手势**：手机左右边缘侧滑 / 返回键逐级返回：引导里回上一步 → 关弹层 → 档案详情回列表 → 其他页签回「记」→ 首页最顶层再按一次才退出。录音中侧滑 = 结束录音；转写 / 整理中不退出。实现：`AndroidManifest` 开 `enableOnBackInvokedCallback="true"`（Android 15/16 预测式返回必须），`MainActivity` 的 `OnBackPressedCallback` 把返回交给页面 `window.__paBack()`；页面处理不了时由页面调 `PaNative.exitApp()` 明确退出，原生不再自行判断。

## 检查更新与签名（重要）

- App 启动时自动查 GitHub 最新 Release；有新版本时首页顶部出现「发现新版本 vX.Y.Z · 点此下载安装」，设置里也有「检查更新」。
- 下载后到通知栏 /「下载」里点开安装，**直接覆盖，数据保留**。
- **签名已固定**：`android/app/build.gradle` 里显式配置了 `signingConfigs.debug`，固定使用仓库内的 `android/debug.keystore`（证书 SHA-256 `F3:47:8C:E0:37:57…`，密码 `android`，公开无保密价值）。在此之前（v0.1.0 ~ v0.2.0）没写这段配置，CI 每次用临时 debug keystore 签名，导致新版本覆盖安装报「应用未安装 / 需先卸载旧版本」，卸载又清空数据。
- **从 0.2.0 或更早版本升 0.3.0 的最后一次**：旧签名和新签名不同，这一次仍必须先卸载旧版。顺序：旧版「设置 → 存成文件」备份 → 卸载旧版 → 安装 0.3.0 → 设置 →「从文件导入」恢复数据 → 重填一次 API Key（备份里不含 Key）。**从 0.3.0 起**所有版本都用同一签名，后续更新直接覆盖安装，不再需要卸载。
- Android 不允许第三方 App 静默装包，所以做不到桌面端那种全自动无感更新。

## 设置项（可调的都在这）

| 分组 | 项 |
|---|---|
| 连接到 DeepSeek | API Key（显示/隐藏）、整理模型（deepseek-flash / deepseek-v4-pro）、测试连接、保存 |
| 提醒（闹钟） | 默认提醒时间（HH:MM）、通知权限状态 + 开启、精确闹钟状态 + 去开启 |
| 录音与整理 | 单次最长录音（1/2/3/5/10 分钟）、转完直接整理或先停在文字框、新待办默认负责人 |
| 显示 | 字号（标准 / 偏大） |
| 备份与数据 | 复制备份、存成文件、从文件导入、粘贴 JSON 导入、清空全部数据 |
| 帮助 | 操作说明书、新手引导 |
| 关于 | 版本号、检查更新 |

## 备份与恢复

- **存成文件**：原生写入手机「下载/AI私人助理/AI私人助理-备份-YYYY-MM-DD.json」（Android 10+ 走 MediaStore，不需要存储权限；低版本落到 App 外部下载目录）。卸载 App 不会删这个文件。
- **从文件导入**：系统文件选择器选 json → 回填到导入框 →「导入并覆盖」。
- **复制备份 / 粘贴 JSON 导入**：把 JSON 粘到微信收藏 / 备忘录保存，换机再粘贴回来。
- 备份包含全部记录/档案/待办和偏好设置（模型、默认提醒时间、最长录音、自动整理、默认负责人、字号），**不含 API Key**；导入后 Key 保留/需重填。

## 费用（按量，2026-12 官网价）

- 语音识别 ASR：约 ¥0.39 / 小时音频（限时 5 折价，刊例价 ¥0.78）。
- 整理：`deepseek-flash`，输入约 ¥1~2 / 百万 tokens、输出约 ¥4~8 / 百万 tokens（空闲时段半价）。整理一条 2~3 分钟的语音大约几分钱以内。
- 充 10 元可以用很久。所有调用从你自己的 DeepSeek 账户扣。

## 隐私

- API Key 只存在手机本地 App 存储里，不在代码里，也不进备份文件；仓库里没有任何密钥。
- 录音和文字只在整理时发到 `api.deepseek.com`；除此之外没有第三方。
- 仓库只放代码与品牌素材，不含任何业务数据或示例内容。

## 技术栈

- 界面：`www/index.html`，单文件原生 HTML/CSS/JS，无框架、无外链资源（LOGO 以 data URI 内嵌）。
- 壳：Capacitor 8（Android WebView）。
- 原生：`PaNativePlugin.java`（原生录音、权限状态/申请、闹钟排期、日历 Intent、跳系统设置、备份写下载目录）、`AlarmReceiver.java`（到点通知）、`BootReceiver.java`（重启重排）、`MainActivity.java`（返回手势交给页面逐级处理）。
- 打包：GitHub Actions 自动构建 debug APK 并发布到 Releases（`.github/workflows/build-apk.yml`），本地不需要装 Android SDK。
- 权限：`INTERNET`、`RECORD_AUDIO`、`POST_NOTIFICATIONS`、`USE_EXACT_ALARM` / `SCHEDULE_EXACT_ALARM`、`RECEIVE_BOOT_COMPLETED`、`VIBRATE`。
- 图标：`python tools/make_icons.py`（纯标准库），读取 `assets/logo-source.png`，生成桌面图标 / 启动页 / 页面用 LOGO。

## 发新版本

1. 改 `package.json` 的 `version`（如 0.3.1）和 `android/app/build.gradle` 的 `versionCode`（+1）/`versionName`。
2. 改了图标或 LOGO 就 `python tools/make_icons.py`（若 LOGO 变了，还要把新的 `assets/logo-datauri.txt` 重新内嵌进 `www/index.html` 的 `LOGO_SRC`）。
3. 提交并 push 到 `main`。
4. Actions 自动构建，构建完 Releases 出现 `vX.Y.Z`。APK 证书 SHA-256 开头 `f3478ce037576a1b` 即为固定签名，可覆盖安装。

## 目录

```
www/index.html            应用全部界面与逻辑（含内嵌 LOGO）
assets/logo-source.png    原始 LOGO
assets/logo-app-192.png   页面/引导用 192px LOGO
assets/logo-datauri.txt   内嵌进 index.html 的 data URI
android/                  Android 工程（图标、启动图、权限、原生插件、闹钟/开机接收器、MainActivity）
tools/make_icons.py       从 LOGO 生成图标与启动图（纯标准库）
capacitor.config.json     appId=cn.jeff.assistant，appName=AI私人助理
.github/workflows/        build-apk.yml（构建+发布）
```
