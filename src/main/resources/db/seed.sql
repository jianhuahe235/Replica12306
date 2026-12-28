-- 规格依据：
-- - spec/01-scope-and-domain.md §2.4（已确认的虚构演示种子数据）
-- - spec/01-scope-and-domain.md §2.2 SCP-007、SCP-008、SCP-009
-- - spec/02-query-spec.md QRY-003、QRY-007（跨日与时刻）
-- - spec/04-order-spec.md ORD-016（固定预置演示乘车人）
-- 全部为虚构数据；本脚本在每次应用启动时以 INSERT IGNORE 执行，保证可重复运行。

-- 演示用户与固定预置演示乘车人；订单自动关联这个乘车人，页面不收集证件信息。
INSERT IGNORE INTO users (id, username) VALUES (1, 'demo_user');
INSERT IGNORE INTO passengers (id, user_id, name) VALUES (1, 1, '演示乘客');

-- 演示站点仅 A、B、C、D；查询请求使用 code 作为 from/to。
INSERT IGNORE INTO stations (code, name) VALUES
    ('A', 'A站'), ('B', 'B站'), ('C', 'C站'), ('D', 'D站');

INSERT IGNORE INTO trains (id, train_no, active) VALUES
    (1, 'G1', 1), (2, 'D999', 1);

-- 相对运行日零点的分钟偏移；D999 的 B、C 落在运行日次日（QRY-003、DOM-002）。
INSERT IGNORE INTO train_stops (train_id, stop_seq, station_code, arrive_minute, depart_minute) VALUES
    (1, 0, 'A', NULL, 480),
    (1, 1, 'B', 540, 540),
    (1, 2, 'C', 600, 600),
    (1, 3, 'D', 660, NULL),
    (2, 0, 'A', NULL, 1410),
    (2, 1, 'B', 1510, 1515),
    (2, 2, 'C', 1860, NULL);

-- 演示种子的定员：二等座 N=6、一等座 N=2（OQ-006、D-022）。
INSERT IGNORE INTO train_seat_classes (train_id, seat_class, capacity, display_order) VALUES
    (1, '二等座', 6, 1), (1, '一等座', 2, 2),
    (2, '二等座', 6, 1), (2, '一等座', 2, 2);

-- 完整 OD 价目表；金额为整数人民币元；不按里程计算（FARE-001、FARE-002）。
INSERT IGNORE INTO fares (train_id, seat_class, from_stop_seq, to_stop_seq, unit_price) VALUES
    (1, '二等座', 0, 1, 50), (1, '二等座', 0, 2, 90), (1, '二等座', 0, 3, 130),
    (1, '二等座', 1, 2, 45), (1, '二等座', 1, 3, 85), (1, '二等座', 2, 3, 45),
    (1, '一等座', 0, 1, 80), (1, '一等座', 0, 2, 145), (1, '一等座', 0, 3, 210),
    (1, '一等座', 1, 2, 70), (1, '一等座', 1, 3, 135), (1, '一等座', 2, 3, 70),
    (2, '二等座', 0, 1, 55), (2, '二等座', 0, 2, 120), (2, '二等座', 1, 2, 65),
    (2, '一等座', 0, 1, 90), (2, '一等座', 0, 2, 190), (2, '一等座', 1, 2, 100);
