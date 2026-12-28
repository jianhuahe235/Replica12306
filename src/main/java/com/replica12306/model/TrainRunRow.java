/*
 * 规格依据：spec/02-query-spec.md QRY-003（车次运行实例由车次号+运行日确定）；
 * spec/03-inventory-spec.md INV-001（库存归属于运行实例）。
 */
package com.replica12306.model;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record TrainRunRow(long id, long trainId, LocalDate runDate, LocalDateTime createdAt) {
}
