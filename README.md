# A2DP Soft Fix

小米8（dipper）HyperOS 3 蓝牙音频修复模块：把 A2DP 硬件 offload 换成软件编码，绕开 DSP 的 bug。

**LSPosed 模块 + root 自愈脚本**。作者 [@芜湖0612](https://www.coolapk.com/u/芜湖0612) × DeepSeek Harness，界面参考 MIUIX 设计语言。

---

## 下载

- **GitHub**：[A2DP-Soft-Fix v1.0.10](https://github.com/han06127/A2DP-Soft-Fix/releases/latest)
- **Gitee**：[A2DP-Soft-Fix-v1.0.10.apk](https://gitee.com/han0612/A2DP-Soft-Fix/releases/download/v1.0.10/A2DP-Soft-Fix-v1.0.10.apk)

---

## 解决什么问题

小米8 刷 HyperOS 3 之后：

1. 设置里关蓝牙再开 → 立刻杂音 / 没声音
2. 长时间开机（12～55 小时不定）→ 自己开始杂音
3. 看视频**音画不同步**（音频比画面快）
4. 蓝牙耳机里的歌词和进度条偏移

一旦坏了，杀进程、重启蓝牙、重连耳机都没用，只能重启整机。

**根因**：蓝牙音频默认走 A2DP 硬件 offload——编码交给音频 DSP 做。这块 DSP 的状态机有 bug，跑久了或者会话被打断（正是「关蓝牙再开」）就会乱。状态全在高通闭源固件里，用户态修不了。

**方案**：切成软件编码（CPU 编码），绕过 DSP。

---

## 功能

- hook 开发者选项里的「停用蓝牙 A2DP 硬件分流」开关，让它真能用（原版是灰的，且一打开页面就重置）
- root 自愈脚本：开机自动恢复软编、切模式后自动重启音频/蓝牙服务对齐三处状态
- 首次打开有环境检测：root、LSPosed、模块注册、作用域、模块注入、系统版本、脚本、软编是否对齐
- 主页状态卡（绿=生效 / 橙=没对齐 / 灰=硬件加速 / 红=缺 root）+「一键修复」
- 深色模式：设置 → 外观 可选「跟随系统 / 开启 / 关闭」，状态栏、导航栏、对话框一并适配
- 冷启动开屏底色跟随主题（Android 12+ 会把 App 内选择的主题同步给系统应用级深色模式）
- 开屏使用自适应图标，图标大小对齐首版（约 37% 屏宽），Android 12+ 不会再把旧式 PNG 图标垫成白底
- 卸载有按钮，不用手敲 adb

---

## 截图

| 主页 | 环境检测 |
|:---:|:---:|
| <img src="docs/images/home.jpg" width="320"> | <img src="docs/images/oobe.jpg" width="320"> |

| 说明 | 设置 | 关于 |
|:---:|:---:|:---:|
| <img src="docs/images/help.jpg" width="240"> | <img src="docs/images/settings.jpg" width="240"> | <img src="docs/images/about.png" width="240"> |

---

## 要求

| 项 | 要求 |
|---|---|
| 机型 | 小米8（dipper，SDM845）**已实测** |
| 系统 | HyperOS 3：**3.0.305**、**3.0.5.2**、**3.0.310** 实测通过，同一个 apk 通用 |
| root | 必须（Magisk / KernelSU / APatch / reSukiSU 都行） |
| LSPosed | 必须 |

其他机型/版本未验证：模块 hook 的是 `com.android.settings` 里的两个具体类名
（`BluetoothA2dpHwOffloadPreferenceController`、`BluetoothRebootDialog`），
版本不同可能就没有了，装了也不会有反应。

---

## 安装

1. 装 APK（作用域在 manifest 里静态声明，LSPosed 会自动勾选「设置」）
2. 打开 App，首次是「环境检测」，全绿点「开始使用」，有红的点「一键配置」
3. 看主页状态卡是不是绿的「软编已生效」

⚠️ **切回硬件加速必须重启手机**，不能只重启蓝牙——运行中重启蓝牙会直接触发 DSP 那个 bug，当场没声音。

---

## 构建

需要：Android SDK（build-tools + platform）、JDK 17+。

1. 从 LSPosed 项目获取 framework API jar，命名为 `app/api-82.jar`（编译期依赖，不进仓库）
2. 准备签名密钥（自己生成一个 keystore）
3. 编译：

```powershell
powershell -File app\build-ui.ps1 `
  -KsFile 你的.jks -KsPass 你的密码 -KsAlias 你的别名 `
  -Serial <设备序列号>   # 可选，-NoInstall 只编译不装
```

脚本用 javac + d8 + aapt2 + zipalign + apksigner，不依赖 Gradle。

产物：`app/app.apk`。

图标由 `tools/make_icon.py` 生成（需要 Pillow），输出到 `app/res/mipmap-*`。

---

## 原理

三处状态必须同时一致，缺一个就出问题：

| 项 | 软编的值 | 谁负责 |
|---|---|---|
| `persist.bluetooth.a2dp_offload.disabled` | `1` | 模块 + 脚本 |
| audioserver 加载的配置 | `audio_policy_configuration_a2dp_offload_disabled.xml` | 重启 audioserver |
| 蓝牙栈 `A2dpOffloadEnabled` | `false` | 重启蓝牙服务 |

**用户意图存在哪**（这里踩过一个坑）：

App 的 su 运行在 app 的 mount namespace 里，**看不到** `/data/user_de/0/com.android.settings/`，
所以意图走中转：

```
App 写 /data/adb/a2dpfix_desired (true/false)
  → 自愈脚本同步进设置进程的 SharedPreferences
  → 模块读 SharedPreferences 决定开关状态
```

点按钮时 App 还会用 `nsenter -t 1 -m` 立即同步一次；在开发者选项里拨开关时，
脚本把 SharedPreferences 里的值回写到中转文件，两边保持一致。

---

## 目录结构

```
app/                    模块工程（LSPosed）
  AndroidManifest.xml
  src/                  Java 源码（Hook / MainActivity / StatusReader / Ui）
  res/                  图标 + LSPosed 作用域声明
  assets/xposed_init
  build-ui.ps1          构建脚本
scripts/
  a2dp_soft_autofix.sh  自愈脚本（打包进 APK assets，运行时部署到 /data/adb/service.d/）
  a2dpfix_sync.sh       意图同步脚本（App 用 nsenter 调它写设置进程的 SP）
tools/make_icon.py      生成桌面图标
docs/使用说明.md         给用户的说明书
```

---

## 已知限制

- 只验证过小米8（dipper）
- 软编用 CPU 编码，理论上比 DSP 多耗一点电，日常感觉不到
- 需要 root，改的是系统音频属性，出问题自己负责

---

## 卸载

1. App → 设置 → 卸载自愈脚本
2. LSPosed 里禁用模块
3. 卸载 App
4. 重启手机（不重启的话属性还是软编，只是没人管了）

---

## 协议

MIT License，见 [LICENSE](LICENSE)。

---

## 致谢

- 界面风格参考 MIUIX 设计语言（小米官方设计规范）
- 移植包：底包分别来自 MI13 与 Redmi Note 17 Pro
