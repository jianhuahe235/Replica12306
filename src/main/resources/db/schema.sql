-- 规格依据：
-- - spec/01-scope-and-domain.md §2.4（演示用户、乘车人、车次、票价种子）、§6（概念模型）
-- - spec/03-inventory-spec.md §2 INV-001 ~ INV-008（区间余量模型与不变量）
-- - spec/04-order-spec.md §2、§8、§9（订单、超时、幂等）
-- - spec/09-api-and-web-spec.md §3（订单/票字段与不透明 ID）
-- - spec/10-concurrency-and-test-design.md §2 ~ §4（版本号、唯一约束、幂等记录）
-- 表结构是业务约束的数据库最后防线；生产与测试都先执行本脚本。

-- 预置用户与唯一演示乘车人（ORD-012、ORD-016）。
CREATE TABLE IF NOT EXISTS users (
    id BIGINT PRIMARY KEY,
    username VARCHAR(64) NOT NULL,
    CONSTRAINT uk_users_username UNIQUE (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS passengers (
    id BIGINT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    name VARCHAR(64) NOT NULL,
    CONSTRAINT fk_passengers_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS stations (
    code VARCHAR(8) PRIMARY KEY,
    name VARCHAR(64) NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS trains (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    train_no VARCHAR(16) NOT NULL,
    active TINYINT(1) NOT NULL DEFAULT 1,
    CONSTRAINT uk_trains_train_no UNIQUE (train_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS train_stops (
    train_id BIGINT NOT NULL,
    stop_seq INT NOT NULL,
    station_code VARCHAR(8) NOT NULL,
    arrive_minute INT NULL,
    depart_minute INT NULL,
    PRIMARY KEY (train_id, stop_seq),
    CONSTRAINT fk_train_stops_train FOREIGN KEY (train_id) REFERENCES trains (id),
    CONSTRAINT fk_train_stops_station FOREIGN KEY (station_code) REFERENCES stations (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 席别定员与展示顺序；display_order 只用于查询结果的稳定排序（09 §3.1）。
CREATE TABLE IF NOT EXISTS train_seat_classes (
    train_id BIGINT NOT NULL,
    seat_class VARCHAR(32) NOT NULL,
    capacity INT NOT NULL,
    display_order INT NOT NULL,
    PRIMARY KEY (train_id, seat_class),
    CONSTRAINT chk_seat_capacity CHECK (capacity > 0),
    CONSTRAINT fk_seat_classes_train FOREIGN KEY (train_id) REFERENCES trains (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS fares (
    train_id BIGINT NOT NULL,
    seat_class VARCHAR(32) NOT NULL,
    from_stop_seq INT NOT NULL,
    to_stop_seq INT NOT NULL,
    unit_price INT NOT NULL,
    PRIMARY KEY (train_id, seat_class, from_stop_seq, to_stop_seq),
    CONSTRAINT chk_fare_price CHECK (unit_price >= 0),
    CONSTRAINT chk_fare_direction CHECK (from_stop_seq < to_stop_seq),
    CONSTRAINT fk_fares_seat_class FOREIGN KEY (train_id, seat_class) REFERENCES train_seat_classes (train_id, seat_class),
    CONSTRAINT fk_fares_from_stop FOREIGN KEY (train_id, from_stop_seq) REFERENCES train_stops (train_id, stop_seq),
    CONSTRAINT fk_fares_to_stop FOREIGN KEY (train_id, to_stop_seq) REFERENCES train_stops (train_id, stop_seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 车次运行实例；每日开行由应用按查询/下单需要幂等懒创建（SCP-007、INV-001、10 §3.1）。
CREATE TABLE IF NOT EXISTS train_runs (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    train_id BIGINT NOT NULL,
    run_date DATE NOT NULL,
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_train_runs_train_date UNIQUE (train_id, run_date),
    CONSTRAINT fk_train_runs_train FOREIGN KEY (train_id) REFERENCES trains (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS segment_inventory (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    run_id BIGINT NOT NULL,
    seat_class VARCHAR(32) NOT NULL,
    segment_index INT NOT NULL,
    capacity INT NOT NULL,
    remaining INT NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uk_segment_inventory UNIQUE (run_id, seat_class, segment_index),
    CONSTRAINT chk_inventory_remaining CHECK (remaining >= 0 AND remaining <= capacity),
    CONSTRAINT chk_inventory_version CHECK (version >= 0),
    CONSTRAINT fk_inventory_run FOREIGN KEY (run_id) REFERENCES train_runs (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 订单与价格快照；一单一票（ORD-001、ORD-007、FARE-002、FARE-003）。
CREATE TABLE IF NOT EXISTS orders (
    id CHAR(36) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    passenger_id BIGINT NOT NULL,
    run_id BIGINT NOT NULL,
    seat_class VARCHAR(32) NOT NULL,
    from_stop_seq INT NOT NULL,
    to_stop_seq INT NOT NULL,
    unit_price INT NOT NULL,
    amount INT NOT NULL,
    status VARCHAR(32) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    CONSTRAINT chk_orders_status CHECK (status IN ('PENDING_PAYMENT', 'TICKETED', 'CANCELLED')),
    CONSTRAINT chk_orders_price CHECK (unit_price >= 0 AND amount = unit_price),
    CONSTRAINT chk_orders_direction CHECK (from_stop_seq < to_stop_seq),
    CONSTRAINT fk_orders_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_orders_passenger FOREIGN KEY (passenger_id) REFERENCES passengers (id),
    CONSTRAINT fk_orders_run FOREIGN KEY (run_id) REFERENCES train_runs (id),
    KEY idx_orders_cleanup (status, expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE IF NOT EXISTS tickets (
    ticket_no CHAR(36) PRIMARY KEY,
    order_id CHAR(36) NOT NULL,
    issued_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_tickets_order UNIQUE (order_id),
    CONSTRAINT fk_tickets_order FOREIGN KEY (order_id) REFERENCES orders (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 幂等记录：保存请求指纹与完整确定性响应；支付记录通过 order_id 绑定订单（IDM-004）。
CREATE TABLE IF NOT EXISTS idempotency_records (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    operation VARCHAR(32) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    http_status INT NULL,
    response_body TEXT NULL,
    order_id CHAR(36) NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_idempotency_scope UNIQUE (user_id, operation, idempotency_key),
    KEY idx_idempotency_expiry (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
