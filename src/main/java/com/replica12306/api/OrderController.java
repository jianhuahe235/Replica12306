/*
 * 规格依据：
 * - spec/09-api-and-web-spec.md §3.2 ~ §3.5（5 个端点中的创建、支付、订单详情、订单列表）
 * - spec/09-api-and-web-spec.md §4、§5（201 与 Location、幂等 Key、错误响应）
 * - spec/04-order-spec.md IDM-004（请求头 Idempotency-Key 必填）
 */
package com.replica12306.api;

import com.replica12306.model.OrderView;
import com.replica12306.service.OrderService;
import com.replica12306.service.ServiceResult;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    public ResponseEntity<String> create(
            @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String idempotencyKey,
            @RequestBody(required = false) String rawBody) {
        return toResponse(orderService.createOrder(rawBody, idempotencyKey));
    }

    @PostMapping("/{id}/pay")
    public ResponseEntity<String> pay(
            @PathVariable String id,
            @RequestHeader(value = IDEMPOTENCY_HEADER, required = false) String idempotencyKey,
            @RequestBody(required = false) String rawBody) {
        return toResponse(orderService.payOrder(id, rawBody, idempotencyKey));
    }

    @GetMapping("/{id}")
    public OrderView get(@PathVariable String id) {
        return orderService.getOrder(id);
    }

    @GetMapping
    public List<OrderView> list() {
        return orderService.listOrders();
    }

    private ResponseEntity<String> toResponse(ServiceResult result) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(result.status())
                .contentType(MediaType.APPLICATION_JSON);
        if (result.location() != null) {
            builder.header(HttpHeaders.LOCATION, result.location());
        }
        return builder.body(result.body());
    }
}
