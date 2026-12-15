# API 文档（`/app/**`）

> 服务端：`ruoyi-header` 模块（RuoYi-Vue 后端，默认 `http://<host>:8080`）。
> App 端调用封装见 `app/src/main/java/com/febin/header/Api.java`。对应版本：**v15.29**。

---

## 1. 通用约定

| 项 | 约定 |
|---|---|
| Base URL | **当天填写的服务器地址**（例：`http://10.0.2.2:8080`、`http://192.168.1.20:8080`、`https://xxxx.r77.cpolar.top`）。地址只当天有效 |
| 路径前缀 | 全部业务接口 `/app/...` |
| 请求/响应体 | `Content-Type: application/json; charset=UTF-8`（上传为 `multipart/form-data`） |
| 鉴权头 | `X-App-Token: <登录返回的 token>`（不是 `Authorization`）；除 `POST /app/auth/login`、`POST /app/auth/verify` 外都必带 |
| 统一响应 | `{"code":200,"msg":"操作成功","data":{...}}`（`AppResult`）—— **HTTP 状态通常也是 200，业务结果看 `code`** |
| 时间格式 | 所有时间字段均为 **BIGINT 毫秒时间戳** |
| 空值 | JSON 里可传 `null`；批量同步时后端会把数值/时间列的空串转 NULL |
| 字符集 | UTF-8 |

### 错误码约定

| code | 含义 | 典型 msg |
|---|---|---|
| `200` | 成功 | `操作成功` / `登录成功` |
| `400` | 参数错误 | `请输入账号和口令`、`参数错误` |
| `401` | 账号/口令不正确；或令牌无效/过期 | `账号或口令不正确`、`登录已失效，请重新登录` |
| `403` | 账号停用 / 待审批 / 无权限 | `账号已停用，请联系总监`、`账号待审批，请等总监开通后再登录` |
| `404` | 资源不存在 | `台账里没有这台设备` |
| `500` | 服务端异常 | 具体异常信息 |

### 鉴权与令牌生命周期

1. 登录（`/auth/login` 或 `/auth/verify`）成功后拿到 `token` 与 `expireAt`（毫秒时间戳）；默认有效期 **30 天**（后端配置 `header.token-expire-hours: 720`）。
2. 之后每个请求带 `X-App-Token: <token>`；`401` 时 App 回登录页。
3. 令牌里携带 `userId / username / name / role / clientId / expireAt`（服务端 HMAC 签名，`header.token-secret`）。

---

## 2. 认证接口

### 2.1 `POST /app/auth/login` —— 登录（校验口令）

**请求体**

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `username` | string | 是 | 登录名；支持中文角色别名（`总监→super`、`主管→admin`、`技术员→tech`、`客户/公开账户→public`） |
| `password` | string | 是 | 明文口令（服务端按 `SHA-256("header.v2\|" + 明文)` 比对 `app_user.password_hash`） |
| `clientId` | string | 否 | PDA 客户端 ID（App 首次启动生成），用于 `app_client` 注册与审计 |
| `deviceModel` | string | 否 | 机型 |
| `androidVersion` | string | 否 | 系统版本 |
| `appVersion` | string | 否 | `versionName` |
| `appVersionCode` | int | 否 | `versionCode` |

```json
POST /app/auth/login
{
  "username": "super",
  "password": "123456",
  "clientId": "pda-2176659e",
  "deviceModel": "Android SDK built for x86_64",
  "androidVersion": "9",
  "appVersion": "1.0.0",
  "appVersionCode": 1
}
```

**响应 `data`**

```json
{
  "token": "MjE3NjY1OWU…（很长）",
  "expireAt": 1800000000000,
  "user": { "userId": "uuid", "username": "super", "name": "周总监", "role": "SUPER", "status": "ACTIVE" }
}
```

**错误**：`400 请输入账号和口令` / `401 账号或口令不正确` / `403 账号已停用，请联系总监` / `403 账号待审批，请等总监开通后再登录`。
**副作用**：更新 `app_user.last_login_at`；`app_client` upsert；写 `audit_log(LOGIN / LOGIN_FAIL)`。

### 2.2 `POST /app/auth/verify` —— 免口令登录

现场 PDA "只要求账号存在且启用即放行"（戴手套输密码是负担，口令本来统一）。请求体同登录，但 `password` 可省略；**不校验口令**。响应结构、副作用与 `/login` 相同。

```json
{ "username": "tech", "clientId": "pda-2176659e" }
```

### 2.3 `GET /app/auth/ping` —— 令牌自检 / 当前登录人

请求头：`X-App-Token`（必带）。

**响应 `data`**

```json
{
  "userId": "uuid", "username": "super", "name": "周总监", "role": "SUPER",
  "clientId": "pda-2176659e", "expireAt": 1800000000000, "serverTime": 1797228880620
}
```

令牌无效：`code=401`，`msg=登录已失效，请重新登录`（App 登录页"测试地址"也调这个接口；不带 token 时返回 401 亦表示服务可达）。

---

## 3. 同步接口

同步模型（简述）：客户端把本地事务产生的变更放入 `sync_queue`，批量 `push`；拉数据按自己保存的游标 `since` 做 `pull`。逐表白名单、托管列、冲突策略见 [数据库表文档 §2/§6](数据库表文档.md)。

### 3.1 `GET /app/sync/meta` —— 同步表元数据

返回参与同步的表与列（客户端用于校验自己推的表名/列名是否被接受）。

```json
{ "tables": [ { "name": "device", "pk": "device_id", "columns": ["device_id","iot_id",…], "strict": false } … ], "count": 24 }
```

### 3.2 `POST /app/sync/push` —— 上行推送（批量）

**请求体**

| 字段 | 类型 | 说明 |
|---|---|---|
| `clientId` | string | 客户端 ID |
| `deviceModel` / `androidVersion` / `appVersion` / `appVersionCode` | — | 设备/版本信息（可选，用于 `app_client`） |
| `ops[]` | array | 操作列表，见下 |

**`ops[]` 字段**

| 字段 | 类型 | 说明 |
|---|---|---|
| `opId` | string(uuid) | 幂等键（同一条重复上报直接返回 `DUPLICATE`） |
| `clientSeq` | long | 客户端本地序号 |
| `entity` | string | 表名（白名单 24 张之一） |
| `entityId` | string | 业务主键 |
| `op` | string | `CREATE` / `UPDATE` / `DELETE` |
| `baseRev` | int | 客户端改之前的 rev（乐观锁；0/空表示不校验） |
| `payload` | object | 整行快照（列名 → 值，字符串即可；主键与托管列会被忽略） |

```json
POST /app/sync/push
{
  "clientId": "pda-2176659e",
  "ops": [
    { "opId": "6f0e…", "clientSeq": 31, "entity": "device", "entityId": "3b1e2fdd-…",
      "op": "UPDATE", "baseRev": 2, "payload": { "status": "ACCEPTED", "location": "A-3" } }
  ]
}
```

**响应 `data`**：`SyncOpResult[]`

```json
[ { "opId": "6f0e…", "status": "APPLIED", "rev": 3, "error": null } ]
```

| status | 含义 | App 处理 |
|---|---|---|
| `APPLIED` | 已写入（`rev` 为服务端新版本号） | 标记队列已同步 |
| `DUPLICATE` | 幂等重放 | 同上 |
| `CONFLICT` | 仅严格表（`acceptance`/`shipment`）rev 冲突，`error` 给出服务端 rev | 重新拉取后人工确认再提交 |
| `FAILED` | 失败（`error` 为原因，如未知实体、entityId 为空） | 保留/重试 |

**服务端行为**：逐条独立事务；`app_user` 按 `username` 合并；新行落 `CREATE`，已有行走 `UPDATE`（其它表 rev 不一致后写覆盖并记 `conflict_log`）；每次写表追加 `sync_change(seq)`。

### 3.3 `GET /app/sync/pull` —— 下行增量拉取

| 查询参数 | 类型 | 默认 | 说明 |
|---|---|---|---|
| `since` | long | 0 | 上次拉到的 `sync_change.seq`（游标） |
| `limit` | int | 200 | 单次条数（服务端上限由 `header.pull-max-limit` 限定，默认 500） |
| `clientId` | string | — | 传了会把 `app_client.last_pull_seq` 更新为本次 `cursor` |

**响应 `data`**

```json
{
  "cursor": 178, "hasMore": false, "count": 1,
  "changes": [
    { "seq": 177, "entity": "device", "entityId": "3b1e2fdd-…", "op": "UPDATE", "rev": 3, "at": 1797228880620,
      "row": { "device_id": "3b1e2fdd-…", "iot_id": "u", "status": "ACCEPTED", "…": "…" } }
  ]
}
```

- `changes[].row` 是该业务行**当前**快照（已被软删的 `deleted=1`）；App 按主键 upsert 本地 SQLite。
- `hasMore=true` 时用新 `cursor` 继续翻页，直到 `false`。
- 拉取到 `changes` 后本地更新 `header_cloud_v1.cursor / at / ok / msg`。

---

## 4. 设备接口（只读查询）

### 4.1 `GET /app/device/summary` —— 首页统计

```json
{
  "byStatus": [ { "status": "INSTALLED", "cnt": 5 }, { "status": "SHIPPED", "cnt": 4 } ],
  "total": 14, "legacy": 5, "openTickets": 2, "pendingRefresh": 0
}
```

### 4.2 `GET /app/device/ledger` —— 台账分页

| 查询参数 | 说明 |
|---|---|
| `keyword` | 模糊匹配 `iot_id` / `type_model` / `type_name` / `receiver` |
| `status` | 设备状态精确匹配（可选） |
| `legacy` | `0` / `1` 过滤是否存量补录（可选） |
| `typeModel` | 型号编码精确匹配（可选） |
| `page` / `size` | 页码（从 1）、每页大小（1–200，默认 1 / 20） |

**响应 `data`**：`{ "total": 14, "page": 1, "size": 20, "rows": [ …视图 v_device_ledger 的列… ] }`，按 `created_time DESC` 排序。

### 4.3 `GET /app/device/{deviceId}` —— 设备档案

**响应 `data`**：`device` 主档 + 关联集合（各按时间倒序，验收/交接取最近 5 条，事件最近 50 条）：

| 键 | 内容 |
|---|---|
| `device` | `device` 表整行 |
| `components` | `device_component`（`deleted=0`，按类别、登记时间倒序） |
| `acceptance` | 验收记录（最近 5） |
| `shipment` | 出货交接（最近 5） |
| `events` | 设备事件时间轴（最近 50） |
| `docs` | 附件 `handover_doc`（全部） |
| `tickets` | 售后工单 `aftersales`（全部，新→旧） |
| `bindings` | 订单绑定历史 `device_order_binding` |
| `refreshRequests` | 复机申请 `refresh_request` |

不存在：`code=404`，`msg=台账里没有这台设备`。

---

## 5. 文件接口

### 5.1 `POST /app/file/upload` —— 上传附件

`Content-Type: multipart/form-data`

| 表单字段 | 必填 | 说明 |
|---|---|---|
| `file` | 是 | 文件本体 |
| `docType` | 否 | 资料类型（`ACCEPT_VIDEO` / `ACCEPT_PHOTO` / `GOODS_PHOTO` / `OUTBOUND_DOC` / `SIGNATURE` / `ORDER_PHOTO` …） |
| `deviceId` | 否 | 所属设备（用于审计） |

**响应 `data`**（按 SHA-256 去重，`dedup=true` 表示已存在同内容文件）：

```json
{
  "fileId": "9406ed91-…", "sha256": "66e062e6…", "size": 71100, "mime": "image/jpeg",
  "fileName": "Screenshot_20261214_101135.jpg", "category": "photo",
  "relativePath": "photo/2026-12/9406ed91-….jpg",
  "resourcePath": "C:\\Users\\Administrator\\Desktop\\resource\\photo\\2026-12\\9406ed91-….jpg",
  "url": "/app/file/9406ed91-…", "dedup": false
}
```

> 服务端把文件落到资源目录 `resource/{photo|video|list}/yyyy-MM/`，`file_object.storage_key` 存绝对路径；返回 `fileId` 后 App 写回 `handover_doc.file_id` / `model_photo.file_id` 等并保持同步。

**错误**：`400`（参数/类型被拒，`IllegalArgumentException`）；`500 保存失败：…`（IO 异常）。

### 5.2 `GET /app/file/{fileId}` —— 下载 / 预览文件

- 成功：直接返回文件二进制（`Content-Type` 取 `file_object.mime`，`Content-Disposition` 带原始文件名）。
- 不存在：HTTP 404。
- 需带 `X-App-Token`（App 内 `RemoteFiles` 走带 header 的下载；浏览器直链需自行带 token）。

---

## 6. App 端调用位置

| App 方法（`Api.java`） | 接口 | 调用场景 |
|---|---|---|
| `login(c, username, password, clientId)` | `POST /app/auth/login` | 登录页 |
| `verify(c, username, clientId)` | `POST /app/auth/verify` | 免口令登录（现场） |
| `ping(c)` | `GET /app/auth/ping` | 登录页"测试上面填的地址"、启动自检 |
| `syncMeta(c)` | `GET /app/sync/meta` | 同步前校验表元数据 |
| `syncPull(c, since, limit, clientId)` | `GET /app/sync/pull` | `CloudSync.pull` 增量下行 |
| `syncPush(c, body)` | `POST /app/sync/push` | `CloudSync.push` 队列上行 |
| `deviceSummary(c)` | `GET /app/device/summary` | 首页统计 |
| `deviceLedger(c, keyword)` | `GET /app/device/ledger` | 设备台账 |
| `upload(c, file, mime, docType, deviceId, …)` | `POST /app/file/upload` | 附件/型号图片上传 |
| （`RemoteFiles`） | `GET /app/file/{fileId}` | 下载/查看服务端文件 |

## 7. curl 示例

```bash
BASE=http://127.0.0.1:8080
# 1) 登录拿令牌
TOK=$(curl -sS -X POST "$BASE/app/auth/login" -H 'Content-Type: application/json' \
  -d '{"username":"super","password":"123456","clientId":"pda-demo"}' \
  | python -c "import sys,json;print(json.load(sys.stdin)['data']['token'])")

# 2) 自检
curl -sS "$BASE/app/auth/ping" -H "X-App-Token: $TOK"

# 3) 拉增量
curl -sS "$BASE/app/sync/pull?since=0&limit=200&clientId=pda-demo" -H "X-App-Token: $TOK"

# 4) 台账
curl -sS "$BASE/app/device/ledger?page=1&size=10" -H "X-App-Token: $TOK"

# 5) 推送一条（opId 幂等键）
curl -sS -X POST "$BASE/app/sync/push" -H "X-App-Token: $TOK" -H 'Content-Type: application/json' \
  -d '{"clientId":"pda-demo","ops":[{"opId":"11111111-1111-1111-1111-111111111111","clientSeq":1,"entity":"device","entityId":"<device_id>","op":"UPDATE","baseRev":0,"payload":{"location":"A-3"}}]}'

# 6) 上传附件
curl -sS -X POST "$BASE/app/file/upload" -H "X-App-Token: $TOK" -F "file=@/path/photo.jpg" -F "docType=ORDER_PHOTO"
```

## 8. 备注

- 访问日志（控制台/文件）为服务端侧附加能力（`com.ruoyi.header.access` 日志器，`[APP] METHOD URL | 用户/clientId | code=msg | 耗时ms`），**不影响接口协议**。
- 接口以本仓库 `db/schema_mysql.sql` 的表结构为准；字段变更需同步更新 App 本地库与本文档。
- 历史版本：v15.x 系列未改 `/app/**` 路由与出入参签名；新增内容只体现在数据（例如 `aftersales.ticket_no` 由服务端/App 生成后随同步携带）。
