/*
 * 规格依据：
 * - spec/09-api-and-web-spec.md §6（查询、订单确认、订单详情/支付结果三块视图）
 * - spec/06-test-cases.md TC-E2E-001（查询→确认下单→支付出票→再次查询）
 * - spec/06-test-cases.md TC-E2E-003（无登录，使用预置演示用户）
 *
 * 运行前提：
 * 1. 应用已在 APP_URL（默认 http://127.0.0.1:8080）启动；
 * 2. 本机已安装 Chrome；
 * 3. 先执行 npm install --prefix .local/e2e playwright-core，运行时设置 NODE_PATH 指向 .local/e2e/node_modules；
 * 4. 使用一个未来日期查询，种子数据每日开行。脚本只做浏览器无头自动化，不参与前端构建。
 */
const fs = require("node:fs");
const path = require("node:path");
const { chromium } = require("playwright-core");

const APP_URL = process.env.APP_URL || "http://127.0.0.1:8080";
const CHROME_PATH = process.env.CHROME_PATH || "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe";

function assert(condition, message) {
    if (!condition) {
        throw new Error("E2E 断言失败：" + message);
    }
}

(async () => {
    // 查询日期取未来日期，避免随着系统日期推移变成历史日期（QRY-010）。
    const queryDate = new Date(Date.now() + 30 * 24 * 3600 * 1000).toISOString().slice(0, 10);
    const screenshotDir = path.join("target", "e2e");
    fs.mkdirSync(screenshotDir, { recursive: true });
    const browser = await chromium.launch({ headless: true, executablePath: CHROME_PATH });
    try {
        const page = await browser.newPage();
        await page.goto(APP_URL + "/", { waitUntil: "networkidle" });
        assert((await page.title()).includes("Replica12306"), "页面标题");
        await page.waitForSelector("#query-view:not([hidden])");

        // 查询视图：站点选择控件 + 日期输入（09 §6.2）。
        await page.selectOption("#query-from", "A");
        await page.selectOption("#query-to", "D");
        await page.fill("#query-date", queryDate);
        await page.click("#query-submit");
        await page.waitForSelector("#query-results .train-result");

        const train = page.locator("#query-results .train-result").filter({ hasText: "G1" });
        assert(await train.count() === 1, "查询应包含 G1");
        const seatRow = train.locator(".seat-row").filter({ hasText: "二等座" });
        assert(await seatRow.count() === 1, "G1 应有二等座席别");
        await seatRow.locator("button").click();

        // 订单确认视图：必须点击“确认下单”才调用 POST /api/orders（09 §6.3）。
        await page.waitForSelector("#confirm-view:not([hidden])");
        assert((await page.locator("#confirm-view").textContent()).includes("演示乘客"), "固定演示乘车人");
        await page.click("#confirm-submit");

        // 订单详情/支付结果视图：创建后应显示待支付和金额（09 §6.4）。
        await page.waitForSelector("#detail-view:not([hidden])");
        await page.waitForFunction(() => (document.querySelector("#detail-status")?.textContent || "").includes("待支付"));
        assert((await page.textContent("#detail-amount")).includes("130"), "G1 A→D 二等座金额应为 130");
        await page.click("#pay-button");

        // 支付成功即出票：状态变为“已出票”，并出现票号（ORD-004）。
        await page.waitForFunction(() => (document.querySelector("#detail-status")?.textContent || "").includes("已出票"));
        assert(await page.isVisible("#ticket-section"), "支付后应展示电子票");
        const ticketNo = (await page.textContent("#ticket-no")).trim();
        assert(ticketNo && ticketNo !== "—", "应有票号");
        await page.screenshot({ path: path.join(screenshotDir, "detail-ticketed.png"), fullPage: true });

        // 返回查询视图：“我的订单”区块通过 GET /api/orders 恢复入口（09 §6.2、§6.4）。
        await page.click("#detail-back");
        await page.waitForSelector("#query-view:not([hidden])");
        await page.waitForSelector("#orders-list .order-item");
        assert(await page.locator("#orders-list .order-item").count() >= 1, "我的订单应至少有一条");

        await page.screenshot({ path: path.join(screenshotDir, "query-and-orders.png"), fullPage: true });
        console.log("E2E_OK date=" + queryDate + " ticketNo=" + ticketNo + " url=" + page.url());
    } finally {
        await browser.close();
    }
})().catch(error => {
    console.error(error);
    process.exitCode = 1;
});
