# 09 API 契约与最小网页规格

> 版本：v1.0（已确认，2026-12-28）  
> 状态：**已评审通过，作为 API 与最小网页的实现基线**（D-024、D-034）。URL 集合、字段、错误码、金额表示和页面细节均已确认；未预期的 5xx 处理见 [10 技术设计](./10-concurrency-and-test-design.md)。
> 相关：[04 订单规格](./04-order-spec.md)、[06 测试用例台账](./06-test-cases.md)、[07 问题确认记录](./07-open-questions.md)。

## 1. 已确认的高层原则

- 最小网页使用 Spring Boot 托管的静态 HTML/CSS/原生 JavaScript，用 `fetch` 调用 API；不引入 Node 构建、前端框架或 WebSocket。主流程只做查询、确认订单、订单详情/支付结果三块视图（D-023）。
- API 提供 5 个端点：余票查询、创建订单、查看订单、模拟支付、列出演示用户订单（D-024）。
- 成功响应直接返回资源对象或数组，不额外包 `data`；失败使用统一错误体。
- 参数校验或缺少幂等键使用 400；资源不存在使用 404；库存、状态、到期、幂等等业务冲突使用 409；创建成功使用 201，其余成功使用 200（D-024）。
- 下单与支付请求必须携带 `Idempotency-Key`，幂等语义按 IDM-004。

## 2. 通用 API 约定

- Base path：`/api`，首版不做 API 版本号。除特别说明外，成功和错误响应均为 `application/json; charset=UTF-8`。
- JSON 字段名使用 lowerCamelCase；订单状态值使用 `PENDING_PAYMENT`、`TICKETED`、`CANCELLED`。日期用 `YYYY-MM-DD`；日期时间用带时区偏移的 ISO 8601，例如 `2027-01-01T08:00:00+08:00`。业务时区固定为 Asia/Shanghai（OQ-012）。
- 金额字段 `unitPrice`、`amount` 使用**整数人民币元**（首版不处理角分）；不返回字符串金额。若需要角分，必须先修改本契约和价格规则。
- 订单 ID 是不透明字符串，客户端不得解析或自行拼造；票号同理。
- 对 JSON 请求体的字段采取严格校验：缺少必填字段、字段类型错误、出现契约外字段，均返回 400 `VALIDATION_ERROR`。这使乘客字段、客户端金额等不能被悄悄带入。
- 不使用登录态或令牌。所有订单属于同一个预置演示用户；所有订单自动关联同一个预置演示乘车人。
- 只有创建订单和支付需要 `Idempotency-Key`。键为非空字符串，去除首尾空白后长度 1 ~ 128；服务端把它当作不透明值。客户端不得依赖键的具体字符集语义。
- 查询本身不要求幂等键，也不修改库存或写入订单。

## 3. 端点

### 3.1 `GET /api/trains` — 余票查询

查询参数：

| 参数 | 必填 | 说明 |
|---|---|---|
| `from` | 是 | 上车站代码，例如 `A`。 |
| `to` | 是 | 下车站代码，例如 `C`。 |
| `date` | 是 | 上车站的实际发车日期，`YYYY-MM-DD`。 |

示例：`GET /api/trains?from=A&to=C&date=2027-01-01`

成功返回 200 和车次结果数组；没有匹配车次时返回 `[]`。示例中的 G1 结果（演示种子，正常余量）如下：

```json
[
  {
    "trainNo": "G1",
    "runDate": "2027-01-01",
    "fromStation": "A",
    "toStation": "C",
    "departureAt": "2027-01-01T08:00:00+08:00",
    "arrivalAt": "2027-01-01T10:00:00+08:00",
    "durationMinutes": 120,
    "seatClasses": [
      {"seatClass": "二等座", "availability": 6, "unitPrice": 90},
      {"seatClass": "一等座", "availability": 2, "unitPrice": 145}
    ]
  }
]
```

- `runDate` 是始发站运行日；`departureAt` / `arrivalAt` 是所选 OD 在上、下车站的实际时刻；`durationMinutes` 为二者之差。
- 结果按 QRY-007 排序：上车站发车时间升序，发车时间相同再按车次号升序。
- 查询日期早于服务端当天时返回 200 `[]`（QRY-010）；参数不合法返回 400 `VALIDATION_ERROR`；合法但无车次返回 200 `[]`。
- 只校验 `from`、`to`、`date`；未识别的查询参数忽略，不改变查询语义。
- 缺少完整票价配置的席别不发售，查询结果不返回该席别（FARE-004）；演示种子为所有可售 OD 配置了票价。

### 3.2 `POST /api/orders` — 创建订单

请求头：`Idempotency-Key: <本次下单意图的唯一字符串>`

请求体：

```json
{
  "trainNo": "G1",
  "runDate": "2027-01-01",
  "seatClass": "二等座",
  "fromStation": "A",
  "toStation": "C"
}
```

请求不包含乘车人、证件号、票数、单价或金额。成功返回 201 和订单对象，并带 `Location: /api/orders/{id}` 响应头。完整订单对象见 3.6。

示例成功响应（时间值仅为示例，`passengerName` 取预置虚构姓名）：

```json
{
  "id": "ord_example",
  "status": "PENDING_PAYMENT",
  "trainNo": "G1",
  "runDate": "2027-01-01",
  "seatClass": "二等座",
  "fromStation": "A",
  "toStation": "C",
  "departureAt": "2027-01-01T08:00:00+08:00",
  "arrivalAt": "2027-01-01T10:00:00+08:00",
  "passengerName": "<预置演示乘车人姓名>",
  "unitPrice": 90,
  "amount": 90,
  "createdAt": "2027-01-01T07:00:00+08:00",
  "expiresAt": "2027-01-01T07:15:00+08:00",
  "ticket": null
}
```

同一幂等键、相同请求内容重放时，返回首次请求记录的 HTTP 状态与响应体，不重新执行：成功时是原 201 订单，参数校验失败或业务拒绝时是原 4xx 错误。即使拒绝原因后来消失，也仍返回原拒绝；要重新尝试必须换新键。同键不同内容且该键已有记录时返回 409 `IDEMPOTENCY_CONFLICT`，即使首次是参数错误或业务拒绝。

创建失败的常见结果：

| 情况 | HTTP | 错误码 |
|---|---:|---|
| 参数/JSON 不合法，上车站与下车站不是同一车次的合法前后站 | 400 | `VALIDATION_ERROR` |
| 缺少或为空的 `Idempotency-Key` | 400 | `IDEMPOTENCY_KEY_REQUIRED` |
| 车次、运行实例不存在 | 404 | `TRAIN_RUN_NOT_FOUND` |
| 车次存在但该席别不存在 | 404 | `SEAT_CLASS_NOT_FOUND` |
| 服务器时间已达到或超过上车站发车时刻 | 409 | `DEPARTURE_PASSED` |
| 任一覆盖相邻区间余量不足 | 409 | `INVENTORY_INSUFFICIENT` |
| 引用的“车次 + 席别 + OD”缺少完整票价配置 | 409 | `FARE_NOT_CONFIGURED` |
| 乐观锁版本冲突、死锁等可重试技术冲突在有限重试后仍失败 | 409 | `CONCURRENCY_CONFLICT` |
| 同键不同请求内容 | 409 | `IDEMPOTENCY_CONFLICT` |

缺少完整票价配置的席别/OD 返回 409 `FARE_NOT_CONFIGURED`；不创建订单、不扣库存，也不创建金额为 0 或 null 的订单（FARE-004）。

### 3.3 `GET /api/orders/{id}` — 查看订单

不需要幂等键或请求体。成功返回 200 和订单对象；找不到订单返回 404 `ORDER_NOT_FOUND`。订单处于待支付、已出票或已取消时都按当前已提交状态返回；到期但清理尚未提交时仍可能返回 `PENDING_PAYMENT`（TMO-005）。

### 3.4 `POST /api/orders/{id}/pay` — 模拟支付

请求头：`Idempotency-Key: <本次支付意图的唯一字符串>`。请求体必须为空；携带 JSON 字段按 400 `VALIDATION_ERROR` 拒绝，尤其不接受客户端金额。

成功返回 200 和支付后的订单对象：`status` 为 `TICKETED`，`ticket` 为票对象（见 3.6）。同一键、同一订单重放时返回首次记录的 HTTP 状态与响应体（成功、参数错误或业务拒绝都同样重放），不重新执行。一个新支付键遇到 `TICKETED` 或 `CANCELLED` 返回 409 `ORDER_NOT_PAYABLE`；遇到已到期但仍待支付的订单返回 409 `ORDER_EXPIRED`；订单不存在返回 404 `ORDER_NOT_FOUND`。支付键指向另一个订单属于同键不同内容，返回 409 `IDEMPOTENCY_CONFLICT`；乐观锁或死锁重试耗尽返回 409 `CONCURRENCY_CONFLICT`，不产生票或库存变化。

### 3.5 `GET /api/orders` — 列出演示用户订单

不需要幂等键。返回 200 和订单对象数组，按 `createdAt` 降序、同一时刻按 `id` 降序；首版不分页。没有订单时返回 `[]`。该端点用于刷新网页后重新进入订单详情。

### 3.6 订单与票对象

订单对象的字段：

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | string | 订单不透明 ID。 |
| `status` | string | `PENDING_PAYMENT` / `TICKETED` / `CANCELLED`。 |
| `trainNo` | string | 车次号。 |
| `runDate` | string | 运行日。 |
| `seatClass` | string | 席别名称，例如 `二等座`。 |
| `fromStation` / `toStation` | string | 上/下车站代码。 |
| `departureAt` / `arrivalAt` | string | 所选 OD 的上车站发车、下车站到达时间。 |
| `passengerName` | string | 预置演示乘车人的固定虚构姓名。 |
| `unitPrice` / `amount` | integer | 下单时快照的单价和金额，整数人民币元；首版二者相等。 |
| `createdAt` / `expiresAt` | string | 创建时间和支付截止时间。 |
| `ticket` | object 或 null | 未出票为 null；已出票为票对象。 |

票对象：

- `ticketNo`：不透明票号；
- `issuedAt`：出票时间；
- `trainNo`、`runDate`、`seatClass`、`fromStation`、`toStation`、`departureAt`、`arrivalAt`：票面对应的行程信息；
- `passengerName`：预置演示乘车人的固定虚构姓名；
- `unitPrice`、`amount`：下单时快照的金额。

票对象没有座位号、车厢号、选座字段或证件号字段。

## 4. 错误模型

所有 API 业务错误统一返回：

```json
{
  "code": "INVENTORY_INSUFFICIENT",
  "message": "库存不足",
  "details": {}
}
```

- `code` 是稳定、机器可判断的字符串；前端和测试应优先判断它，不要依赖 `message` 文案。
- `message` 是面向人的中文说明，可调整文案。
- `details` 可选，结构随错误码变化；校验错误可列出字段问题。不得包含堆栈、SQL、数据库表名等内部信息。
- HTTP 状态码与业务错误码同时存在；客户端不能只看 HTTP 状态而忽略 `code`。

错误码清单：

| 错误码 | HTTP | 触发情况 |
|---|---:|---|
| `VALIDATION_ERROR` | 400 | 参数或 JSON 字段缺失、非法、类型错误、未知字段、路线不适用于该车次；查询日期格式错误、查询站不存在的情况也归入参数校验错误。 |
| `IDEMPOTENCY_KEY_REQUIRED` | 400 | 下单或支付缺少 `Idempotency-Key`，或键为空白。 |
| `ORDER_NOT_FOUND` | 404 | 查看或支付不存在的订单。 |
| `TRAIN_RUN_NOT_FOUND` | 404 | 下单引用的车次或运行实例不存在。 |
| `SEAT_CLASS_NOT_FOUND` | 404 | 下单引用的席别在该车次不存在。 |
| `INVENTORY_INSUFFICIENT` | 409 | 任一覆盖相邻区间余量不足。 |
| `FARE_NOT_CONFIGURED` | 409 | 下单引用的“车次 + 席别 + OD”缺少完整票价配置；不创建订单、不扣库存，不生成 0 元或 null 金额订单。 |
| `DEPARTURE_PASSED` | 409 | 下单时服务器时间已达到或超过上车站发车时刻。 |
| `CONCURRENCY_CONFLICT` | 409 | 乐观锁版本冲突或死锁等可重试技术冲突在有限重试后仍失败；无业务副作用。该确定性失败会按 IDM-004 记录，重新尝试须换新幂等键。 |
| `ORDER_EXPIRED` | 409 | 支付时订单仍为待支付，但已到期；即使清理未提交也必须返回此拒绝。 |
| `ORDER_NOT_PAYABLE` | 409 | 用新的支付意图支付已取消或已出票订单。 |
| `IDEMPOTENCY_CONFLICT` | 409 | 同一幂等键对应不同请求内容，包括支付键绑定到另一个订单。 |
| `INTERNAL_ERROR` | 500 | 未预期的服务端错误；只返回通用说明，不泄露堆栈或 SQL。 |

未知路由、错误的 HTTP 方法等框架级错误可按框架的 404/405 返回；业务验收以已定义端点和错误码为准。

## 5. 幂等、并发和状态语义的 API 展现

- 创建：数据库唯一约束和事务保证同一作用域和同一请求指纹只产生一次效果；首次成功为 201，重放为原 201 和原订单。参数错误、业务拒绝（包括库存不足）也按原 HTTP 状态与响应体重放，不重新执行；两个并发同键请求都只能看到同一份结果。
- 支付：同一订单、同一支付键的重复或并发请求只有一次 `PENDING_PAYMENT → TICKETED`；重放返回首次记录的原响应（包括拒绝）。不同支付键或新意图不能绕开终态和到期规则。
- 支付与超时清理并发时，API 最终读到的订单状态与库存必须符合 ORD-010：支付返回成功则订单 `TICKETED` 且库存保持扣减；超时清理先完成则支付收到 409 `ORDER_EXPIRED` / `ORDER_NOT_PAYABLE` 且不产生票。API 层测试要同时断言响应和数据库状态/库存/票数。
- 乐观锁或死锁重试用尽返回 409 `CONCURRENCY_CONFLICT` 且无副作用；该失败按本次幂等键记录，客户端重新尝试时换新键。并发请求可能因该冲突失败，也可能在重试后看到库存不足等正常业务拒绝（见 [10 技术设计](./10-concurrency-and-test-design.md)）。
- 幂等记录：所有带有效幂等键请求的确定性响应（成功、参数校验失败、业务拒绝）都保留 24 小时；满 24 小时后旧记录失效，同一键按新请求处理。这个行为由 IDM-004 约束，不在 HTTP 层另设例外。
- 未预期的 5xx 不作为确定性响应记录：事务回滚，客户端可以用同一幂等键重试；具体边界见 [10 技术设计](./10-concurrency-and-test-design.md)。
- 同一演示乘车人的重复购票与行程冲突不设 API 校验；同一运行实例、同一日期或重叠时间的订单只要库存、售票时间和状态允许即可创建（ORD-017）。

## 6. 最小网页规格

### 6.1 技术形态与视图

- Spring Boot 托管静态资源；首版只使用 `index.html`、`styles.css`、`app.js` 三个静态文件，使用原生 JavaScript 和 `fetch`，不引入 Node、打包器或前端框架。
- 页面只做三块**主流程视图**：查询视图、订单确认视图、订单详情/支付结果视图。订单详情视图在支付成功后复用为支付结果视图。
- 查询视图中包含“我的订单”区块，调用 `GET /api/orders`，用于刷新后重新进入已有订单；不另做登录、取消、退票或后台管理页面。
- 手动刷新订单状态或查询结果，不要求自动轮询和 WebSocket；“刷新状态”按钮可以重新调用对应 GET。
- 页面显示的时间以服务端返回的值为准，支付和下单时间边界以服务端校验为准，不能由浏览器本地时钟或隐藏字段决定。

### 6.2 查询视图

输入上车站、下车站和上车站发车日期：车站使用包含演示站点 A、B、C、D 的选择控件，日期使用日期输入控件且不设默认值。点击“查询”调用 `GET /api/trains`。结果展示车次号、运行日、上/下车站、到发日期时间、历时，以及每个席别的名称、可售张数和票价；可售数为 0 的席别仍显示，预订按钮禁用，服务端必须再次校验库存。无结果时展示明确空状态，不显示成错误。

### 6.3 订单确认视图

点击某个席别的“预订”进入确认视图；在提交前展示车次、运行日、上/下车站、到发时间、席别、预置演示乘车人、单价、数量 1 和金额，用户点击“确认下单”后才调用 `POST /api/orders`。页面不提供乘车人姓名、证件号、票数或金额输入框。

每次确认下单意图生成一个 `Idempotency-Key`；按钮在请求进行中禁用，网络结果不确定后的重试必须复用同一键和同一请求内容。服务端返回确定成功后进入订单详情视图；参数校验失败或业务拒绝时留在确认视图（或返回查询视图）并展示错误。收到确定性 4xx 后，该键的结果已经记录：页面不得自动用原键重放，也不能用原键提交修改后的内容；用户修改或重新确认时生成新键。

### 6.4 订单详情/支付结果视图

展示订单 ID、状态、车次与 OD、到发时间、席别、预置演示乘车人、单价、金额、创建时间、到期时间；`TICKETED` 时展示票号和完整票面信息，`CANCELLED` 时显示已取消及库存释放提示，不展示支付按钮。`PENDING_PAYMENT` 时展示“立即支付”按钮；点击后为本次支付意图生成新的 `Idempotency-Key`，调用 `POST /api/orders/{id}/pay`，进行中禁用按钮，网络结果不确定时重试复用同一键。支付返回确定性 4xx（包括 400、409 到期、状态冲突、幂等冲突）后展示原错误并重新获取订单，不自动复用该键；若订单仍待支付且用户再次发起支付，应生成新键，不把按钮状态估计当成业务状态。

“我的订单”中的条目可点击进入该视图；刷新后仍由 `GET /api/orders` 恢复入口。页面显示固定演示乘车人姓名，不显示任何证件号输入或字段。

## 7. 实现边界

以下细节随 D-034 一并确认为实现基线：

1. 字段名与集合、金额使用整数人民币元、日期时间带 `+08:00` 偏移、订单 ID 按不透明字符串展示。
2. JSON 请求体严格拒绝未知字段；查询只校验 `from`、`to`、`date`，未识别的查询参数忽略。
3. 错误码按第 4 节；`TRAIN_RUN_NOT_FOUND` / `SEAT_CLASS_NOT_FOUND` 使用 404；缺少票价配置使用 409 `FARE_NOT_CONFIGURED`。
4. 创建成功返回 `Location: /api/orders/{id}`；订单列表按 `createdAt`、`id` 降序且不分页；票号在票对象中返回。
5. 网页使用 `index.html`、`styles.css`、`app.js` 三个文件；查询车站为 A、B、C、D 选择控件，日期不设默认值。

并发事务边界、重试参数、幂等记录落表和 CI 细节见 [10 并发与测试技术设计](./10-concurrency-and-test-design.md)。本文已作为 API 层测试和实现的依据。
