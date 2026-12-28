# Replica12306 验证报告

> 日期：2026-12-28  
> 规格基线：[spec/README.md](../spec/README.md)（v1.0）  
> 状态：首版核心流程已实现；真实 MySQL 自动化测试全部通过；GitHub Actions 已实际运行成功。

## 1. 环境

| 项 | 值 |
|---|---|
| 操作系统 | Windows 11 |
| Java | Temurin 17.0.20 |
| Maven | Apache Maven 3.9.16 |
| Spring Boot | 3.5.16 |
| MyBatis starter | 3.0.5 |
| 数据库 | 本机 MySQL 8.0.46，InnoDB |
| 测试库/账号 | `replica12306_test` / `replica12306_test_user` |
| 开发库/账号 | `replica12306` / `replica12306_app_user` |
| 浏览器 E2E | 本机 Google Chrome，无头模式，playwright-core |

测试和开发凭据只保存在被 `.gitignore` 忽略的 `.local/db.env`，不写入仓库。

## 2. 真实 MySQL 自动化测试

执行命令（通过 `.local/db.env` 注入测试库环境变量）：

```text
mvn -B clean verify
```

实际结果：

```text
Tests run: 48, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
Total time: 27.394 s
```

日志保存在本机 `.local/verify.log`（被忽略，不提交）。

测试类明细：

| 测试类 | 测试数 | 主要覆盖 |
|---|---:|---|
| `QueryIntegrationTest` | 7 | 查询字段、全部匹配车次排序、跨日、经停站、历史日期、非法参数、缺价席别、查询不扣库存 |
| `OrderCreationIntegrationTest` | 11 | 下单成功与价格快照、同键重放、键冲突、独立意图、参数失败记录、库存不足整体失败、发车边界、不存在资源、24 小时幂等过期、重复购票 |
| `PaymentCleanupIntegrationTest` | 12 | 支付出票、到期边界、未清理前库存占用、支付重放、终态互斥、未知订单、支付校验、已出票不释放、重复清理、票面字段、状态生命周期 |
| `ConcurrencyIntegrationTest` | 5 | 同键并发下单/支付、最后一张票竞争、并发清理只释放一次、支付与清理竞态 |
| `OrderQueryAndContractIntegrationTest` | 5 | 订单列表排序、订单 404、缺少参数、损坏 JSON 的幂等记录、24 小时过期后同键作为新请求 |
| `InventoryAndAtomicityIntegrationTest` | 2 | `remaining = N − 活跃订单覆盖数`；订单插入失败时库存、运行实例、幂等记录全部回滚 |
| `OptimisticLockRetryExhaustionIntegrationTest` | 1 | 版本更新连续失败时恰好 5 次尝试，409 `CONCURRENCY_CONFLICT` 且无业务副作用 |
| `AppPropertiesDefaultsTest` | 1 | 默认 TTL 15 分钟、清理周期 1 秒、幂等保留 24 小时、5 次尝试与 20ms 基础退避 |
| `SchedulerCleanupIntegrationTest` | 1 | 真实后台调度器：2 秒 TTL、每秒扫描、到期后 5 秒内取消并释放库存 |
| `StaticPageIntegrationTest` | 3 | `index.html`/`styles.css`/`app.js` 由 Spring Boot 托管，页面包含三块视图且无取消入口 |

说明：

- 全部事务、并发和幂等测试都使用真实 MySQL 8。`InventoryAndAtomicityIntegrationTest` 和 `OptimisticLockRetryExhaustionIntegrationTest` 用 Mockito spy 只在指定调用点制造失败或版本影响行数 0；数据库读写与事务回滚仍是真实执行（spec/05 TST-002、TST-012）。
- `InventoryAndAtomicityIntegrationTest` 故意触发一次模拟订单插入异常，因此测试日志会看到一条 API 500 的预期错误日志；该测试的断言是回滚后无订单、无库存、无运行实例、无幂等记录，测试结果为通过。
- 测试数据库在每例前按外键顺序清理并重新导入虚构种子；测试间不共享业务状态（TST-005）。

## 3. 浏览器端到端

应用由 `scripts/run-dev.ps1` 启动，地址 <http://127.0.0.1:8080/>；随后执行：

```text
$env:NODE_PATH = "$PWD\.local\e2e\node_modules"
node scripts\e2e-smoke.cjs
```

实际输出：

```text
E2E_OK date=2027-01-27 ticketNo=1b79c227-44eb-4331-bea2-372f0451dadd url=http://127.0.0.1:8080/#query
```

脚本实际经过的流程：

1. 打开网页，选择上车站 A、下车站 D、未来日期 2027-01-27；
2. 点击查询，找到 G1 的二等座并点击“预订”；
3. 确认页显示固定演示乘车人和金额，点击“确认下单”；
4. 订单详情显示 `PENDING_PAYMENT`，金额 ¥130；
5. 点击“立即支付”，状态变为“已出票”并显示票号；
6. 返回查询视图，“我的订单”区块显示该订单。

截图证据（本地生成，位于被忽略的 `target/e2e/`）：

- `target/e2e/detail-ticketed.png`
- `target/e2e/query-and-orders.png`

测试后应用进程已停止，8080 端口已释放。

## 4. GitHub Actions

- 工作流：[.github/workflows/ci.yml](../.github/workflows/ci.yml)，在 push 与 pull_request 时运行 `mvn -B verify`，使用 MySQL 8 服务容器并上传 surefire 报告。
- 远程仓库：<https://github.com/jianhuahe235/Replica12306>。
- 首次实际运行：工作流 `CI`，run ID `52292626872`，提交 `aed1ef04f346c049ed60c951631a2ea287012882`，事件 `push`，状态 `completed`，结论 `success`。
- 运行链接：<https://github.com/jianhuahe235/Replica12306/actions/runs/52292626872>。
- 查询到的 test job 所有步骤（环境启动、MySQL 容器、Maven 测试、报告上传）均为 `success`。

## 5. 规格追踪与覆盖

- 对 [spec/06-test-cases.md](../spec/06-test-cases.md) 中 109 条候选 TC：
  - **63 条**已在测试源码中被引用（测试类注释、`@DisplayName` 或脚本注释），对应测试全部通过；
  - **46 条**尚未自动化，保留在台账中，不标记为通过。
- 50 条已确认行为规则（QRY/INV/ORD/FARE/TMO/IDM）均有至少一个自动化测试覆盖。
- 规格依据和中文注释写在每个源码、配置、SQL、脚本文件头；测试文件和脚本使用 `TC-*` 编号和 `spec/*.md` 章节号追溯。

## 6. 已知缺口

- 剩余 46 条候选用例尚未自动化，主要涉及更多并发排列、边界夹具、版本冲突注入的正向重试、清理版本冲突和网页超时释放的 E2E 场景。
- E2E 脚本不在 Maven/CI 中自动执行；它需要运行中的应用、本机 Chrome 和本地安装的 `playwright-core`。
- 在本机真实调度器测试中，取消发生时间没有单独落库，测试用“检测到 CANCELLED 时的数据库时间 − expiresAt ≤ 5 秒”作为保守上界；实现上到期后最大延迟要求由自动清理事务与测试共同约束。

## 7. 复现

1. 按根目录 [README.md](../README.md) 创建数据库、账号和 `.local/db.env`；
2. 执行 `powershell -ExecutionPolicy Bypass -File scripts\test.ps1` 或手动 `mvn -B clean verify`；
3. 如需浏览器验证，启动应用后按根 README 的 E2E 小节运行脚本；
4. 推送到远程仓库后，在 GitHub Actions 页面查看最新 CI 运行；当前远程仓库已可触发该工作流。
