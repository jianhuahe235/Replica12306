/*
 * 规格依据：spec/01-scope-and-domain.md §2.4、§6；spec/02-query-spec.md QRY-001。
 * 对应数据库表 trains 的一行（车次号与内部主键）。
 */
package com.replica12306.model;

public record TrainRow(long id, String trainNo) {
}
