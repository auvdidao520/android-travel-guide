# Android 旅行指南

Android 课程作业，使用 Java 原生界面。高德底图与 POI 搜索使用 Android SDK，行程规划可选择接入 Vika。

要自动绘制真实工单线路，构建时通过 Gradle 属性 ovsaPlanTripUrl 指向受信任的 /api/plan-trip 完整地址。正式构建只接受 HTTPS；调试版可用既有回环地址。服务端须支持异步回执和 amap-v5-parts，并在后端配置 Web 服务 Key。入口优先级明确：只要配置了 ovsaPlanTripUrl，会话就走新版自动绘图入口（带道路请求头、结果自动交给出行地图），即使构建里还保留旧的 ovsaMapDraftUrl + ovsaAsyncMapDraft=true 回执配置也一样，旧配置此时不生效；只有未配置 ovsaPlanTripUrl 时才按旧配置走回执或同步草案。没有配置新地址时，既有 ovsaItineraryUrl 仍走原文字计划接口；两者均未配置时不提供示例行程或虚构路线。

## 本地构建

使用 JDK 17（或兼容的更新版本），安装 Android SDK Platform 35、Android SDK Build-Tools 34.0.0 和 Platform-Tools。可由 Android Studio 识别 SDK，或设置 `ANDROID_HOME`；不提交本机生成的 `local.properties`。

Windows PowerShell：

```powershell
.\gradlew.bat :app:assembleDebug :app:lintDebug
```

Linux / macOS：

```sh
sh ./gradlew :app:assembleDebug :app:lintDebug
```

APK：`app/build/outputs/apk/debug/app-debug.apk`。

## 模拟器验收

1. 启动 API 26 或以上的 Android 模拟器。
2. 用 `adb devices -l` 查看序列号。对准备好的模拟器执行 `adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk`。
3. 执行 `adb -s <serial> shell am start -W -n com.example.travelguide/.MainActivity`，检查旅行指南首页能启动并显示三个功能区；这些区域当前仅展示，不是已实现的功能。

## 提交约定

每项工作用一个 GitHub Issue 记录目标和验收条件，再开对应 PR。合并前核对变更范围与测试结果。地图或模型密钥仅放在本地、部署环境或 GitHub Actions Secrets 中，不提交到公开仓库。

## 高德地图真机验收

出行页直接使用原生高德 MapView。真实地图需要把 Android 平台 SDK Key
绑定到应用包名 `com.example.travelguide` 和实际安装包的签名 SHA-1。优先用
`:app:signingReport` 核对**自己使用的构建签名**，不要使用临时 CI 签名申请 Key。
把 `amapAndroidKey` 配置在本机 Gradle 用户属性中，不提交到 Git，也不要把
Web 服务 Key 填到 APK。使用 ARM 安卓设备安装后，在「出行」同意 SDK
隐私提示，检查地图出图及缩放拖动。无 Key 的 CI 检查明确的缺配置状态，不算真地图验收。

[高德 Android 地图 SDK 文档](https://lbs.amap.com/api/maps-sdk-for-android/guide/create-map/show-map)

### Editable Vika map drafts

The Android client can opt in to the native map-draft Connector preview with
`-PovsaMapDraftUrl=https://<your-connector-host>/api/plan-trip` (requires the
server endpoint contributed in PR #52). It sends only POIs explicitly selected
from the map or saved places. The original conversation opens the shared map
editor; applying an edit returns to chat without saving, and **保存行程** saves
a new local trip. With no new property, the existing text endpoint or offline
sample is unchanged. Map drafts do not imply task-progress tracking or verified
road data; the map only shows roads returned by the existing AMap integration.
Preview CI uses a pinned Connector on loopback and injects the Worker result.
It is not a live Vika model or AMap test.

Entry priority: whenever `ovsaPlanTripUrl` is configured, the chat uses the
new automatic-drawing entry (road-evidence header, draft handed to the travel
map), even if the legacy `ovsaMapDraftUrl` + `ovsaAsyncMapDraft=true`
configuration is still present; the legacy entries below apply only when
`ovsaPlanTripUrl` is unset.

To exercise asynchronous drafts locally, build with `-PovsaAsyncMapDraft=true`
in addition to `ovsaMapDraftUrl` (and without `ovsaPlanTripUrl`), against the
receipt-capable Connector (PR #54).
The chat waits on the same receipt across a connection interruption or Activity
recreation. It does not post again when a receipt disappears. Process death
does not restore the receipt, which is never persisted. Waiting means the
Connector accepted the request, not that a worker has started.
