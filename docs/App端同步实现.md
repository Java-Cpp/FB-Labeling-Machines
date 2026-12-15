> **⚠️ 已废弃（V10.1）**：本文描述的服务器同步方案已整体下线，App 回到纯本机 SQLite。
> 现状见 [纯本机版说明.md](纯本机版说明.md)，本文仅作历史记录保留。

# App 端同步实现说明（V9）

> 代码位置：`app/src/main/java/com/febin/header/`
> 版本：DB_VERSION 8 → 9
> 日期：2026-12-11

## 一、一句话设计

**离线优先不变**：SQLite 仍是唯一操作源，网络只在后台把 `sync_queue` 推上去、把服务端变更拉下来。断网、断电、PDA 关机都不影响现场作业。

## 二、新增文件

| 文件 | 职责 |
| --- | --- |
| `ApiClient.java` | `HttpURLConnection` + `org.json` 封装，**零第三方依赖**（不引 OkHttp/Retrofit/Gson，APK 体积不变） |
| `ServerConfig.java` | 服务器地址 / 设备ID / 令牌 / 拉取游标，存 SharedPreferences |
| `SyncManager.java` | 同步核心：push（上行）、pull（下行）、冲突处理、别名解析 |
| `SyncActivity.java` | 服务器同步页：连接设置 / 状态 / 立即同步 / 队列明细 |

## 三、改动的文件

| 文件 | 改动 |
| --- | --- |
| `Schema.java` | `DB_VERSION=9`；`V9_MIGRATIONS`：`sync_queue` 加 `tries`/`last_error`，新增 `sync_rev` 表 |
| `Db.java` | `onUpgrade` 执行 V9；新增同步支撑方法 `pendingSync/markSynced/markSyncFailed/revOf/setRev/rowByPk/deleteByPk/upsertRow/columnsOf/resetSyncCursor` |
| `LoginActivity.java` | 加「服务器（可选）」卡片；登录成功后后台换令牌（失败不阻断，提示离线模式）；修掉一处 `tips` 重复 addView 导致启动崩溃的老 bug |
| `MainActivity.java` | 顶部副标题显示「已连服务器 / 待连接」；底部新增「服务器同步」卡片；进首页静默自动同步一次 |
| `AndroidManifest.xml` | 注册 `SyncActivity`；`usesCleartextTraffic="true"`（现场是 `http://` 局域网地址，Android 9+ 默认禁明文） |
| `tools/preview.html` | 首页镜像一张同步卡片（预览页只示意，不发请求），`pv_test.js` 仍 45/45 |

## 四、同步协议要点

### push（上行）

1. 取 `sync_queue` 里 `synced_at IS NULL` 的记录，按 `seq` 升序，每批 50 条。
2. **payload 不取队列里存的快照，而是当场从本地表读整行**——队列里存的只是"那一刻"的部分字段，有的入队时 payload 甚至是空的（`device_component`）。
3. `opId = MD5(clientId + ":" + seq)`，**重试时保持不变**，服务端靠它去重（网络超时但服务端其实写成功了，不会产生两条）。
4. `baseRev` 取 `sync_rev` 表里记的服务端版本，服务端据此做乐观锁。
5. 结果处理：`APPLIED`→标记已同步并回写 rev；`DUPLICATE`→标记已同步；`CONFLICT`→保留队列并提示；`FAILED`→`tries+1` 保留重试。

### pull（下行）

1. 带 `since = 本地游标` 请求 `/app/sync/pull`，循环直到 `hasMore=false`（最多 10 轮）。
2. 每条变更：`op=DELETE` 或 `row.deleted=1` → 本地物理删除；否则 `INSERT OR REPLACE` 整行。
3. 写入前按 `PRAGMA table_info` 过滤列——服务端有 `rev/file_id/received_at` 等本地没有的列，直接忽略。
4. 拉下来的行**不走业务方法**（直接 `execSQL`），所以不会再入队，不会形成回声。

## 五、踩过的坑（都是实测踩出来的）

| 坑 | 现象 | 处理 |
| --- | --- | --- |
| 空字符串写数值列 | App 整行按字符串发，空值发 `""`，MySQL 严格模式报 `Incorrect integer value: '' for column 'installed_at'` | **服务端**按 `information_schema` 的列类型把空串转 NULL（`SyncTableRegistry.isNonText`）。已实测修复 |
| 本地入队别名不是表名 | `Db` 里写的是 `order / doc / ticket / binding / component / catalog`，服务端要 `orders / handover_doc / aftersales / ...` | `SyncManager` 建别名表；`catalog` 一个别名对应 `catalog_type` 和 `accessory` 两张表，按 ID 反查落哪张 |
| `catalog` 歧义 | 一个 ID 可能属于标头类型也可能属于配件 | `resolveTable()` 用 `existsIn` 逐张试探 |
| 账号两套 | 本地 `app_user` 与服端 `app_user` 的 `user_id` 不同，硬同步会撞 `username` 唯一键 | 暂时把 `app_user`/`staff` 排除在同步之外（`NOT_SYNCED`），账号统一留到下一阶段按 username 合并 |
| 重复 addView 崩溃 | 登录页 `tips2` 卡片错写成 `Ui.kv(tips,...)` 再 `addView(tips)`，一启动就 `IllegalStateException: child already has a parent` | 改成 `tips2`。**这个 bug 在模拟器上一装就崩，之前的 APK 估计是更早的源码** |
| 明文 HTTP | Android 9+ 默认禁 cleartext，`http://192.168.x.x:8080` 直接连不上 | `android:usesCleartextTraffic="true"` |
| 模拟器地址 | 模拟器里的 `127.0.0.1` 是它自己 | 用 `10.0.2.2` 指向宿主机；真机用电脑的局域网 IP |

## 六、实测记录（Android 11 模拟器 + 本地 Spring Boot）

| 项 | 结果 |
| --- | --- |
| 安装启动 | 通过（修复 `tips` 崩溃后） |
| 登录页 | 「服务器（可选）」卡片正常显示 |
| 建号 + 后台登录 | 服务端 `app_client` 新增记录：`sdk_gphone_x86_64` / Android 11 / 该设备的 clientId；`super` 的 `last_login_at` 被更新 |
| 同步页 | 显示「已连接（令牌有效）」「待上传 0 条」「拉取游标 9」「设备ID 4f47dd3f-…」 |
| 拉取 | 服务端新增一台设备后点「立即同步」→ 提示「上传 0/0 条 · 下载 1 条」，游标 9→10 |
| 台账 | 列表出现服务端下发的 `FB500000001`（安装完成·待出货）和 `FB400269999`（主管验收通过·待交接） |
| 崩溃 | 无 |

**尚未在真机验证**：push 方向（需要走完扫码登记等多步表单才能产生本地业务数据）。服务端已用与 App 完全相同的 payload 形态（全字符串、含空串）验证过 APPLIED。

## 七、没有 Gradle 时怎么打包

本机没有 Gradle，新增了 `tools/build-apk.bat`：纯 SDK 工具链（aapt2 → javac → d8 → zipalign → apksigner），一条命令出 APK，签名用 `tools/debug.keystore`（口令 `android`）。

```bat
tools\build-apk.bat
:: 产物 app\build\outputs\apk\debug\app-debug.apk
```

已有构建好的可装包：`prebuilt/app-debug-v9-sync.apk`。

## 八、V9.1 补充（账号统一 / 冲突处理 / 返回与退出）

### 1. 账号统一（按 username 合并）

两端 `user_id` 天生不同（本地离线生成、服务端初始化生成），用主键 upsert 必然撞 `username` 唯一键，所以账号单独走一条路径：

| 端 | 做法 |
| --- | --- |
| 服务端 | `SyncService.applyUserOp`：先按 `username` 查，命中就更新那一行（保留服务端 `user_id`，避免审计/外键引用断裂）；没命中才用客户端带来的 `user_id` 新建。账号不做乐观锁 |
| App | `SyncManager.mergeUser`：拉到账号时先按 `username` 找本地同名行，把行里的 `user_id` 换成**本地**的再 `REPLACE`，等于原地更新，不会多出同名账号 |
| 入队 | `createFirstSuper` / `seedDemoUsers` 现在都会 `enqueue("user", ...)`，本机新建的账号能上行 |

实测：服务端 4 个演示账号 + App 新建的 Director，两端各 5 行、零重复；App 推的 Director 与服端同名行合并（`rev` 递增、`user_id` 不变）。

### 2. 冲突处理 UI

`SyncActivity` 新增「需要你决定（N 条）」卡片，列出所有 `synced_at IS NULL AND last_error <> ''` 的队列项，每条两个按钮：

- **用服务端版本** → `markSynced(seq)`，放弃本机这次改动，下次拉取被服务端覆盖
- **强制上传** → `clearRevById(entityId)` + `clearSyncError(seq)`，以 `baseRev=0` 覆盖服务端

首页同步卡片同时显示「待上传 N 条（M 条要你决定）」，自动同步遇到冲突会 toast 提示。

### 3. 返回按钮

`Ui.screen()` 的 `back` 参数以前**根本没被使用**（只有系统返回键能用）。现在 `back=true` 的页面标题栏左侧会渲染 `←`，热区 44dp（戴手套也好点），点击 `finish()`。首页和登录页传 `false`，不会出现。

### 4. 退出登录

首页底部新增「退出登录」按钮（`warn` 配色 + 二次确认），确认后写 `LOGOUT` 审计、清 Session、跳登录页。以前只能绕进「账户中心」。

### 5. 顺带修掉的 bug

| bug | 现象 | 修法 |
| --- | --- | --- |
| push 的 `data` 是数组 | `ApiClient.read()` 只调 `optJSONObject("data")`，push 返回的是数组 → 拿不到结果 → 每条都判 FAILED，但服务端其实已经写成功了（队列永远清不空、每次同步重复推） | `Resp` 增加 `dataArray`，`read()` 两种都接 |
| 登录后标题不刷新 | 登录页是"先放人进来、后台换令牌"，进首页时令牌还没到，标题一直显示「待连接服务器」 | `MainActivity.refreshAfterLogin()`：2.5 秒后复查，令牌到了就刷新界面并触发同步 |



## 九、V9.3 补充（登录页重做 + 演示数据）

### 9.1 登录页现在长这样

| 区块 | 内容 |
| --- | --- |
| 服务器 | 地址输入框（必填，如 `http://192.168.1.8:8080`） |
| 账号登录 | 账号 + 口令（口令掩码）+ ☑ **保存密码（下次自动填好）** |
| 登录 | 一个整宽按钮，点击期间变「正在登录…」并禁用 |
| 四类角色 | super / admin / tech / public 各能干什么，一行一个 |

去掉的两张卡：原来的「账号登录 · 输入账号与口令」说明卡和「演示账号（口令都是 123456）」卡。

### 9.2 「保存密码」存了什么

`SharedPreferences`（应用私有目录）里存 **服务器地址 + 账号 + 口令明文**，下次打开自动填好，点一下就能进。
勾掉勾选框立刻删干净。

为什么不存哈希：要能把口令回填到输入框，就必须存明文。非 root 设备上别的 App 读不到这个文件；
这是给现场 PDA 少打字用的便利，不是密钥管理——设备丢失去后台停用账号即可。

### 9.3 登录流程

```
点登录
  → 校验地址/账号/口令非空
  → 勾了「保存密码」就存，没勾就删
  → POST /app/auth/login（服务端比对 SHA-256("header.v2|"+口令)）
     ├ 成功 → 保存令牌 → 账号落到本地 app_user → Session.login → 进首页
     └ 失败 → 若是"连不上服务器"，且本机口令摘要对得上 → 允许离线登录并提示
              否则显示服务端返回的原因（账号或口令不正确 / 账号已停用 / 账号待审批）
```

本地账号表 `app_user` 只留**口令摘要**，作用就是断网时的离线兜底，不参与同步。

### 9.4 演示数据

`db/demo_data.sql`，可重复执行，一次灌 6 台设备：

| 机身码 | 状态 | 场景 |
| --- | --- | --- |
| FB400260101 | 安装完成 | 刚登记，等主管验收，部件 0/5 |
| FB400260102 | 待出货 | 已验收（视频+照片）、5 个部件齐全，等交接 |
| FB400260103 | 已出货 | 验收 + 交接 + 订单绑定 + 事件时间轴 |
| FB500260201 | 已签收 | 客户现场，含已关闭的售后工单 |
| FB300250901 | 安装完成 | **存量补录**（is_legacy=1），不计入本期统计 |
| FB400260104 | 安装完成 | 有未关闭的售后工单 + 指派给张技术 |

外加：4 个型号目录、10 个部件型号、4 条软件版本、2 张订单、12 条事件、2 张工单 + 4 条跟踪。
脚本末尾会往 `sync_change` 补写 65 条变更，App 一登录就能拉到。

演示行的主键统一是 `d?_000000-0000-4000-8000-*`，重跑只删这些，不动真实上报数据。

### 9.5 顺带修掉的一个坑

`MainActivity.autoSyncIfNeeded()` 原来有一条 `pendingSyncCount() <= 0 就 return`，
结果**全新安装的设备永远拉不到服务端数据**（本机队列本来就是空的）。已去掉这条判断：
只要有令牌、开了自动同步，进首页就对齐一次。

---

## 十、下一阶段

1. **push 真机验证**：扫码登记一台机器，看服务端 `device` 表是否落库（服务端已用同形态 payload 验证过）。
2. **附件上传**：目前 `handover_doc` 只同步路径，照片/视频还没传到服务端（`file_object` 接口已就绪）。
3. **冲突的批量处理**：现在只能一条条点，条数多时需要一个「全部用服务端」。
4. **后台台账页面**：RuoYi 的 Vue 端还没有台账界面，目前只有接口。
