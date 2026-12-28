/*
 * 规格依据：
 * - spec/09-api-and-web-spec.md §6（三块视图、手动刷新、无自动轮询）
 * - spec/09-api-and-web-spec.md §6.2 ~ §6.4（查询、确认、订单详情/支付结果交互）
 * - spec/04-order-spec.md IDM-004（每次下单/支付意图一个 Idempotency-Key；
 *   网络不确定时同键重试；收到确定性 4xx 后不得复用原键重新提交）
 * - spec/09-api-and-web-spec.md §4（错误体 code/message）
 * 页面不保存凭据，不使用前端框架或构建工具，只通过 fetch 调本地 /api。
 */
const STATUS_LABELS = {
    PENDING_PAYMENT: "待支付",
    TICKETED: "已出票",
    CANCELLED: "已取消"
};
const DEMO_PASSENGER = "演示乘客";

const state = {
    pendingBooking: null,
    createAttempt: null,
    currentOrderId: null,
    currentOrder: null,
    payAttempt: null
};

class UiRequestError extends Error {
    constructor(message, status, network) {
        super(message);
        this.status = status;
        this.network = network;
    }
}

function byId(id) {
    return document.getElementById(id);
}

function setText(id, value) {
    byId(id).textContent = value === null || value === undefined || value === "" ? "—" : String(value);
}

function formatTime(value) {
    if (!value) {
        return "—";
    }
    // 展示服务端返回的字符串，不按浏览器本地时钟重算业务时间。
    return String(value).replace("T", " ");
}

function formatMoney(value) {
    return value === null || value === undefined ? "—" : "¥" + value;
}

function showError(elementId, message) {
    const element = byId(elementId);
    element.textContent = message;
    element.hidden = false;
}

function hideError(elementId) {
    const element = byId(elementId);
    element.textContent = "";
    element.hidden = true;
}

async function responseError(response) {
    try {
        const body = await response.json();
        if (body && body.code) {
            return "[" + body.code + "] " + (body.message || "请求失败");
        }
        return "请求失败（HTTP " + response.status + "）";
    } catch (ignored) {
        return "请求失败（HTTP " + response.status + "）";
    }
}

async function apiFetch(url, options) {
    let response;
    try {
        response = await fetch(url, options);
    } catch (networkFailure) {
        throw new UiRequestError("网络异常，请确认服务已启动后再重试", 0, true);
    }
    if (!response.ok) {
        const message = await responseError(response);
        throw new UiRequestError(message, response.status, false);
    }
    if (response.status === 204) {
        return null;
    }
    return response.json();
}

function newIdempotencyKey() {
    if (window.crypto && typeof window.crypto.randomUUID === "function") {
        return window.crypto.randomUUID();
    }
    // 仅用于不支持 crypto.randomUUID 的旧浏览器；键仍然每次不同。
    return "key-" + Date.now() + "-" + Math.random().toString(16).slice(2);
}

function showView(viewId) {
    for (const id of ["query-view", "confirm-view", "detail-view"]) {
        byId(id).hidden = id !== viewId;
    }
    window.scrollTo({ top: 0, behavior: "instant" });
}

function statusLabel(status) {
    return STATUS_LABELS[status] || status;
}

/* ------------------------- 查询视图 ------------------------- */

async function runQuery(event) {
    event.preventDefault();
    hideError("query-error");
    const results = byId("query-results");
    const submit = byId("query-submit");
    const params = new URLSearchParams({
        from: byId("query-from").value,
        to: byId("query-to").value,
        date: byId("query-date").value
    });
    submit.disabled = true;
    results.replaceChildren();
    try {
        const trains = await apiFetch("/api/trains?" + params.toString());
        renderQueryResults(trains);
    } catch (error) {
        renderQueryResults([]);
        showError("query-error", error.message);
    } finally {
        submit.disabled = false;
    }
}

function renderQueryResults(trains) {
    const container = byId("query-results");
    container.replaceChildren();
    if (!Array.isArray(trains) || trains.length === 0) {
        const empty = document.createElement("p");
        empty.className = "empty";
        empty.textContent = "没有符合条件的车次";
        container.append(empty);
        return;
    }
    for (const train of trains) {
        const article = document.createElement("article");
        article.className = "train-result";
        const heading = document.createElement("h3");
        heading.textContent = train.trainNo + " · " + train.fromStation + " → " + train.toStation;
        article.append(heading);

        const meta = document.createElement("p");
        meta.className = "meta";
        meta.textContent = "运行日 " + train.runDate
            + " · 发车 " + formatTime(train.departureAt)
            + " · 到达 " + formatTime(train.arrivalAt)
            + " · 历时 " + train.durationMinutes + " 分钟";
        article.append(meta);

        if (!Array.isArray(train.seatClasses) || train.seatClasses.length === 0) {
            const emptySeat = document.createElement("p");
            emptySeat.className = "empty";
            emptySeat.textContent = "暂无可售票席别";
            article.append(emptySeat);
        } else {
            for (const seat of train.seatClasses) {
                const row = document.createElement("div");
                row.className = "seat-row";
                const info = document.createElement("span");
                info.textContent = seat.seatClass + " · 可售 " + seat.availability + " 张 · "
                    + formatMoney(seat.unitPrice);
                const book = document.createElement("button");
                book.type = "button";
                book.className = "primary";
                book.textContent = "预订";
                book.disabled = seat.availability <= 0;
                book.addEventListener("click", () => beginConfirm(train, seat));
                row.append(info, book);
                article.append(row);
            }
        }
        container.append(article);
    }
}

/* ------------------------- 订单确认视图 ------------------------- */

function beginConfirm(train, seat) {
    state.pendingBooking = { train, seat };
    state.createAttempt = null;
    hideError("confirm-error");
    setText("confirm-train", train.trainNo);
    setText("confirm-run-date", train.runDate);
    setText("confirm-route", train.fromStation + " → " + train.toStation);
    setText("confirm-departure", formatTime(train.departureAt));
    setText("confirm-arrival", formatTime(train.arrivalAt));
    setText("confirm-seat", seat.seatClass);
    setText("confirm-price", formatMoney(seat.unitPrice));
    setText("confirm-amount", formatMoney(seat.unitPrice));
    byId("confirm-submit").textContent = "确认下单";
    showView("confirm-view");
}

async function submitCreate() {
    if (!state.pendingBooking) {
        showError("confirm-error", "请先选择要预订的车次和席别");
        return;
    }
    const { train, seat } = state.pendingBooking;
    // 一个确认意图一个键；只有网络不确定/5xx 重试时才复用同一个键。
    if (state.createAttempt === null) {
        state.createAttempt = {
            key: newIdempotencyKey(),
            body: {
                trainNo: train.trainNo,
                runDate: train.runDate,
                seatClass: seat.seatClass,
                fromStation: train.fromStation,
                toStation: train.toStation
            }
        };
    }
    const attempt = state.createAttempt;
    const button = byId("confirm-submit");
    hideError("confirm-error");
    button.disabled = true;
    try {
        const order = await apiFetch("/api/orders", {
            method: "POST",
            headers: {
                "Content-Type": "application/json",
                "Idempotency-Key": attempt.key
            },
            body: JSON.stringify(attempt.body)
        });
        state.createAttempt = null;
        state.pendingBooking = null;
        showOrder(order, true);
    } catch (error) {
        showError("confirm-error", error.message);
        if (!error.network && error.status >= 400 && error.status < 500) {
            // 4xx 是确定性拒绝，原键结果已经记录；用户重新确认必须用新键。
            state.createAttempt = null;
        }
        button.textContent = state.createAttempt ? "重试下单" : "确认下单";
    } finally {
        button.disabled = false;
    }
}

/* ------------------------- 订单详情/支付结果视图 ------------------------- */

function showOrder(order, updateHash) {
    state.currentOrder = order;
    state.currentOrderId = order.id;
    hideError("detail-error");
    setText("detail-id", order.id);
    setText("detail-status", statusLabel(order.status));
    setText("detail-train", order.trainNo);
    setText("detail-run-date", order.runDate);
    setText("detail-route", order.fromStation + " → " + order.toStation);
    setText("detail-departure", formatTime(order.departureAt));
    setText("detail-arrival", formatTime(order.arrivalAt));
    setText("detail-seat", order.seatClass);
    setText("detail-passenger", order.passengerName);
    setText("detail-price", formatMoney(order.unitPrice));
    setText("detail-amount", formatMoney(order.amount));
    setText("detail-created", formatTime(order.createdAt));
    setText("detail-expires", formatTime(order.expiresAt));

    const ticket = order.ticket;
    const ticketSection = byId("ticket-section");
    if (ticket) {
        ticketSection.hidden = false;
        setText("ticket-no", ticket.ticketNo);
        setText("ticket-issued", formatTime(ticket.issuedAt));
        setText("ticket-train", ticket.trainNo);
        setText("ticket-route", ticket.fromStation + " → " + ticket.toStation);
        setText("ticket-seat", ticket.seatClass);
        setText("ticket-passenger", ticket.passengerName);
        setText("ticket-amount", formatMoney(ticket.amount));
    } else {
        ticketSection.hidden = true;
    }
    byId("pay-button").hidden = order.status !== "PENDING_PAYMENT";
    byId("pay-button").textContent = "立即支付";
    if (updateHash) {
        history.replaceState(null, "", "#order/" + encodeURIComponent(order.id));
    }
    showView("detail-view");
}

async function openOrder(orderId, updateHash) {
    if (state.currentOrderId !== orderId) {
        state.payAttempt = null;
    }
    state.currentOrderId = orderId;
    state.currentOrder = null;
    for (const id of [
        "detail-id", "detail-status", "detail-train", "detail-run-date", "detail-route",
        "detail-departure", "detail-arrival", "detail-seat", "detail-passenger",
        "detail-price", "detail-amount", "detail-created", "detail-expires"
    ]) {
        setText(id, "");
    }
    byId("ticket-section").hidden = true;
    byId("pay-button").hidden = true;
    hideError("detail-error");
    showView("detail-view");
    if (updateHash) {
        history.replaceState(null, "", "#order/" + encodeURIComponent(orderId));
    }
    await refreshOrder();
}

async function refreshOrder() {
    if (!state.currentOrderId) {
        return;
    }
    try {
        const order = await apiFetch("/api/orders/" + encodeURIComponent(state.currentOrderId));
        showOrder(order, false);
    } catch (error) {
        showError("detail-error", error.message);
    }
}

async function submitPay() {
    if (!state.currentOrder || state.currentOrder.status !== "PENDING_PAYMENT") {
        showError("detail-error", "当前订单不可支付");
        return;
    }
    if (!state.payAttempt || state.payAttempt.orderId !== state.currentOrderId) {
        state.payAttempt = { orderId: state.currentOrderId, key: newIdempotencyKey() };
    }
    const attempt = state.payAttempt;
    const button = byId("pay-button");
    hideError("detail-error");
    button.disabled = true;
    try {
        const paid = await apiFetch("/api/orders/" + encodeURIComponent(attempt.orderId) + "/pay", {
            method: "POST",
            headers: { "Idempotency-Key": attempt.key }
        });
        state.payAttempt = null;
        showOrder(paid, false);
    } catch (error) {
        const message = error.message;
        if (!error.network && error.status >= 400 && error.status < 500) {
            state.payAttempt = null;
            // 按 09 §6.4，确定性 4xx 后重新获取订单；错误提示仍保留给用户。
            try {
                const latest = await apiFetch("/api/orders/" + encodeURIComponent(state.currentOrderId));
                showOrder(latest, false);
            } catch (refreshFailure) {
                // 保留原始错误，刷新失败不覆盖用户最关心的错误。
            }
        }
        showError("detail-error", message);
        button.textContent = state.payAttempt ? "重试支付" : "立即支付";
    } finally {
        button.disabled = false;
    }
}

/* ------------------------- 我的订单区块 ------------------------- */

async function loadOrders() {
    hideError("orders-error");
    const container = byId("orders-list");
    try {
        const orders = await apiFetch("/api/orders");
        container.replaceChildren();
        if (!Array.isArray(orders) || orders.length === 0) {
            const empty = document.createElement("p");
            empty.className = "empty";
            empty.textContent = "暂无订单";
            container.append(empty);
            return;
        }
        for (const order of orders) {
            const item = document.createElement("article");
            item.className = "order-item";
            const heading = document.createElement("h3");
            heading.textContent = order.trainNo + " · " + order.fromStation + " → " + order.toStation
                + " · " + statusLabel(order.status);
            const meta = document.createElement("p");
            meta.className = "meta";
            meta.textContent = "运行日 " + order.runDate + " · " + order.seatClass
                + " · 金额 " + formatMoney(order.amount)
                + " · 创建 " + formatTime(order.createdAt);
            const view = document.createElement("button");
            view.type = "button";
            view.className = "secondary";
            view.textContent = "查看订单";
            view.addEventListener("click", () => openOrder(order.id, true));
            item.append(heading, meta, view);
            container.append(item);
        }
    } catch (error) {
        container.replaceChildren();
        showError("orders-error", error.message);
    }
}

/* ------------------------- 路由与事件绑定 ------------------------- */

async function goToQuery(updateHash) {
    state.currentOrderId = null;
    state.currentOrder = null;
    state.payAttempt = null;
    state.createAttempt = null;
    state.pendingBooking = null;
    showView("query-view");
    if (updateHash) {
        history.replaceState(null, "", "#query");
    }
    await loadOrders();
}

function initialRoute() {
    const hash = window.location.hash || "";
    if (hash.startsWith("#order/")) {
        const id = decodeURIComponent(hash.slice("#order/".length));
        if (id) {
            openOrder(id, false);
            return;
        }
    }
    goToQuery(false);
}

function bindEvents() {
    byId("query-form").addEventListener("submit", runQuery);
    byId("confirm-submit").addEventListener("click", submitCreate);
    byId("confirm-back").addEventListener("click", () => goToQuery(true));
    byId("pay-button").addEventListener("click", submitPay);
    byId("refresh-order").addEventListener("click", () => refreshOrder());
    byId("refresh-orders").addEventListener("click", loadOrders);
    byId("detail-back").addEventListener("click", () => goToQuery(true));
}

document.addEventListener("DOMContentLoaded", () => {
    bindEvents();
    initialRoute();
});
