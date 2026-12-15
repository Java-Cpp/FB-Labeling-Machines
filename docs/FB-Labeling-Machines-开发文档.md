# FB Labeling Machines · 开发交接文档

> 读者：接手本项目的开发同事
> 对应代码版本：V10.1（2026-11-13）
> 代码位置：`E:\WorkBuddy\projects\header-registry-android`
> 文档更新时间：2026-12-10

本文档按「先能跑起来 → 再看懂结构 → 最后看业务规则和坑」的顺序编排。第一次接手建议按最后一节《接手路线》走一遍。

---

## 一、项目概览

**FB Labeling Machines** 是一套给标头（贴标机机头）做**安装登记、验收、出货交接、售后报修、系统刷新（复机）、核心部件版本管理**的安卓离线应用。

| 项目 | 说明 |
| --- | --- |
| 应用名 | FB Labeling Machines |
| 包名 | `com.febin.header` |
| 形态 | 纯 Android 原生 APK（无 WebView、无跨平台框架） |
| 数据存储 | 本机 SQLite（`header_registry.db`）+ 私有目录附件归档 |
| 网络 | 完全离线，不发任何网络请求；预留同步接口（`SyncGateway`） |
| 主要用户 | 总监（管理）、主管（验收/交接/售后）、技术员（登记/复机）、公开账户（客户扫码报修） |
| 配套 | 单文件浏览器预览 `tools/preview.html`（用于电脑上演示与自动化验证） |
| 当前版本 | V10.1，`versionCode 1` / `versionName 1.0.0` |

### 两条交付线

1. **APK**：`app/build/outputs/apk/debug/app-debug.apk`，装到安卓手机上使用。这是正式交付物。
2. **preview.html**：单文件网页，模拟同一套业务流程，用于电脑演示、培训和自动化测试。**它和 APK 必须同步改造**，只改一边视为未完成。

---

## 二、技术选型与硬约束

### 技术栈

| 项 | 值 |
| --- | --- |
| 语言 | Java 17（源码级别 17） |
| 最低系统 | Android 8.0（API 26） |
| 编译/目标 SDK | API 34 |
| UI | 100% Android Framework 原生 View（`LinearLayout` / `TextView` / `EditText` / `ImageView` / `VideoView` / `AlertDialog`） |
| 数据库 | `SQLiteOpenHelper` 手写 SQL，无 ORM |
| 二维码 | ZXing core 3.5.3（纯 Java 解码，相机用 Framework `Camera2`） |
| Excel | 手写 OOXML（`XlsxExporter`，零第三方库） |
| 构建 | AGP 8.1.4 + Gradle 8.2.1 |

### 必须遵守的硬约束

1. **禁止引入 AndroidX、Material、Kotlin、Compose、任何 UI 框架库**。
   `gradle.properties` 里 `android.useAndroidX=false`，唯一的第三方依赖是 `com.google.zxing:core`。
   原因：目标机型是现场老旧安卓机，要 APK 小（当前约 750 KB）、启动快、不依赖 Google 服务。
2. **禁止使用 WebView 承载业务页面**。所有界面用原生 View 拼装。
3. **不要用第三方库做 Excel / 文件选择 / 相机**。相机走 `Camera2`，文件走 `ContentResolver`，Excel 走 `XlsxExporter`。
4. 新增依赖前先确认能否用 Framework 原生能力实现；确实必要再讨论。

---

## 三、环境与构建

### 3.1 本机环境（当前开发机）

| 项 | 路径 |
| --- | --- |
| JDK | `E:\Android\jdk-ms17`（JDK 17） |
| Android SDK | `E:\Android\Sdk` |
| Gradle | `E:\WB-temp\dl\gx\gradle-8.2.1\bin\gradle.bat`（不在 PATH） |
| adb | `E:\Android\Sdk\platform-tools\adb.exe` |

`local.properties` 里配置了 `sdk.dir`，换机器时改这一行即可。

### 3.2 命令行构建（Windows）

```powershell
$env:JAVA_HOME = 'E:\Android\jdk-ms17'
$env:ANDROID_HOME = 'E:\Android\Sdk'
$env:JAVA_TOOL_OPTIONS = '-Djava.net.preferIPv4Stack=true'   # 本机网络环境需要，防 IPv6 卡住

& 'E:\WB-temp\dl\gx\gradle-8.2.1\bin\gradle.bat' `
  -p 'E:\WorkBuddy\projects\header-registry-android' `
  assembleDebug --no-daemon
```

产物：`app/build/outputs/apk/debug/app-debug.apk`。

**注意两个坑**：

- Gradle 控制台输出是 **GBK**。在 Git Bash / Python 里读构建日志要按 GBK 解码，否则中文报错全是乱码，看不到具体是哪个文件哪一行。
- 首次构建慢（要下 AGP 和依赖），用户级 `init.d` 里已配阿里云镜像。如果卡在下载，检查 `~/.gradle/init.d/` 下的镜像脚本。

### 3.3 安装到手机

```bat
tools\install-to-phone.bat
```

脚本会等设备、`adb install -r -d`、然后拉起 `MainActivity`。手机需开 USB 调试并允许安装。

### 3.4 演示账号（首次进入可一键载入）

| 用户名 | 姓名 | 角色 | 口令 |
| --- | --- | --- | --- |
| `super` | 周总监 | SUPER 总监 | `123456` |
| `admin` | 李主管 | ADMIN 主管 | `123456` |
| `tech` | 张技术 | TECH 技术员 | `123456` |
| `public` | 体验客户 | PUBLIC 公开账户 | `123456` |

登录页有「载入演示账号（一键体验）」按钮，幂等执行：已存在的账号不覆盖。首次创建总监账号后会自动补载一次，保证 `super / 123456` 一定可用。登录名也支持中文角色别名（总监 / 主管 / 技术员 / 客户 → 对应演示账号）。

---

## 四、目录结构与代码地图

```
header-registry-android/
├── app/
│   ├── build.gradle                  # 唯一依赖 zxing core
│   └── src/main/
│       ├── AndroidManifest.xml       # 23 个 Activity，全部无 exported（除 Main）
│       ├── java/com/febin/header/    # 全部 Java 源码（约 9,000 行）
│       └── res/
│           ├── values/colors.xml     # 品牌色板（蓝 #185FA5 系）
│           ├── values/styles.xml     # AppTheme
│           └── drawable-nodpi/logo.png
├── tools/
│   ├── preview.html                  # 单文件预览（约 2,700 行，HTML+CSS+JS）
│   ├── install-to-phone.bat
│   └── run-emulator.bat              # 一键起模拟器（需管理员）
├── build.gradle / settings.gradle / gradle.properties / local.properties
```

### 4.1 核心类职责

| 类 | 行数 | 职责 |
| --- | --- | --- |
| `Schema.java` | ~800 | **唯一规则源**：建表 DDL、迁移 SQL、角色/状态/单据类型/操作码/部件类别等全部常量与中文标签 |
| `Db.java` | ~2,400 | **唯一数据入口**：所有 SQL、事务、审计、事件、导出查询都在这；单例 `Db.get(ctx)` |
| `Session.java` | ~170 | 登录态（SharedPreferences）+ 四角色权限表 `GRANTS` + 统一权限闸门 `guard()` |
| `Ui.java` | ~670 | 原生 UI 组件库：卡片/标题/键值/按钮/表单/选择器/向导/签名缩略图/型号图片块 |
| `HeaderModels.java` | ~300 | 标头型号参数化生成（2 系列 × 7 速度 × 2 方向 × 3 宽度 × 3 料盘） |
| `XlsxExporter.java` | ~255 | 手写 OOXML 生成 `.xlsx`（多 Sheet、列宽、表头样式、转义） |
| `AttachmentHelper.java` | ~165 | 拍照/录像/选图/选文件 → 复制进 `filesDir/attachments`，算 SHA-256 |
| `SignatureView.java` | ~94 | 手写签名板（自定义 View，输出 PNG 路径） |
| `SyncGateway.java` | ~23 | 同步预留接口，当前实现 `LocalOnlySyncGateway`（只入队不发网络） |
| `App.java` | 12 | Application：初始化 Session 与 Db |

### 4.2 页面（23 个 Activity）

| Activity | 作用 | 谁能进 |
| --- | --- | --- |
| `MainActivity` | 首页（按角色动态渲染）+ Excel 导出 | 全部登录用户 |
| `LoginActivity` | 登录、载入演示账号 | 未登录 |
| `RegisterActivity` | 公开账户注册（免审批） | 未登录 |
| `RoleActivity` | 账户中心：当前身份、切换账号、退出 | 全部 |
| `DeviceListActivity` | 设备台账（搜索/状态筛选/只看存量） | SUPER / ADMIN / TECH |
| `DeviceDetailActivity` | **设备档案（最重的一页，801 行）**：主档、验收、交接、指派、换件、售后、时间轴弹窗、验收视频/照片查看 | SUPER / ADMIN / TECH |
| `DeviceRegisterActivity` | 新设备登记（3 步向导） | TECH |
| `HandoverActivity` | 出货交接（单屏：货物照片 / 出库单 / 接货人 / 签名） | ADMIN |
| `LegacyActivity` | 老机器存量补录（7 步向导） | TECH |
| `ComponentActivity` | 五大部件版本 + 版本库入口 + 兼容规则 | 按操作码 |
| `VersionLibraryActivity` | 软件版本库（主管登记、技术员只读） | SUPER / ADMIN / TECH |
| `RefreshActivity` | 系统刷新（复机）：先申请，再执行 | TECH |
| `RefreshApprovalActivity` | 复机申请审批（批准/驳回） | SUPER / ADMIN |
| `RepairActivity` | 机器报修（扫码 4 步） | PUBLIC（及内部代报） |
| `TicketListActivity` | 售后工单列表 / 我的报修 | 按角色 |
| `OrderListActivity` | 订单台账 | SUPER / ADMIN / TECH |
| `CatalogActivity` | 类型与配件目录 | SUPER / TECH 查看，SUPER 维护 |
| `ModelPhotoActivity` | 某型号的图片（大图/缩略图/拍照/相册/删除） | 有 `model.photo.edit` |
| `ModelPhotosActivity` | 型号图片库（按型号聚合，X / Y 有图） | 非公开账户 |
| `ScanActivity` | **扫码页**（Camera2 + ZXing，整屏显示结果，用户点「用这个编号」才返回） | 被其它页拉起 |
| `ScanLookupActivity` | 扫码调档（扫到就有档案，扫不到带码去登记） | SUPER / ADMIN / TECH |
| `ScanLogActivity` | 扫描记录（只记查到的，可按结果筛选） | SUPER / TECH |
| `UserManageActivity` | 用户审批 / 改角色 / 停用 | SUPER |

> 已删除的历史页面：`CommissionActivity`（V5 取消调试登记）、`AuditListActivity`（V10.1 操作留痕移出 App）。**删页面时务必同时删 `AndroidManifest.xml` 里的注册项**，否则编译能过但留下脏配置。

---

## 五、架构与数据流

### 5.1 分层

```
Activity（界面 + 交互）
   │  只调 Db / Ui / Session / HeaderModels，不写 SQL
   ▼
Db（所有 SQL、事务、审计、事件、同步入队）
   │
   ▼
SQLite（Schema.DDL 建表，Schema.Vx_MIGRATIONS 升级）
```

- **没有 Model 层**：查询结果统一是 `List<Map<String,String>>` / `Map<String,String>`，键就是数据库列名。这样改表加列不用改实体类，但也要求拼 SQL 时自己保证列名正确。
- **没有 ViewModel**：Activity 自己持有状态。屏幕旋转/相机拉起导致 Activity 被回收时，靠 `onSaveInstanceState` 手工保存草稿（`DeviceRegisterActivity`、`LegacyActivity` 已实现）。

### 5.2 一次典型写入发生了什么

以「技术员登记一台新机器」为例：

1. `DeviceRegisterActivity` 扫码拿到 `iot` → 选型号（`HeaderModels.describe()` 生成型号名）→ 核对提交
2. `Db.registerDeviceV2(iot, iot, typeId, ...)`
   - 插入 `device` 主档（`status=INSTALLED`）
   - 插入 `device_event` 事件
   - 写 `audit_log`（谁、何时、做了什么）
   - `enqueue("device", id, "CREATE", ...)` 写入 `sync_queue`（预留同步）
3. 返回设备 `device_id`，页面跳转档案

所有写操作都遵循同一模式：**改表 + 写事件 + 写审计 +（需要时）入同步队列**。新增业务时请保持一致。

### 5.3 权限模型

- 权限不是散落在 if 里，而是集中在 `Session.GRANTS`（角色 → 操作码集合）。
- 页面入口用 `Session.can(OP_XXX)` 控制显隐，动作执行前用 `Session.guard(this, OP_XXX)` 二次校验。
- `guard` 失败会写一条 `DENIED` 审计，并返回 `false`，调用方 toast 提示并 return。

```java
if (!Session.guard(this, Schema.OP_ACCEPT)) {
    Ui.toast(this, "当前角色不能验收，已记入审计");
    return;
}
```

---

## 六、数据库设计

- 文件名：`header_registry.db`
- `Schema.DB_VERSION = 8`
- 建表在 `Schema.DDL`，升级在 `Db` 构造函数里的 `onUpgrade`：先执行全量 `DDL`（`IF NOT EXISTS` 容错），再逐条执行 `V3~V8_MIGRATIONS`（每条 `try/catch` 忽略「列已存在」错误）。
- **升级原则：只加表、只加列，不改不删旧数据**。`V3_MIGRATIONS` 就是给旧 `device` 表补列用的。

### 6.1 表清单（24 张）

| 表 | 用途 |
| --- | --- |
| `app_user` | 账号（用户名、姓名、口令 SHA-256、角色、状态） |
| `staff` | 历史人员表，当前未使用（保留兼容） |
| `catalog_type` | 标头类型目录（型号、图片路径） |
| `accessory` | 配件目录 |
| `orders` | 订单主档（订单号、客户、使用部门、销售、调试人员） |
| `device` | **设备主档**（见 6.2） |
| `iot_id_alias` | 物联ID 历史别名（刷新后旧码仍能扫到同一台） |
| `device_event` | 设备事件时间轴 |
| `scan_log` | 扫码记录（**只在查到设备时写入**） |
| `software_version` | 软件版本库（按五大部件分类，主管登记、只停用不删） |
| `component_catalog` | 部件型号库（主板/收卷/放卷/PLC/HMI） |
| `device_component` | 设备实际装配的部件（`status=CURRENT` 为当前，历史为 `REPLACED`） |
| `component_compat` | 部件兼容规则（总监维护，冲突只警告不阻断） |
| `device_order_binding` | 设备-订单绑定历史 |
| `handover_doc` | 交接资料（货物照片、出库单、签名） |
| `commissioning` | 旧调试记录（V5 起不再新增，仅历史兼容） |
| `shipment` | 出货交接记录（接货人、电话、货物照片、出库单、签名） |
| `aftersales` | 售后工单（问题、负责人、跟踪记录、开/关时间） |
| `acceptance` | 主管验收（结果、视频、照片、材料齐备标记） |
| `assignment` | 任务分配（售后负责人 / 交货负责人，`ACTIVE` / `SUPERSEDED`） |
| `refresh_request` | 复机申请（`PENDING → APPROVED → USED` / `REJECTED`） |
| `model_photo` | 型号图片库（按型号，`seq=0` 为主图，`active` 只停用不删） |
| `audit_log` | 审计流水（含 `DENIED` 越权） |
| `sync_queue` | 同步队列（当前只写不发） |

### 6.2 `device` 主档关键字段

| 字段 | 说明 |
| --- | --- |
| `device_id` | 内部主键（UUID），**业务上永远不变** |
| `iot_id` | 物联ID = 机身二维码扫出来的号，唯一 |
| `plate_no` | 历史铭牌号列。**V10.1 起不再采集，新数据写入与 `iot_id` 相同的值**，仅保留兼容旧数据查找 |
| `type_name_snapshot` / `type_model_snapshot` | 型号快照（避免目录改名影响历史） |
| `accessory_snapshot` | 配件快照（JSON 文本，`Db.accessoryText()` 转可读） |
| `status` | `INSTALLED` / `BOUND` / `ACCEPTED` / `SHIPPED` / `DELIVERED` / `SCRAPPED`（`COMMISSIONING`/`COMMISSIONED` 仅历史） |
| `is_legacy` | 1 = 存量补录设备，不补造流程、不计入本期统计 |
| `refresh_count` | 复机次数 |
| `sw_version_*` | 整机软件版本（历史兼容字段，V5 起业务上不再使用） |
| `created_at` / `updated_at` | 毫秒时间戳 |

### 6.3 附件存储

- 所有照片/视频/文件复制到 `context.getFilesDir()/attachments/`，文件名是 UUID + 原扩展名，同时算 SHA-256 存库。
- 数据库只存路径和摘要，不存二进制。
- 备份/迁移设备时，除了 `.db` 还要一起带走这个目录，否则历史附件全丢。

---

## 七、角色与权限矩阵

四个角色：`SUPER` 总监 / `ADMIN` 主管 / `TECH` 技术员 / `PUBLIC` 公开账户。

| 操作码 | 含义 | SUPER | ADMIN | TECH | PUBLIC |
| --- | --- | :-: | :-: | :-: | :-: |
| `device.view` | 查看设备台账/档案 | ✓ | ✓ | ✓ | |
| `device.create` | 扫码登记新设备 | | | ✓ | |
| `device.edit` | 编辑设备主档 | | | ✓ | |
| `device.ship` | 变更出货相关状态 | | ✓ | | |
| `legacy.create` | 老机器存量补录 | | | ✓ | |
| `scan.lookup` | 扫码调档 | ✓ | ✓ | ✓ | |
| `scan.log.view` | 查看扫描记录 | ✓ | | ✓ | |
| `acceptance.edit` | 主管验收 | | ✓ | | |
| `handover.edit` | 出货交接 | | ✓ | | |
| `assignment.edit` | 指派售后/交货负责人 | | ✓ | | |
| `ticket.create` | 报修开单 | | | | ✓ |
| `ticket.view` | 查看工单 | ✓ | ✓ | ✓ | ✓（只看自己） |
| `ticket.edit` | 跟踪/关闭工单、指派 | | ✓ | | |
| `binding.edit` | 绑定订单 | | | ✓ | |
| `order.view` | 查看订单 | ✓ | ✓ | ✓ | |
| `component.edit` | 维护设备部件版本 | | | ✓ | |
| `component.rule` | 维护兼容规则 | ✓ | | | |
| `version.manage` | 登记/停用软件版本库 | ✓ | ✓ | | |
| `version.view` | 查看版本库 | ✓ | ✓ | ✓ | |
| `version.select` | 在设备上选填版本 | | | ✓ | |
| `refresh.apply` | 提交复机申请 | | | ✓ | |
| `refresh.approve` | 批准/驳回复机 | ✓ | ✓ | | |
| `device.refresh` | 执行复机 | | | ✓ | |
| `catalog.view` | 查看类型/配件目录 | ✓ | | ✓ | |
| `catalog.edit` | 维护类型/配件目录 | ✓ | | | |
| `user.manage` | 用户审批/改角色/停用 | ✓ | | | |
| `data.export` | 导出 Excel | ✓ | ✓ | | |
| `audit.view` | 审计查看权限（当前无界面入口） | ✓ | | | |
| `model.photo.edit` | 上传型号图片 | ✓ | ✓ | ✓ | |
| `model.photo.manage` | 停用/删除型号图片 | ✓ | ✓ | | |

### 总监（SUPER）边界 —— 重要设计意图

**总监不做现场作业，只做管理、查阅、导出。**
不给：登记、补录、验收、交接、指派、报修、复机、换件。首页只有「看设备台账 / 售后工单 / 下载台账」三个大按钮，其余收进「更多功能」。
这样设计是为了让责任落在现场：机器是谁装的、谁验的、谁交的，系统里一目了然。

### 主管（ADMIN）边界

主打售后与交货：验收、交接、指派、工单、版本库登记。
**不看审计流水、不看类型与配件目录**（用户明确要求）。

### 技术员（TECH）

登记、补录、换件、复机（须先申请）。版本只能从版本库「选填」，不能新增/停用。

---

## 八、核心业务规则

> 这些规则都是用户逐条拍板定下的，改动前请先确认，不要「顺手优化」。

### 8.1 身份三层

```
机身二维码 / 物联ID  →  device_id（永久主档）  →  可变物联ID
```

- 扫码扫出来的号**就是物联ID**，不存在第二个「铭牌号」需要另填（V10.1 已全量删除）。
- 复机换码时：旧码写入 `iot_id_alias`，`device_id` 不变，档案不新建。
- 新增档案前必须 `lookup`，命中就复用，绝不静默建新档。

### 8.2 登记（技术员，3 步）

1. **扫机身码**（进入页面自动拉起扫码；返回后必须点「用这个编号」才生效）
2. **选型号**（5 个参数逐项点，实时预览型号；选完直接跳第 3 步）
3. **核对提交**

配件、存放位置、订单、部件版本都收在核对页的弹窗按钮里，不占步骤。
- 有订单就当场绑定并拍照（订单照片必传）。
- 没有订单就 `markWaiting`（待出货）。
- 登记时设备已调试好，**没有调试登记环节**。

型号生成规则（`HeaderModels`）：

| 参数 | 取值 |
| --- | --- |
| 系列 | FB400 / FB500 |
| 速度 | 30 / 50 / 80 / 100 / 120 / 150 / 180 |
| 方向 | R 右出标 / L 左出标 |
| 标签宽度 | 80 / 160 / 250 MM → 08 / 16 / 25 |
| 料盘外径 | 300 标准 / 400 非标定制 / 500 非标定制 |

- **标准组合固定 84 种**（2 × 7 × 2 × 3 × 1），`combinationCount()` 只数标准料盘。
- 400/500 是非标定制，也可选、也生成型号（尾段 400/500），全量 252 种（`allReelModels()` 仅供自检）。
- **界面上不铺 84 行清单**，只做参数选择 + 实时预览；型号按需 `ensureHeaderModel()` 入目录一次。
- 价格一律不录入。

### 8.3 验收（主管，硬门禁）

- 只能在**设备档案页内**完成（没有独立验收页）。
- **必须上传验收视频 + 验收照片**，缺一件 `Db.acceptDevice()` 直接拒绝并写 `DENIED`。
- 验收通过 → `status=ACCEPTED`，才可以走交接。

### 8.4 出货交接（主管，单屏）

- 前置硬门禁（`Db.saveShipment` 里双重校验）：
  1. 必须已验收通过（`isAccepted`）
  2. 非存量设备：**五大部件固件/程序版本必须补齐 5/5**
- 必填：货物照片、出库单、接货人姓名、手写签名。
- 接货人姓名自动带入（`Db.suggestReceiver()`：本设备历史交接 → 存量历史接货人 → 最近一次交接），不用重复输入。
- 签名板是 `SignatureView`，输出 PNG 存 `attachments`。

### 8.5 复机（技术员申请 → 主管/总监批准）

V7 起复机不是想复就复：

```
技术员提交 refresh_request（填原因）
   → PENDING
主管/总监 RefreshApprovalActivity 批准 → APPROVED（驳回 → REJECTED）
   → 技术员才能进复机页执行
执行成功 → consumeRefreshRequest → USED
```

`RefreshActivity.gateByApproval()` 是闸门：没有 `APPROVED` 申请只能提交申请卡。

### 8.6 存量补录（技术员，7 步）

上系统前已出货的老机器，只补历史资料：
- 不补造调试视频 / 出库单 / 签字
- 不计入本期安装量和待出货统计
- 补录后立刻能被售后扫码命中
- 型号记不清可在最后手填兜底（不宣传非标手填）

### 8.7 扫码

- `ScanActivity`：整屏显示扫到的编号与命中档案，**用户点「用这个编号」才回传**，避免误扫即提交。
- `Db.logScan()`：**只有查到设备（HIT）才写 `scan_log`**。扫到没登记过的码不留痕——要么直接去登记，要么当没发生（V9.2 用户明确要求，避免一堆「未命中」噪音）。
- 术语统一用「查到了 / 没查到（台账里还没有）」，不要用「命中 / 未命中」。

### 8.8 操作留痕（V10.1）

- 所有写操作、登录、退出、`DENIED` 越权都写 `audit_log`。
- **App 里没有任何审计界面**，唯一查看入口是导出 Excel 的「审计流水」Sheet。
- 代码里仍保留 `Schema.OP_AUDIT_VIEW` 常量（权限模型不变），但没有对应页面。

### 8.9 部件与版本

- 五大部件：主板 / 收卷 / 放卷 / PLC / HMI，每个部件登记「固件版本 + 程序版本」两项（`ComponentActivity` 已压缩成两个输入）。
- 换件只追加历史（`REPLACED`），不覆盖旧记录。
- 兼容规则由总监维护，冲突**只警告不阻断**。
- 版本库条目只停用不删除；历史手填版本标 `MANUAL_LEGACY` 只读保留。

### 8.10 状态流转

```
INSTALLED（安装完成·待出货）
   ├─ 有订单 → BOUND（已绑订单）
   └─ 无订单 → 待出货
        ↓ 主管验收通过
     ACCEPTED
        ↓ 出货交接
     SHIPPED
        ↓ 客户签收
     DELIVERED
     
任意状态 → SCRAPPED（停用）
```

---

## 九、Excel 导出（15 个 Sheet）

入口：首页「导出 Excel」（需 `data.export`）。生成 `.xlsx` 用手写 OOXML，无第三方库。

| # | Sheet | 主要内容 |
| --- | --- | --- |
| 1 | 设备台账 | 物联ID、型号、配件、状态、安装/验收/出货时间、接货人、部件版本等（V10.1 已删「铭牌号」列） |
| 2 | 订单台账 | 订单号、客户、部门、销售、调试人员、来源 |
| 3 | 主管验收 | 结果、验收人、时间、视频/照片文件名 |
| 4 | 出货交接 | 接货人、电话、货物照片、出库单、签名 |
| 5 | 售后工单 | 问题类型、描述、负责人、开/关时间、跟踪记录 |
| 6 | 审计流水 | **唯一的审计查看入口**：时间、操作人、角色、动作、对象、备注（含 DENIED） |
| 7 | 设备事件 | 每台设备的时间轴事件 |
| 8 | 物联ID历史 | 旧码 → 设备对应关系 |
| 9 | 扫描记录 | 谁在何时扫了什么、查到哪台（只含查到的） |
| 10 | 核心部件版本 | 五类部件的当前与历史版本 |
| 11 | 版本兼容规则 | 总监维护的兼容矩阵 |
| 12 | 软件版本库 | 版本号、类型、适用部件、状态 |
| 13 | 标头型号参数字典 | 参数字典 + 已生成型号（不铺 84 行） |
| 14 | 任务分配 | 售后/交货负责人及生效状态 |
| 15 | 复机审批 | 申请原因、审批人、结果、时间 |

导出用的是 `Db.exportTable()` / `exportDevices()` 等查询，表头与字段数组在 `MainActivity.exportExcel()` 里一一对应。**加列时表头数组和字段数组必须同步改**，否则列错位。

---

## 十、预览页与自动化测试

### 10.1 preview.html

- 单文件，双击即可在浏览器打开，数据存 `localStorage`。
- 22 个页面函数，`PAGES` 对象注册，`render()` 统一渲染。
- 权限模型与 APK 对齐：`GRANTS` / `VISIBLE` / `canSee()` / `guard()`。
- 导出用带 BOM 的 CSV 代替 xlsx。

**必须与 APK 同步**：任何界面/流程/文案改动，两边一起改。历史上多次出现「APK 改了预览没改」导致演示与真机不一致。

### 10.2 DOM 桩测试

预览页暴露 `window.__HR`（约 60 个方法/常量），供 Node 环境下的 DOM 桩直接驱动业务逻辑，不需要真浏览器。

测试脚本：`E:\WB-temp\pv_test.js`（**当前在项目外**，建议接手后复制到 `tools/pv_test.js` 纳入版本管理）。

运行：

```bash
cd /e/WB-temp && node pv_test.js
# 期望输出：PASS 45 / FAIL 0
```

覆盖点包括：3 步登记向导、失败不跳步、补扫不换步、型号是否真选过（`DRAFT.regdev.picked`）、验收/交接单屏逻辑、权限闸门等。

**每次改完预览页都要跑一遍**。45 条断言全绿才算完成。

### 10.3 模拟器（可选）

`tools/run-emulator.bat` 一键装 AEHD 加速器、起 AVD、装 APK、截图（需管理员）。
注意：本机资源紧张时模拟器可能起不来，此时以「编译通过 + pv_test 全绿」作为交付标准，真机由用户自己装。

---

## 十一、Ui 组件库速查

`Ui.java` 是所有界面的积木，新增页面请优先复用它，不要手写重复样式。

| 方法 | 用途 |
| --- | --- |
| `Ui.screen(activity, title, subtitle, back)` | 创建带标题栏的可滚动页面，返回 `Screen`（含 `body` 容器） |
| `Ui.card(ctx)` | 白色圆角卡片 |
| `Ui.section(ctx, text)` | 卡片内小节标题 |
| `Ui.text(ctx, s, sizeSp, colorRes)` | 文本 |
| `Ui.kv(card, ctx, k, v)` | 键值行（左灰右黑） |
| `Ui.line(ctx)` | 分隔线 |
| `Ui.button(ctx, label, fillRes, textColorRes, onClick)` | **默认整行宽**的按钮 |
| `Ui.buttonRow(ctx)` | 横向按钮容器，内部按钮自动等分 |
| `Ui.heroButton(ctx, label, sub, ...)` | 大号主操作按钮（带副标题） |
| `Ui.optionButton(ctx, label, sub, ...)` | 选项式按钮 |
| `Ui.chip(ctx, s, fillRes, textRes)` | 小标签 |
| `Ui.input(ctx, hint, value, multiline)` | 输入框 |
| `Ui.form(activity, title, Field[], cb)` | 弹窗表单 |
| `Ui.paramForm(...)` | 带实时预览的表单（型号选型用） |
| `Ui.select(activity, title, labels, values, cb)` | 单选弹窗 |
| `Ui.confirm(activity, title, msg, Runnable)` | 二次确认 |
| `Ui.info(activity, title, msg)` | 信息弹窗 |
| `Ui.multiSelect(...)` | 多选弹窗 |
| `Ui.thumb(ctx, path, sizeDp)` | 图片缩略图（自动解码缩放） |
| `Ui.modelPhotoBlock(activity, modelCode, modelName, maxDp)` | 型号图片块（无图给上传入口，有图可看大图） |
| `Ui.Wizard` | 一步一问向导：进度条、单步渲染、`Guard.allowNext` 校验、跳过 |

`Ui.Wizard` 用法：

```java
wiz = new Ui.Wizard(this, screen, STEP_TITLES, this::renderStep, this::allowNext, this::submit);
wiz.skippable = true;
wiz.nextLabel = "下一步";
```

**重要**：向导提交成功后才清空状态（`wiz = null` / `S.wiz = null`），不要在提交前重置 `index`，否则失败会跳回第一步（历史 bug）。

---

## 十二、代码约定与历史坑（必读）

### 约定

1. **中文注释、中文界面文案**。术语用大白话：老机器补录、办出货交接、机器报修、查到了 / 没查到。不要用「未命中」「调试登记」这类内部词。
2. 常量集中在 `Schema`，不要散落魔法字符串。
3. 所有写操作走 `Db`，界面层不出现 `SQLiteDatabase`。
4. 时间统一毫秒时间戳，展示用 `Db.fmt()`。
5. 颜色只用 `colors.xml` 里的品牌色（`brand` / `brand_pale` / `warn` / `warn_pale` / `text_main` / `text_sub` / `surface`）。

### 踩过的坑

| 坑 | 现象 | 原因 / 正确做法 |
| --- | --- | --- |
| 删功能留引用 | 提交时报「操作异常」 | 预览页 `regSubmit` 引用了已删变量 `custom` → `ReferenceError`。**删功能后全局 grep 残留引用** |
| 向导提交失败跳回第一步 | 提交失败后回到第 1 步 | `wizNext` 在 submit 前重置了 `step`。改为**提交成功后才清状态** |
| Activity 被回收丢进度 | 拉起相机回来回到第一步 | 未实现 `onSaveInstanceState`。登记/补录已加，新页面注意 |
| 签名板竖向笔画被滚动抢走 | 在 ScrollView 里签名，竖线画不出来 | `SignatureView` 必须在 `ACTION_DOWN` 调 `requestDisallowInterceptTouchEvent(true)`，`UP/CANCEL` 释放 |
| 按钮宽度为 0 | 竖排容器里按钮看不见 | `Ui.button` 默认整行宽；横向排列用 `Ui.buttonRow` 自动等分 |
| 真机演示账号登不进 | super/123456 提示错误 | 演示账号非自动创建。已改为登录页幂等 `seedDemoUsers()` + 中文角色别名 |
| Gradle 报错乱码 | 看不到具体错误行 | 控制台是 GBK，读日志要按 GBK 解码 |
| 数组首行多写一个大括号 | `javac: 需要'}'` | 改 `STEP_FIELDS` 这类数组时，外层 `{` 在上一行，首元素不要再写 `{` |
| 扫码后页面直接关闭 | 误扫即提交 | `ScanActivity` 改为整屏确认，点「用这个编号」才回传 |
| 未命中噪音 | 扫描记录一堆无用行 | `logScan` 只在 HIT 时写库 |

### 改代码前的自检清单

- [ ] 这个操作有没有对应的 `OP_` 操作码？没有就先在 `Schema` 加，再进 `Session.GRANTS`
- [ ] 有没有在 `guard()` 里做二次校验？
- [ ] 写库后有没有写 `device_event` 和 `audit_log`？
- [ ] APK 和 `preview.html` 是否都改了？
- [ ] `pv_test.js` 是否还是 45/45？
- [ ] `assembleDebug` 是否 BUILD SUCCESSFUL？
- [ ] 删掉的页面/字段，Manifest、预览页、导出表头是否同步清理？

---

## 十三、已知限制与后续建议

### 当前限制

| 项 | 现状 |
| --- | --- |
| 多设备协同 | **纯单机**。每台手机一个独立数据库，数据不互通 |
| 同步 | `sync_queue` 只写不发，`SyncGateway` 是空实现 |
| 账号安全 | 口令 SHA-256 加固定盐存本地，无服务端校验；仅适合内部现场使用 |
| 数据库加密 | 无。`.db` 和 `attachments/` 可被 root 后读取 |
| release 签名 | `release` 复用 `debug` 签名，**上架/正式分发前必须换正式 keystore** |
| 国际化 | 无，只有中文 |
| 大数据量 | 台账列表未分页，设备超过几千台会变慢 |
| 照片体积 | 拍照后未压缩，长期使用附件目录会很大（需要时加清理/压缩策略） |
| 备份 | 无自动备份，换机要手工拷 `.db` + `attachments/` |

### 建议的下一步（按优先级）

1. **把 `pv_test.js` 纳入 `tools/` 并接到构建脚本**，避免测试脚本丢失。
2. **数据备份/恢复**：设置页加「导出备份包（db + 附件 zip）」和「导入恢复」。
3. **多端同步**：实现 `SyncGateway`（局域网 HTTP 或云），`sync_queue` 已有数据结构，改动集中在网关层。
4. **release 签名与混淆**：换正式 keystore，评估是否开 `minifyEnabled`。
5. **台账分页/搜索索引**：设备量大时再加。

---

## 十四、接手路线（建议按顺序）

**第 1 天：跑起来**

1. 配好 JDK / SDK，执行一次 `assembleDebug`，确认 BUILD SUCCESSFUL
2. 装到手机，用 `super / 123456` 登录，把四个角色各点一遍
3. 浏览器打开 `tools/preview.html`，对比同一流程

**第 2 天：读代码**

4. 读 `Schema.java` 前 300 行（常量与规则）
5. 读 `Session.java`（权限模型，171 行，很快）
6. 读 `Db.registerDeviceV2` / `saveShipment` / `pendingItems` 三个方法（业务核心）
7. 读 `DeviceRegisterActivity`（3 步向导的标准写法）

**第 3 天：改一个小需求练手**

8. 找一个纯文案/纯展示的改动，同时改 APK 和 preview.html
9. 跑 `pv_test.js`，跑构建，走一遍真机

**交接确认清单**

- [ ] 能独立构建出 APK
- [ ] 能说清四个角色各自能做什么、不能做什么
- [ ] 能说清「登记 → 验收 → 交接 → 出货」的硬门禁在哪里
- [ ] 知道审计只能从导出 Excel 看
- [ ] 知道改界面必须同步 preview.html
- [ ] 拿到本机之外的 keystore 计划（当前无正式签名）

---

## 附：常用路径速查

| 内容 | 路径 |
| --- | --- |
| 源码 | `app/src/main/java/com/febin/header/` |
| 数据库 Schema | `Schema.java`（DDL + 迁移 + 全部常量） |
| 数据操作 | `Db.java` |
| 界面组件 | `Ui.java` |
| 导出 | `MainActivity.exportExcel()` + `XlsxExporter.java` |
| 预览页 | `tools/preview.html` |
| 测试脚本 | `E:\WB-temp\pv_test.js`（建议移入 `tools/`） |
| APK | `app/build/outputs/apk/debug/app-debug.apk` |
| 安装脚本 | `tools/install-to-phone.bat` |
| 变更记录 | `E:\WorkBuddy\docs\FB-V10.1-变更说明.md` |

---

_如有疑问，先看 `Schema.java` 顶部注释和 `Session.GRANTS`，绝大多数「为什么不能点」的答案都在那两处。_
