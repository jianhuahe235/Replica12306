/*
 * 规格依据：
 * - spec/04-order-spec.md ORD-001 ~ ORD-017、FARE-001 ~ FARE-004、TMO-001 ~ TMO-005、IDM-001 ~ IDM-004
 * - spec/03-inventory-spec.md INV-002 ~ INV-009（扣减覆盖区间、版本号条件更新）
 * - spec/09-api-and-web-spec.md §3.2 ~ §3.6、§4（请求/响应字段、错误码）
 * - spec/10-concurrency-and-test-design.md §3 ~ §5（下单/支付事务边界、乐观锁重试）
 */
package com.replica12306.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.replica12306.api.ApiException;
import com.replica12306.config.AppProperties;
import com.replica12306.mapper.FareMapper;
import com.replica12306.mapper.OrderMapper;
import com.replica12306.mapper.SeatClassMapper;
import com.replica12306.mapper.SegmentInventoryMapper;
import com.replica12306.mapper.TicketMapper;
import com.replica12306.mapper.TrainMapper;
import com.replica12306.mapper.TrainStopMapper;
import com.replica12306.model.CreateOrderRequest;
import com.replica12306.model.FareRow;
import com.replica12306.model.OrderDetailsRow;
import com.replica12306.model.OrderStatus;
import com.replica12306.model.OrderView;
import com.replica12306.model.PassengerRow;
import com.replica12306.model.SeatClassRow;
import com.replica12306.model.SegmentInventoryRow;
import com.replica12306.model.TrainRow;
import com.replica12306.model.TrainStopRow;
import com.replica12306.model.UserRow;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Service
public class OrderService {

    private final IdempotencyCoordinator idempotencyCoordinator;
    private final RequestFingerprintService fingerprintService;
    private final TrainMapper trainMapper;
    private final TrainStopMapper trainStopMapper;
    private final SeatClassMapper seatClassMapper;
    private final FareMapper fareMapper;
    private final SegmentInventoryMapper segmentInventoryMapper;
    private final OrderMapper orderMapper;
    private final TicketMapper ticketMapper;
    private final TrainRunService trainRunService;
    private final DemoIdentityService demoIdentityService;
    private final TimeService timeService;
    private final AppProperties properties;
    private final ApiResponseFactory responseFactory;
    private final OrderAssembler orderAssembler;
    private final ObjectMapper objectMapper;

    public OrderService(IdempotencyCoordinator idempotencyCoordinator,
                        RequestFingerprintService fingerprintService,
                        TrainMapper trainMapper,
                        TrainStopMapper trainStopMapper,
                        SeatClassMapper seatClassMapper,
                        FareMapper fareMapper,
                        SegmentInventoryMapper segmentInventoryMapper,
                        OrderMapper orderMapper,
                        TicketMapper ticketMapper,
                        TrainRunService trainRunService,
                        DemoIdentityService demoIdentityService,
                        TimeService timeService,
                        AppProperties properties,
                        ApiResponseFactory responseFactory,
                        OrderAssembler orderAssembler,
                        ObjectMapper objectMapper) {
        this.idempotencyCoordinator = idempotencyCoordinator;
        this.fingerprintService = fingerprintService;
        this.trainMapper = trainMapper;
        this.trainStopMapper = trainStopMapper;
        this.seatClassMapper = seatClassMapper;
        this.fareMapper = fareMapper;
        this.segmentInventoryMapper = segmentInventoryMapper;
        this.orderMapper = orderMapper;
        this.ticketMapper = ticketMapper;
        this.trainRunService = trainRunService;
        this.demoIdentityService = demoIdentityService;
        this.timeService = timeService;
        this.properties = properties;
        this.responseFactory = responseFactory;
        this.orderAssembler = orderAssembler;
        this.objectMapper = objectMapper;
    }

    public ServiceResult createOrder(String rawBody, String rawIdempotencyKey) {
        String idempotencyKey = requireIdempotencyKey(rawIdempotencyKey);
        UserRow user = demoIdentityService.currentUser();
        String fingerprint = fingerprintService.createFingerprint(rawBody);

        ParsedCreateRequest parsed = parseCreateRequest(rawBody);
        if (parsed.failure() != null) {
            return idempotencyCoordinator.execute(user.id(), IdempotencyOperations.CREATE_ORDER,
                    idempotencyKey, fingerprint, () -> parsed.failure());
        }
        return idempotencyCoordinator.execute(user.id(), IdempotencyOperations.CREATE_ORDER,
                idempotencyKey, fingerprint, () -> createInTransaction(user.id(), parsed.request()));
    }

    public ServiceResult payOrder(String orderId, String rawBody, String rawIdempotencyKey) {
        String idempotencyKey = requireIdempotencyKey(rawIdempotencyKey);
        UserRow user = demoIdentityService.currentUser();
        String fingerprint = fingerprintService.payFingerprint(orderId, rawBody);

        if (rawBody != null && !rawBody.isBlank()) {
            ServiceResult failure = responseFactory.error(
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_ERROR",
                    "支付请求体必须为空"
            );
            return idempotencyCoordinator.execute(user.id(), IdempotencyOperations.PAY_ORDER,
                    idempotencyKey, fingerprint, () -> failure);
        }
        return idempotencyCoordinator.execute(user.id(), IdempotencyOperations.PAY_ORDER,
                idempotencyKey, fingerprint, () -> payInTransaction(orderId));
    }

    public OrderView getOrder(String orderId) {
        OrderDetailsRow row = orderMapper.findDetailsById(orderId);
        if (row == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
        }
        return orderAssembler.toView(row);
    }

    public List<OrderView> listOrders() {
        return orderMapper.findAllDetails().stream().map(orderAssembler::toView).toList();
    }

    private String requireIdempotencyKey(String rawKey) {
        if (rawKey == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED", "缺少 Idempotency-Key");
        }
        String key = rawKey.trim();
        if (key.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED", "缺少 Idempotency-Key");
        }
        if (key.length() > 128) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                    "Idempotency-Key 长度不能超过 128");
        }
        return key;
    }

    private ParsedCreateRequest parseCreateRequest(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return ParsedCreateRequest.failed(responseFactory.error(
                    HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "下单请求体不能为空"));
        }
        try {
            JsonNode tree = objectMapper.readTree(rawBody);
            if (tree == null || !tree.isObject()) {
                return ParsedCreateRequest.failed(responseFactory.error(
                        HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "下单请求体必须是 JSON 对象"));
            }
            CreateOrderRequest request = objectMapper.treeToValue(tree, CreateOrderRequest.class);
            if (request == null
                    || isBlank(request.trainNo())
                    || request.runDate() == null
                    || isBlank(request.seatClass())
                    || isBlank(request.fromStation())
                    || isBlank(request.toStation())) {
                return ParsedCreateRequest.failed(responseFactory.error(
                        HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "下单请求缺少必填字段"));
            }
            return ParsedCreateRequest.ok(request);
        } catch (JsonProcessingException e) {
            return ParsedCreateRequest.failed(responseFactory.error(
                    HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "下单请求体不符合契约"));
        }
    }

    private ServiceResult createInTransaction(long userId, CreateOrderRequest request) {
        LocalDateTime now = timeService.now();
        TrainRow train = trainMapper.findByTrainNo(request.trainNo());
        if (train == null) {
            return responseFactory.error(HttpStatus.NOT_FOUND, "TRAIN_RUN_NOT_FOUND", "车次运行实例不存在");
        }

        List<TrainStopRow> stops = trainStopMapper.findByTrainId(train.id());
        TrainStopRow fromStop = stops.stream()
                .filter(stop -> stop.stationCode().equals(request.fromStation()))
                .findFirst().orElse(null);
        TrainStopRow toStop = stops.stream()
                .filter(stop -> stop.stationCode().equals(request.toStation()))
                .findFirst().orElse(null);
        if (fromStop == null || toStop == null || fromStop.stopSeq() >= toStop.stopSeq()
                || fromStop.departMinute() == null || toStop.arriveMinute() == null) {
            return responseFactory.error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                    "上车站与下车站不是该车次的合法行程方向");
        }

        SeatClassRow seatClass = seatClassMapper.findByTrainId(train.id()).stream()
                .filter(seat -> seat.seatClass().equals(request.seatClass()))
                .findFirst().orElse(null);
        if (seatClass == null) {
            return responseFactory.error(HttpStatus.NOT_FOUND, "SEAT_CLASS_NOT_FOUND", "该车次不存在此席别");
        }

        FareRow fare = fareMapper.find(train.id(), request.seatClass(),
                fromStop.stopSeq(), toStop.stopSeq());
        if (fare == null) {
            return responseFactory.error(HttpStatus.CONFLICT, "FARE_NOT_CONFIGURED",
                    "该车次席别与区间未配置票价，不发售");
        }

        LocalDateTime departureAt = request.runDate().atStartOfDay().plusMinutes(fromStop.departMinute());
        if (!now.isBefore(departureAt)) {
            return responseFactory.error(HttpStatus.CONFLICT, "DEPARTURE_PASSED", "列车已发车，不能购买");
        }

        long runId = trainRunService.ensureRun(train.id(), request.runDate());
        List<SegmentInventoryRow> segments = segmentInventoryMapper.findCovered(
                runId, request.seatClass(), fromStop.stopSeq(), toStop.stopSeq());
        int expectedSegments = toStop.stopSeq() - fromStop.stopSeq();
        if (segments.size() != expectedSegments) {
            throw new IllegalStateException("Inventory segments are missing after initialisation");
        }
        if (segments.stream().anyMatch(segment -> segment.remaining() < 1)) {
            return responseFactory.error(HttpStatus.CONFLICT, "INVENTORY_INSUFFICIENT", "库存不足");
        }
        for (SegmentInventoryRow segment : segments) {
            if (segmentInventoryMapper.decrement(segment.id(), segment.version()) != 1) {
                throw new RetryableConflictException();
            }
        }

        PassengerRow passenger = demoIdentityService.currentPassenger(userId);
        String orderId = UUID.randomUUID().toString();
        LocalDateTime expiresAt = now.plus(properties.getOrder().getTtl());
        orderMapper.insert(orderId, userId, passenger.id(), runId, request.seatClass(),
                fromStop.stopSeq(), toStop.stopSeq(), fare.unitPrice(), fare.unitPrice(),
                OrderStatus.PENDING_PAYMENT.name(), now, expiresAt);

        OrderDetailsRow row = orderMapper.findDetailsById(orderId);
        if (row == null) {
            throw new IllegalStateException("Created order cannot be read back");
        }
        OrderView view = orderAssembler.toView(row);
        return new ServiceResult(HttpStatus.CREATED.value(), responseFactory.json(view), orderId,
                "/api/orders/" + orderId);
    }

    private ServiceResult payInTransaction(String orderId) {
        LocalDateTime now = timeService.now();
        int updated = orderMapper.markTicketedIfPayable(orderId, now);
        if (updated == 1) {
            String ticketNo = UUID.randomUUID().toString();
            ticketMapper.insert(ticketNo, orderId, now);
            OrderDetailsRow row = orderMapper.findDetailsById(orderId);
            if (row == null) {
                throw new IllegalStateException("Paid order cannot be read back");
            }
            return new ServiceResult(HttpStatus.OK.value(),
                    responseFactory.json(orderAssembler.toView(row)), orderId, null);
        }

        OrderDetailsRow row = orderMapper.findDetailsById(orderId);
        if (row == null) {
            return responseFactory.error(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "订单不存在");
        }
        if (OrderStatus.PENDING_PAYMENT.name().equals(row.status())) {
            return responseFactory.error(HttpStatus.CONFLICT, "ORDER_EXPIRED", "订单已到期");
        }
        return responseFactory.error(HttpStatus.CONFLICT, "ORDER_NOT_PAYABLE", "订单当前状态不可支付");
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record ParsedCreateRequest(CreateOrderRequest request, ServiceResult failure) {

        static ParsedCreateRequest ok(CreateOrderRequest request) {
            return new ParsedCreateRequest(request, null);
        }

        static ParsedCreateRequest failed(ServiceResult failure) {
            return new ParsedCreateRequest(null, failure);
        }
    }
}
