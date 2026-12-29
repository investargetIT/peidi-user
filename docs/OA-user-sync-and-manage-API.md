# OA 人员同步与用户管理接口文档

> **说明**：本组接口用于实现「用户只能来源于 `user_oa` 表，且默认回显邮箱/手机号」，并提供 `user` 表的基础查询、更新与逻辑删除能力。
>
> **鉴权说明**：`/oa/**` 与 `/user/**` 均在当前 `auth.properties` 白名单内（无需额外登录态 / CSRF）。
>
> **基地映射规则**：通过 `user_site.oa_subcompany_id` 对应 `user_oa.subcompanyid1` 映射出 `dataSource`（`user_site.id`）；其中泛微分部 `21`（上海哈宠实业有限公司）统一归入 `3`（佩蒂智创（杭州）宠物科技有限公司）。

---

## 一、OA 人员状态枚举 (`user_oa.status`)

| 状态值 | 含义 | 是否允许同步创建 `user` |
| --- | --- | --- |
| `0` | 试用 | ✅ 允许 |
| `1` | 正式 | ✅ 允许 |
| `2` | 临时 | ✅ 允许 |
| `3` | 试用延期 | ✅ 允许 |
| `4` | 解聘 | ❌ 禁止 |
| `5` | 离职 | ❌ 禁止 |
| `6` | 退休 | ❌ 禁止 |
| `7` | 无效 | ❌ 禁止 |

---

## 二、OA 人员查询与同步创建接口 (`/oa/users`)

### 1. 查询 OA 人员列表（默认回显邮箱、手机号、基地）

- **URL**：`GET /oa/users`
- **说明**：供前端搜索选择 `user_oa` 中的人员，默认只返回在职人员（最多 100 条），并批量标记该人员是否已存在于 `user` 表。

#### Query 参数

| 参数名 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `keyword` | `string` | 否 | - | 模糊匹配姓名 (`lastname`) 或工号 (`workcode`) |
| `subcompanyId` | `string` | 否 | - | 按泛微分部 ID (`subcompanyid1`) 筛选 |
| `includeInactive` | `boolean` | 否 | `false` | 是否包含离职/解聘/退休/无效人员 |

#### 响应示例 (`List<OaUserVO>`)

```json
[
  {
    "oaId": "3729",
    "lastname": "黄贞媚",
    "username": "黄贞媚",
    "workcode": "PD26000101",
    "jobNum": "PD26000101",
    "status": "0",
    "oaDelete": false,
    "subcompanyId": "15",
    "subcompanyName": "佩蒂智创（杭州）宠物科技有限公司",
    "departmentId": "102",
    "departmentName": "产品部",
    "dataSource": 3,
    "siteName": "佩蒂智创（杭州）宠物科技有限公司",
    "mobile": "13800138000",
    "email": "huangzhenmei@peidibrand.com",
    "dingId": null,
    "deptId": null,
    "isSend": 0,
    "existsInUser": false,
    "existingUserId": null
  }
]
```

#### 字段说明

| 字段 | 类型 | 对应 `user` 表列 | 说明 |
| --- | --- | --- | --- |
| `oaId` | `string` | *(同步用)* | 泛微 OA 人员 ID（唯一键，同步创建时必传） |
| `lastname` | `string` | `username` | OA 姓名 |
| `username` | `string` | `username` | 映射后的用户名（同 `lastname`） |
| `workcode` | `string` | `job_num` | OA 工号 |
| `jobNum` | `string` | `job_num` | 映射后的工号（同 `workcode`） |
| `status` | `string` | `oa_delete` | OA 状态码 |
| `oaDelete` | `boolean` | `oa_delete` | OA 状态 `4/5/6/7` 为 `true`，否则为 `false` |
| `subcompanyId` | `string` | `data_source` | 泛微分部 ID |
| `subcompanyName` | `string` | `data_source` | 泛微分部名称 |
| `departmentId` | `string` | - | OA 部门 ID |
| `departmentName` | `string` | - | OA 部门名称 |
| `dataSource` | `long` | `data_source` | 映射后的基地 ID（`user_site.id`，分部 `21` 归入 `3`） |
| `siteName` | `string` | - | 映射后的基地名称（`user_site.site_name`） |
| `mobile` | `string` | `mobile` | 手机号（默认回显给前端） |
| `email` | `string` | `email` | 邮箱（默认回显给前端） |
| `dingId` | `string` | `ding_id` | 钉钉 `userId`（`user_oa` 无此字段；已存在用户回显库中值） |
| `deptId` | `string` | `dept_id` | 钉钉部门 ID（`user_oa` 无此字段；已存在用户回显库中值） |
| `isSend` | `int` | `is_send` | 是否已发绩效通知标记（新用户默认 `0`） |
| `existsInUser` | `boolean` | - | 是否已在 `user` 表存在（按手机号、邮箱或 `姓名+基地` 判断） |
| `existingUserId` | `long` | `id` | 若已存在，返回对应的 `user.id` |

---

### 2. 从 `user_oa` 同步创建 `user` 用户

- **URL**：`POST /oa/users/sync`
- **Content-Type**：`application/json`
- **说明**：严格校验 `oaId` 必须存在于 `user_oa` 且为在职状态；`mobile` / `email` 未传或为空时默认取 `user_oa` 中对应字段。创建时对密码进行 BCrypt 加密，设置 `oa_delete = false`、`job_num = workcode`、`data_source = 映射基地ID`。

#### 请求体 (`OaUserSyncRequest`)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `oaId` | `string` | **是** | 泛微 OA 人员 ID（必须存在于 `user_oa` 表） |
| `password` | `string` | **是** | 登录密码（后端 BCrypt 加密存储） |
| `mobile` | `string` | 否 | 手机号；不传或空串时默认取 `user_oa.mobile` |
| `email` | `string` | 否 | 邮箱；不传或空串时默认取 `user_oa.email` |
| `dingId` | `string` | 否 | 钉钉 `userId` |

#### 请求示例

```json
{
  "oaId": "3729",
  "password": "User@2026",
  "mobile": "",
  "email": "",
  "dingId": ""
}
```

#### 校验规则

1. 按 `oaId` 加 Redis 并发锁（`peidi:user:oa:sync:lock:{oaId}`，TTL 30 秒）。
2. `user_oa` 中找不到 `oaId` → 抛出 `OA_USER_NOT_FOUND`。
3. `status` 不属于 `0/1/2/3` → 抛出 `OA_USER_INACTIVE`。
4. 最终 `mobile` 和 `email`（前端传入优先，为空则取 `user_oa`）两者均为空 → 抛出 `OA_USER_CONTACT_EMPTY`。
5. `mobile` 或 `email` 在 `user` 表已存在 → 抛出 `PHONE_ACCOUNT_ALREADY_EXIST` / `EMAIL_ACCOUNT_ALREADY_EXIST`。

#### 响应示例 (`OaUserVO`)

```json
{
  "oaId": "3729",
  "lastname": "黄贞媚",
  "workcode": "PD26000101",
  "status": "0",
  "subcompanyId": "15",
  "subcompanyName": "佩蒂智创（杭州）宠物科技有限公司",
  "departmentName": "产品部",
  "dataSource": 3,
  "mobile": "13800138000",
  "email": "huangzhenmei@peidibrand.com",
  "existsInUser": true,
  "existingUserId": 1926449443739601936
}
```

---

## 三、`user` 表基础管理接口 (`/user/manage`)

> 所有返回结果均不包含 `password` 字段；新增用户统一走 `POST /oa/users/sync`。

### 3. 分页查询用户列表

- **URL**：`GET /user/manage`

#### Query 参数

| 参数名 | 类型 | 必填 | 默认值 | 说明 |
| --- | --- | --- | --- | --- |
| `keyword` | `string` | 否 | - | 模糊匹配用户名、手机号、邮箱、工号 |
| `dataSource` | `long` | 否 | - | 基地 ID（`user_site.id`） |
| `oaDelete` | `boolean` | 否 | - | 是否离职/已删除（`false` 在职，`true` 已离职） |
| `hasDingId` | `boolean` | 否 | - | 是否有钉钉 ID |
| `pageNum` | `int` | 否 | `1` | 页码（从 1 开始） |
| `pageSize` | `int` | 否 | `10` | 每页条数（最大 1000） |

#### 响应示例 (`PageResult<UserVO>`)

```json
{
  "total": 861,
  "pageNum": 1,
  "pageSize": 10,
  "list": [
    {
      "id": 1926449443739601935,
      "username": "赵鹏宇",
      "mobile": "15900840007",
      "email": null,
      "dataSource": 3,
      "siteName": "佩蒂智创（杭州）宠物科技有限公司",
      "dingId": "17007942806087726",
      "deptId": null,
      "jobNum": null,
      "oaDelete": false,
      "createTime": "2026-12-21T06:49:13"
    }
  ]
}
```

---

### 4. 查询单个用户详情

- **URL**：`GET /user/manage/{id}`
- **Path 参数**：`id`（`long`，必填，`user.id`）
- **响应**：单个 `UserVO` 对象（不存在抛出 `USER_ACCOUNT_NOT_EXIST`）。

---

### 5. 更新用户基础信息

- **URL**：`PUT /user/manage/{id}`
- **Content-Type**：`application/json`
- **说明**：仅更新请求体中非 `null` 的字段，不修改密码。修改 `mobile` 或 `email` 时会做唯一性校验；当 `oaDelete` 设为 `true` 且用户有 `dingId` 时，会自动从 Redis 集合 `peidi:user:dingids` 中移除。

#### 请求体 (`UserUpdateRequest`)

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `mobile` | `string` | 否 | 手机号（传空串会清空为 `null`） |
| `email` | `string` | 否 | 邮箱（传空串会清空为 `null`） |
| `dataSource` | `long` | 否 | 基地 ID（`user_site.id`） |
| `jobNum` | `string` | 否 | 工号 |
| `dingId` | `string` | 否 | 钉钉 `userId` |
| `deptId` | `string` | 否 | 钉钉部门 ID |
| `oaDelete` | `boolean` | 否 | 是否离职/已删除 |

#### 请求示例

```json
{
  "email": "new@peidibrand.com",
  "jobNum": "PD26000102"
}
```

- **响应**：更新后的 `UserVO` 对象。

---

### 6. 逻辑删除用户

- **URL**：`DELETE /user/manage/{id}`
- **Path 参数**：`id`（`long`，必填，`user.id`）
- **说明**：执行逻辑删除（`oa_delete = true`），若存在 `dingId`，同时从 Redis 集合 `peidi:user:dingids` 移除；不会物理删除数据库记录。

---

## 四、相关错误码 (`ErrorCodeEnum`)

| 枚举名 | 后缀码 | 说明 |
| --- | --- | --- |
| `EMAIL_ACCOUNT_ALREADY_EXIST` | `100002` | 邮箱账号已存在 |
| `PHONE_ACCOUNT_ALREADY_EXIST` | `100003` | 手机号账号已存在 |
| `USER_ACCOUNT_NOT_EXIST` | `100004` | 用户账号不存在 |
| `DUPLICATE_REQUEST` | `100015` | 重复提交或并发冲突 |
| `OA_USER_NOT_FOUND` | `100016` | OA 用户不存在（只能从 `user_oa` 表创建） |
| `OA_USER_INACTIVE` | `100017` | OA 用户非在职状态，禁止同步创建 |
| `OA_USER_CONTACT_EMPTY` | `100018` | OA 用户手机号和邮箱均为空，无法创建 |

---

## 五、前端推荐对接流程

1. 打开「新增用户」弹窗 → 调用 `GET /oa/users?keyword=xxx` 搜索在职 OA 人员。
2. `existsInUser === true` 的行置灰提示「已存在」，不可重复创建。
3. 选中某个 OA 人员后，自动回显 `mobile`、`email`、`subcompanyName`、`departmentName`、`workcode`（若 `mobile` 和 `email` 都为空，提示用户至少补充一项）。
4. 用户设置 `password` 后提交 `POST /oa/users/sync`。
5. 用户列表页、详情页、编辑、停用分别对接 `GET /user/manage`、`GET /user/manage/{id}`、`PUT /user/manage/{id}`、`DELETE /user/manage/{id}`。
