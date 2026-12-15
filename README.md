# FB Labeling Machines · 源码包

标头（贴标机机头）安装登记 / 验收 / 出货交接 / 售后 / 复机管理，纯 Android 原生离线应用。

- 包名：`com.febin.header`
- 版本：V10.1（versionCode 1 / versionName 1.0.0）
- 技术栈：Java 17 + Android Framework 原生 View + SQLite + ZXing core
- **不依赖 AndroidX / Material / Kotlin / WebView**

详细设计与业务规则见 `docs/FB-Labeling-Machines-开发文档.md`（先读这个）。

---

## 目录

```
app/src/main/java/com/febin/header/   全部源码（23 个 Activity + 9 个核心类）
app/src/main/res/                     颜色 / 样式 / 图标
tools/preview.html                    单文件浏览器预览（与 APK 同步维护）
tools/pv_test.js                      预览页 DOM 桩测试（45 条断言）
tools/install-to-phone.bat            adb 安装到手机
docs/                                 开发文档 + V10.1 变更说明
prebuilt/app-debug.apk                已构建好的 APK，可直接安装体验
```

## 构建

需要 JDK 17、Android SDK（platform 34）。

1. 复制 `local.properties.example` 为 `local.properties`，把 `sdk.dir` 改成你的 SDK 路径
2. 如果本机有 Gradle 8.2.1：

```bash
gradle assembleDebug
```

3. 或直接用 Android Studio 打开本目录（AGP 8.1.4 会提示同步）

产物：`app/build/outputs/apk/debug/app-debug.apk`

> 首次构建需要联网下载 AGP 与 `com.google.zxing:core:3.5.3`。

## 装到手机

```bat
tools\install-to-phone.bat
```

手机需开启 USB 调试。或直接安装 `prebuilt/app-debug.apk`。

## 演示账号

首次进入登录页点「载入演示账号（一键体验）」，口令统一 `123456`：

| 用户名 | 角色 | 能做什么 |
| --- | --- | --- |
| super | 总监 | 看台账、导出、管账号/目录/版本库、批复机 |
| admin | 主管 | 验收、交接、指派、售后、登记版本库 |
| tech | 技术员 | 登记、补录、换件、申请复机 |
| public | 公开账户 | 扫码报修，只看自己的工单 |

## 测试

```bash
node tools/pv_test.js
# 期望：PASS 45 / FAIL 0
```

## 注意

- 修改界面或流程时，**APK 与 `tools/preview.html` 必须同步改**。
- 当前 release 构建复用 debug 签名，正式分发前需换正式 keystore。
- 数据是单机 SQLite（`header_registry.db`）+ `filesDir/attachments/`，换机需两者一起拷。
