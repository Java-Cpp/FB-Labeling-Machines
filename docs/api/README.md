# App 后端 API 总览

> 服务端：`ruoyi-header` 模块（RuoYi v3.9.2 / Spring Boot 3）
> 公网地址：`http://ef7d8d6.r8.cpolar.cn`（cpolar HTTP 隧道 → 本机 8080）
> 局域网地址：`http://<PC 局域网 IP>:8080`（模拟器用 `http://10.0.2.2:8080`）
>
> App 端 `Api` 会按「局域网 → 隧道」顺序探测并缓存，界面上没有服务器设置入口。
> **上传文件必须走局域网**：cpolar 免费隧道实测 40KB 起超时（详见 04-附件.md 第 3 节）。

## 一、模块索引

| 文档 | 模块 | 接口 | 鉴权 |
| --- | --- | --- | --- |
| [01-认证与令牌.md](01-认证与令牌.md) | 登录 / 令牌 | `POST /app/auth/login`、`POST /app/auth/verify`、`GET /app/auth/ping` | 前两个匿名 |
| [02-同步.md](02-同步.md) | 数据同步 | `GET /app/sync/meta`、`POST /app/sync/push`、`GET /app/sync/pull` | `X-App-Token` |
| [03-设备台账.md](03-设备台账.md) | 设备 | `GET /app/device/ledger`、`/{deviceId}`、`/summary` | `X-App-Token` |
| [04-附件.md](04-附件.md) | 文件 | `POST /app/file/upload`、`GET /app/file/{fileId}` | `X-App-Token` |
| [05-文件上传测试用例.md](05-文件上传测试用例.md) | 测试 | App 拍照 / 录像 / 选文件 → 提交 → 落盘 → 回读，10 条用例 | — |

## 二、通用约定

### 1. 鉴权头

```
X-App-Token: <登录返回的 token>
```

刻意**不用** `Authorization: Bearer`，避免和 RuoYi 自己的 JWT 过滤器互相干扰。
除 `/app/auth/login`、`/app/auth/verify` 外，`/app/**` 全部经过 `AppAuthInterceptor` 校验。

令牌为 HMAC-SHA256 签名串，明文载荷 `userId|username|name|role|clientId|expireAt`，
有效期默认 **720 小时（30 天）**，可在 `HeaderProperties.tokenExpireHours` 调整。
令牌过期后服务端直接返回 HTTP 200 + `{"code":401,...}`，不会返回 401 状态码 —— 必须按业务 `code` 判断。

### 2. 统一返回结构

```json
{ "code": 200, "msg": "操作成功", "data": { } }
```

| code | 含义 | 客户端动作 |
| --- | --- | --- |
| 200 | 成功 | 取 `data` |
| 400 | 参数错误（缺字段 / 格式不对） | 提示用户，不重试 |
| 401 | 令牌无效或过期 | 清本地令牌，重新登录 |
| 403 | 无权限（账号停用 / 待审批） | 提示联系总监 |
| 404 | 资源不存在 | 刷新列表 |
| 500 | 服务端异常 | 可重试 1 次，仍失败则记录 opId 待补推 |

`data` 为 `null` 时不代表失败，以 `code` 为准。

### 3. 建议调用顺序

```
POST /app/auth/login  →  存 token
GET  /app/auth/ping   →  切前台自检，401 就回登录页
GET  /app/sync/meta   →  启动拉一次，校验本地表名/列名
GET  /app/sync/pull   →  按 cursor 增量下行
POST /app/file/upload →  附件先上传拿 fileId，再随行同步
POST /app/sync/push   →  草稿提交时上行
```

### 4. 字段命名

服务端返回的列名统一**小写下划线**（如 `device_id`、`iot_id`、`recorded_at`），
时间戳一律为 **毫秒级 long**（如 `1750000000000`），不是字符串日期。
`payload` 里的列名同样用下划线，且必须是 `sync/meta` 里返回的列，否则该列会被丢弃。

## 三、30 秒自测

```bash
BASE=http://ef7d8d6.r8.cpolar.cn

# 1) 登录拿令牌
TOK=$(curl -sS -X POST "$BASE/app/auth/login" \
  -H "Content-Type: application/json" \
  -d '{"username":"super","password":"123456","clientId":"pda-selftest"}' \
  | python -c "import sys,json;print(json.load(sys.stdin)['data']['token'])")

# 2) 令牌自检
curl -sS "$BASE/app/auth/ping" -H "X-App-Token: $TOK"

# 3) 设备汇总
curl -sS "$BASE/app/device/summary" -H "X-App-Token: $TOK"
```

> 注意：RuoYi 后台管理端那个带图形验证码的 `/login` 与本 App 无关，联调**不需要验证码**。
