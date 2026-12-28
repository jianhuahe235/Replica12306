# Replica12306 学习版

按 [规格基线 v1.0](spec/README.md) 实现的学习型 12306 核心流程：

**余票查询 → 下单占库存 → 模拟支付出票 → 到期未支付自动取消并释放库存。**

首版交付后端 REST API 与一个不使用前端框架或 Node 构建的最小网页。当前实现已通过真实 MySQL 8 自动化测试和本机 Chrome 端到端流程；完整证据见 [验证报告](docs/verification-report.md)。

## 已实现

- `GET /api/trains`：任意经停站查询、跨日、按上车站日期、至少两趟车匹配排序、缺价席别不发售。
- `POST /api/orders`：一单一票、预置演示乘车人、价格快照、`Idempotency-Key` 幂等、区间库存版本号乐观锁、整事务有限重试。
- `POST /api/orders/{id}/pay`：模拟支付成功即出票，到期边界严格拒绝，支付幂等键绑定订单。
- `GET /api/orders/{id}`、`GET /api/orders`：订单详情与演示用户订单列表，新订单在前。
- 后台到期清理：默认每秒扫描，到期后最多 5 秒内取消并释放库存；清理幂等，永不释放已出票订单。
- 最小网页：查询、订单确认、订单详情/支付结果三块视图，查询页含“我的订单”；只用 `index.html`、`styles.css`、`app.js`。
- 真实 MySQL 自动化测试；GitHub Actions 工作流已在 [.github/workflows/ci.yml](.github/workflows/ci.yml) 配置。

规格规则见 [spec/01-scope-and-domain.md](spec/01-scope-and-domain.md)、[spec/02-query-spec.md](spec/02-query-spec.md)、[spec/03-inventory-spec.md](spec/03-inventory-spec.md)、[spec/04-order-spec.md](spec/04-order-spec.md)、[spec/09-api-and-web-spec.md](spec/09-api-and-web-spec.md)、[spec/10-concurrency-and-test-design.md](spec/10-concurrency-and-test-design.md)。

## 环境

- Java 17（Temurin 17.0.20）
- Maven 3.9.16
- MySQL 8（本机 8.0.46）
- 浏览器端到端验证可选：Node.js、Chrome、`playwright-core`（仅测试工具，不参与网页构建）

## 本地数据库

Spring Boot 启动和测试时会自动执行 [schema.sql](src/main/resources/db/schema.sql) 与 [seed.sql](src/main/resources/db/seed.sql)，无需手工建表。数据库本身和账号需要先创建，例如用有管理权限的本地账号执行：

```sql
CREATE DATABASE replica12306 CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE replica12306_test CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE USER 'replica12306_app_user'@'127.0.0.1' IDENTIFIED BY '<app_password>';
CREATE USER 'replica12306_test_user'@'127.0.0.1' IDENTIFIED BY '<test_password>';

GRANT ALL PRIVILEGES ON replica12306.* TO 'replica12306_app_user'@'127.0.0.1';
GRANT ALL PRIVILEGES ON replica12306_test.* TO 'replica12306_test_user'@'127.0.0.1';
FLUSH PRIVILEGES;
```

如果本机客户端使用 `localhost` 而非 `127.0.0.1`，相应创建 `@'localhost'` 的账号即可。不要把任何真实密码写进仓库。

在项目根目录创建被 `.gitignore` 忽略的 `.local/db.env`：

```dotenv
REPLICA_DB_URL=jdbc:mysql://127.0.0.1:3306/replica12306?useUnicode=true&characterEncoding=utf8&connectionTimeZone=Asia%2FShanghai&useSSL=false&allowPublicKeyRetrieval=true
REPLICA_DB_USERNAME=replica12306_app_user
REPLICA_DB_PASSWORD=<app_password>
REPLICA_TEST_DB_URL=jdbc:mysql://127.0.0.1:3306/replica12306_test?useUnicode=true&characterEncoding=utf8&connectionTimeZone=Asia%2FShanghai&useSSL=false&allowPublicKeyRetrieval=true
REPLICA_TEST_DB_USERNAME=replica12306_test_user
REPLICA_TEST_DB_PASSWORD=<test_password>
```

## 运行

```powershell
powershell -ExecutionPolicy Bypass -File scripts\run-dev.ps1
```

然后打开 <http://127.0.0.1:8080/>。脚本从 `.local/db.env` 加载本地凭据，不打印密码。默认 TTL 15 分钟，后台清理每秒扫描，配置见 [application.yml](src/main/resources/application.yml) 与 [spec/10-concurrency-and-test-design.md](spec/10-concurrency-and-test-design.md)。

## 测试

真实 MySQL 测试需要先安装依赖并至少运行一次编译；首次运行会下载 Maven 依赖：

```powershell
powershell -ExecutionPolicy Bypass -File scripts\test.ps1
```

等价的手动命令（已设置六个 `REPLICA_*` 环境变量）：

```powershell
mvn -B clean verify
```

2026-12-28 的实测结果：

- `mvn -B clean verify`：**48 个测试，0 失败、0 错误、0 跳过，BUILD SUCCESS**。
- 测试使用真实 MySQL 8；事务、并发、幂等和故障回滚不使用 H2 或内存数据库替代。
- 自动化测试源码引用了 **63/109** 条候选用例，覆盖 **50/50** 条行为规则。剩余 46 条候选用例仍待在测试台账中逐条自动化。
- 完整命令、测试类明细、规则覆盖与已知缺口见 [docs/verification-report.md](docs/verification-report.md) 和 [spec/06-test-cases.md](spec/06-test-cases.md)。

## 浏览器端到端验证

先在一个终端启动应用，再运行：

```powershell
npm install --prefix .local/e2e playwright-core
$env:NODE_PATH = "$PWD\.local\e2e\node_modules"
node scripts\e2e-smoke.cjs
```

脚本使用本机 Chrome 无头模式，依次验证：查询 G1 → 点击预订 → 确认下单 → 待支付订单 → 支付出票 → 查看电子票 → 返回“我的订单”。可用 `CHROME_PATH`、`APP_URL` 覆盖默认路径。脚本仅用于测试自动化，不是网页运行时依赖。

## CI

GitHub Actions 工作流在推送或拉取请求时执行 `mvn -B verify`，使用 MySQL 8 服务容器并上传 surefire 报告。CI 测试凭据是工作流内临时虚构值，不是真实环境密码。

远程仓库为 [jianhuahe235/Replica12306](https://github.com/jianhuahe235/Replica12306)。2026-12-28 首次推送提交 `aed1ef0` 后，GitHub Actions 实际运行成功：工作流 `CI`、run `52292626872`，test job 的真实 MySQL 测试与 surefire 报告上传步骤均为 `success`。[查看该次运行](https://github.com/jianhuahe235/Replica12306/actions/runs/52292626872)。

## 目录

```text
src/main/java/com/replica12306  后端源码（控制器、服务、Mapper、配置、模型）
src/main/resources/db           schema.sql、seed.sql
src/main/resources/static       index.html、styles.css、app.js
src/test/java                    真实 MySQL 集成测试与单元测试
scripts                         本地测试、启动、浏览器 E2E 脚本
spec/                            v1.0 规格基线与测试台账
docs/verification-report.md      实际测试和 E2E 证据
```
