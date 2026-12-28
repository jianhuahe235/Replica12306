/*
 * 规格依据：
 * - spec/02-query-spec.md QRY-001 ~ QRY-010（from/to/date 查询条件）
 * - spec/09-api-and-web-spec.md §3.1（GET /api/trains 请求参数与响应数组）
 */
package com.replica12306.api;

import com.replica12306.model.TrainQueryResult;
import com.replica12306.service.TrainQueryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/trains")
public class TrainController {

    private final TrainQueryService trainQueryService;

    public TrainController(TrainQueryService trainQueryService) {
        this.trainQueryService = trainQueryService;
    }

    @GetMapping
    public List<TrainQueryResult> search(
            @RequestParam String from,
            @RequestParam String to,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return trainQueryService.query(from, to, date);
    }
}
