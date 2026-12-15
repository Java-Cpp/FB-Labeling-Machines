# FB Labeling Machines · 标头管理 PDA 应用

> 面向贴标机机头（**标头**）的 **安装登记 → 主管验收 → 出货交接 → 售后 → 复机** 全流程 Android 原生应用。
> **在线修改、离线只读**：查看可用本机 SQLite 缓存；所有新增 / 修改都必须先连上服务器并通过在线校验（`/app/auth/ping` 返回 200），离线直接拒绝、不写本地、不排队补传，避免离线改动事后覆盖服务端数据（ABA）。联网后经后端 `ruoyi-header` 模块增量同步。

| 项 | 说明 |
|---|---|
| 应用包名 | `com.febin.header` |
| 版本 | 工程迭代 **v15.29**（`versionName 1.0.0` / `versionCode 1`） |
| 运行环境 | `compileSdk 34` / `targetSdk 34` / `minSdk 26`（Android 8.0+），已适配 iData 等老式 PDA |
| 技术形态 | Java 17 + Android 原生 View + SQLite + ZXing；**不依赖 AndroidX / Material / Kotlin / WebView** |
| 配套后端 | [Java-Cpp/ruoyi-Java](https://github.com/Java-Cpp/ruoyi-Java) 的 `ruoyi-header` 模块（接口前缀 `/app/**`，独立库 `fb_header`） |
| 代码仓库 | https://github.com/Java-Cpp/FB-Labeling-Machines |

---

## 界面预览

<table>
  <tr>
    <td align="center"><img src="docs/images/01-login.png" width="235"/><br/><sub>① 登录 · 服务器地址当天必填</sub></td>
    <td align="center"><img src="docs/images/02-home.png" width="235"/><br/><sub>② 首页 · 按角色的大按钮 + 待办中心</sub></td>
    <td align="center"><img src="docs/images/03-ledger.png" width="235"/><br/><sub>③ 设备台账 · 关键词 / 安装人 / 时间筛选</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/images/04-device-info.png" width="235"/><br/><sub>④ 设备档案 · 设备信息（型号图 / 类型胶囊）</sub></td>
    <td align="center"><img src="docs/images/05-progress.png" width="235"/><br/><sub>⑤ 设备档案 · 进度（装备 → 验收 → 交接）</sub></td>
    <td align="center"><img src="docs/images/06-aftersales.png" width="235"/><br/><sub>⑥ 设备档案 · 售后（工单号，一台可多单）</sub></td>
  </tr>
</table>

---

## 功能概览

| 模块 | 关键能力 | 主要角色 |
|---|---|---|
| 设备台账 | 关键词 / 安装人 / 登记时间筛选，分页 10 台；扫码登记新设备、旧设备存量补录、复机登记入口 | 全部可看 |
| 扫码调档 | 扫机身码 / 旧码 / 旧订单号 **命中直接进设备档案**；未命中给三条分流（登记新机 / 存量补录 / 复机换码） | 总监 / 主管 / 技术员 |
| 设备档案（四页签） | **设备信息**（型号图、标头类型胶囊、附件、编辑）· **进度**（① 装备与资料 → ② 主管验收 → ③ 出货交接）· **售后**（负责人 + 工单列表 + 再开一张）· **记录**（时间轴、物联 ID 历史、扫描记录） | 全部可看，按钮按权限 |
| 新机登记 | 3 步向导：扫码 → 选型号 → 核对登记；配件 / 位置 / 订单 / 部件版本 / 照片在补充信息选填 | 技术员 / 总监 |
| 老机器补录 | 一步一问向导 + CSV 批量导入旧台账；不补造验收/交接，`is_legacy=1` 不计入本期统计，补录后售后照常可扫 | 技术员 / 总监 |
| 部件与版本 | 五类核心部件（主板 / 收卷 / 放卷 / PLC / HMI）逐台登记，换件留 `REPLACED` 历史；页内只留一个「版本库」查看 / 跳转入口。软件版本库在「更多功能 · 目录与版本」，支持版本包上传 / 下载 | 技术员维护部件，主管 / 总监维护版本库 |
| 主管验收 | 视频 + 照片为硬门禁，通过后才能进入出货交接 | 主管 / 总监 |
| 出货交接 | 单屏完成：货物照片 + 出库单 + 接货人签名（硬门禁：验收通过 + 五大部件版本补齐） | 主管 / 总监 |
| 售后工单 / 报修 | 公开账户扫码报修自动建单；工单号 `AS-yyyyMMdd-NNN`，**一台设备可挂多张**；指派、追加跟踪、关单 | 公开账户报修，主管/总监处理 |
| 复机登记与审批 | 换码后把新码挂回原档案：技术员提交申请 → 主管/总监审批 → 复机登记（旧码保留为别名） | 技术员申请 / 主管审批 / 技术员登记 |
| 扫描记录 | 按扫码人、设备、时间区间、结果筛选；从设备档案点入自动带当前设备 | 可按权限查看 |
| 账号审批 | 批准待审账号、调角色、停用/启用；**改显示名 / 改登录用户名仅总监可见** | 总监（主管只能批/停/调角色） |
| 更多功能 / 导出 | 台账/目录/版本/账号各入口；导出 Excel（15 个 Sheet）、导出 JSON 备份、网络自检、改服务器地址 | 按权限 |

## 角色与权限

| 角色 | 代码 | 定位 |
|---|---|---|
| 超级管理员（总监） | `SUPER` | 全部功能（现场作业 + 台账 + 目录/版本 + 账号 + 审批 + 导出 + 审计） |
| 管理员（主管） | `ADMIN` | 主营售后与交货：验收、交接、指派负责人、售后工单、版本库登记、复机审批 |
| 技术员 | `TECH` | 现场作业：登记、存量补录、绑单、部件版本、复机登记（需先申请）、版本选填 |
| 公开账户 | `PUBLIC` | 扫码报修、只看自己的工单 |

> 演示账号（首次建库内置，口令均为 `123456`）：`super`（周总监）/ `admin`（李主管）/ `tech`（张技术）/ `public`（体验客户）。
> 权限为**按钮级**（`Session.can(OP_*)`），无权限的入口不显示；越权尝试会写审计流水。

---

## 技术栈

| 层 | 选型 |
|---|---|
| App | Java 17、Android Framework 原生 View、`SQLiteOpenHelper`（库 `header_registry.db`，`DB_VERSION 12`）、`HttpURLConnection`、Camera2 + ZXing core 3.5.3（唯一外部依赖）、手写 OOXML 导出 `.xlsx` |
| 构建 | Android Gradle Plugin 8.1.4（`android.useAndroidX=false`）；另有无 Gradle 的纯 SDK 打包脚本 `tools/build-apk.bat` |
| 后端 | RuoYi-Vue 3.9.2（Spring Boot 4.1.2 / JDK 17）+ 自研 `ruoyi-header` 模块（JdbcTemplate 直写，21 个 Java 文件） |
| 数据 | MySQL 8.0（`fb_header` 业务库，30 表 + 1 视图；RuoYi 自身库 `ry-vue`）、Redis 6379（RuoYi 用） |
| 鉴权 | 自研 `X-App-Token`（HMAC 签名，默认 30 天），与 RuoYi 后台的 Spring Security/JWT 互相独立 |

---

## 快速开始

### 1）构建 APK

前置：JDK 17、Android SDK（platform 34 / build-tools 34.0.0）。

```bash
# 方式 A：Gradle（AGP 8.1.4）
copy local.properties.example local.properties   # 把 sdk.dir 改成本机 SDK 路径
gradle assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk

# 方式 B：无 Gradle（纯 aapt2 + javac + d8 + apksigner）
tools\build-apk.bat
# 产物：app/build/apkbuild/app-debug.apk（脚本内 JAVA_HOME / SDK 路径按需修改）
```

### 2）安装到手机 / 模拟器

```bash
adb install -r prebuilt\FB-Labeling-Machines-v15.29-nooffline.apk
# 或：tools\install-to-phone.bat
```

### 3）首次登录

- **服务器地址当天必填**（服务器在公网隧道后面，隧道域名每天更换）：模拟器连本机填 `http://10.0.2.2:8080`；真机同局域网填 `http://<电脑IP>:8080`；公网填当天的 `https://xxxx.r77.cpolar.top`。地址只当天有效，隔天需重填。
- 演示账号：`super` / `admin` / `tech` / `public`，口令 `123456`（登录页可点「一键载入演示账号」）。
- 登录成功后首页顶部会显示 `已同步 HH:MM`；断网时顶部显示同步失败 / 未连服务器，此时**只能查看本机缓存，任何修改都会被拒绝**（不写本地、不排队）。

### 4）配套后端

后端在独立仓库 [Java-Cpp/ruoyi-Java](https://github.com/Java-Cpp/ruoyi-Java) 的 `ruoyi-header` 模块中（端口 8080，`/app/**` 接口）；本仓库 `db/schema_mysql.sql` 即服务端库 `fb_header` 的建库脚本。部署、数据库配置、服务器地址与日志见 [docs/技术文档.md](docs/技术文档.md)。

---

## 目录结构

```
FB-Labeling-Machines-v10.1/
├─ app/
│  ├─ build.gradle                     应用模块（唯一依赖 zxing-core）
│  └─ src/main/
│     ├─ AndroidManifest.xml           25 个 Activity 注册
│     ├─ java/com/febin/header/        全部源码（41 个 Java 文件：25 个 Activity + 16 个核心类）
│     └─ res/                          colors / styles / strings / 图标
├─ db/
│  ├─ schema_mysql.sql                 服务端 MySQL 建库脚本（30 表 + 1 视图 + 初始化数据）
│  └─ demo_data.sql                    演示数据
├─ docs/                               本项目文档（见下方文档导航）
│  └─ images/                          README 界面截图（6 张）
├─ prebuilt/                           已构建 APK（FB-Labeling-Machines-v15.29-nooffline.apk）
├─ tools/                              构建 / 安装 / 模拟器脚本、debug.keystore、preview.html
├─ build.gradle · settings.gradle · gradle.properties
├─ local.properties.example
└─ README.md
```

---

## 文档导航

| 文档 | 内容 |
|---|---|
| [docs/说明文档.md](docs/说明文档.md) | 系统组成、端到端数据流、核心概念（设备/物联ID/档案/三步进度/部件/工单/复机）、页面地图、在线修改与离线只读、术语表 |
| [docs/功能说明.md](docs/功能说明.md) | 角色说明、完整权限矩阵、待办归属、每个页面/功能的详细规则（含门禁条件） |
| [docs/数据库表文档.md](docs/数据库表文档.md) | `fb_header` 30 张表 + 视图 `v_device_ledger` 逐字段说明、同步四件套、初始化数据、本地 SQLite 表 |
| [docs/API文档.md](docs/API文档.md) | `/app/**` 全部接口：认证、同步（push/pull/meta）、设备、文件；请求/响应/错误码/示例 |
| [docs/技术文档.md](docs/技术文档.md) | 技术栈、工程结构、数据库与服务器配置、同步协议、鉴权、日志、构建发布与排障 |
| [docs/README.md](docs/README.md) | 文档索引与推荐阅读顺序 |

---

## 说明

- 本仓库为公开仓库：**不包含**后端数据库口令、Token 签名密钥等敏感配置（在后端仓库的 `application*.yml` 中管理）。
- 业务规则以 `docs/功能说明.md` 与源码为准；数据库以 `db/schema_mysql.sql` 为准。
- 迭代记录：当前为 **v15.29**（相对早期 v10.1 已加入服务端同步、四页签设备档案、部件版本、工单号、复机登记与审批、扫描记录筛选、服务器地址按天有效等）。
