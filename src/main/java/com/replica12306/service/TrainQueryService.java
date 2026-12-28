/*
 * 规格依据：
 * - spec/02-query-spec.md §1 QRY-001 ~ QRY-010、§2 查询判定口径
 * - spec/02-query-spec.md QRY-005（只读已提交库存快照、不缓存、不预占）
 * - spec/03-inventory-spec.md INV-003（可售数=覆盖区间余量最小值）
 * - spec/04-order-spec.md FARE-004（缺价席别不发售、不返回）
 * - spec/09-api-and-web-spec.md §3.1（查询结果 JSON 结构）
 * - spec/10-concurrency-and-test-design.md §3.4（查询只读、不持有跨请求锁）
 */
package com.replica12306.service;

import com.replica12306.api.ApiException;
import com.replica12306.mapper.FareMapper;
import com.replica12306.mapper.SeatClassMapper;
import com.replica12306.mapper.SegmentInventoryMapper;
import com.replica12306.mapper.StationMapper;
import com.replica12306.mapper.TrainMapper;
import com.replica12306.mapper.TrainStopMapper;
import com.replica12306.model.FareRow;
import com.replica12306.model.SeatClassAvailability;
import com.replica12306.model.SeatClassRow;
import com.replica12306.model.SegmentInventoryRow;
import com.replica12306.model.TrainQueryResult;
import com.replica12306.model.TrainRow;
import com.replica12306.model.TrainStopRow;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

@Service
public class TrainQueryService {

    private final TrainMapper trainMapper;
    private final TrainStopMapper trainStopMapper;
    private final SeatClassMapper seatClassMapper;
    private final FareMapper fareMapper;
    private final StationMapper stationMapper;
    private final SegmentInventoryMapper segmentInventoryMapper;
    private final TrainRunService trainRunService;
    private final TimeService timeService;
    private final TransactionTemplate readTransactionTemplate;

    public TrainQueryService(TrainMapper trainMapper,
                             TrainStopMapper trainStopMapper,
                             SeatClassMapper seatClassMapper,
                             FareMapper fareMapper,
                             StationMapper stationMapper,
                             SegmentInventoryMapper segmentInventoryMapper,
                             TrainRunService trainRunService,
                             TimeService timeService,
                             @Qualifier("readTransactionTemplate") TransactionTemplate readTransactionTemplate) {
        this.trainMapper = trainMapper;
        this.trainStopMapper = trainStopMapper;
        this.seatClassMapper = seatClassMapper;
        this.fareMapper = fareMapper;
        this.stationMapper = stationMapper;
        this.segmentInventoryMapper = segmentInventoryMapper;
        this.trainRunService = trainRunService;
        this.timeService = timeService;
        this.readTransactionTemplate = readTransactionTemplate;
    }

    /**
     * 查询任意两个经停站之间的直达余票。入参校验按 QRY-009；早于服务端当天返回空列表（QRY-010）。
     * 每个车次的运行日由上车站发车分钟偏移反推，再在只读 REPEATABLE READ 事务中组装结果快照。
     */
    public List<TrainQueryResult> query(String fromStation, String toStation, LocalDate date) {
        if (fromStation == null || fromStation.isBlank() || toStation == null || toStation.isBlank() || date == null) {
            throw ApiException.validation("from、to、date 均为必填");
        }
        if (fromStation.equals(toStation)) {
            throw ApiException.validation("上车站与下车站不能相同");
        }
        if (stationMapper.countByCode(fromStation) == 0 || stationMapper.countByCode(toStation) == 0) {
            throw ApiException.validation("存在不存在的车站代码");
        }
        if (date.isBefore(timeService.today())) {
            return List.of();
        }

        List<Candidate> candidates = new ArrayList<>();
        for (TrainRow train : trainMapper.findAllActive()) {
            List<TrainStopRow> stops = trainStopMapper.findByTrainId(train.id());
            TrainStopRow fromStop = stops.stream()
                    .filter(stop -> stop.stationCode().equals(fromStation))
                    .findFirst().orElse(null);
            TrainStopRow toStop = stops.stream()
                    .filter(stop -> stop.stationCode().equals(toStation))
                    .findFirst().orElse(null);
            if (fromStop == null || toStop == null || fromStop.stopSeq() >= toStop.stopSeq()) {
                continue;
            }
            if (fromStop.departMinute() == null || toStop.arriveMinute() == null) {
                continue;
            }
            LocalDate runDate = date.minusDays(Math.floorDiv(fromStop.departMinute(), 1440));
            long runId = trainRunService.ensureRun(train.id(), runDate);
            candidates.add(new Candidate(
                    train.trainNo(),
                    runDate,
                    fromStation,
                    toStation,
                    fromStop,
                    toStop,
                    runId,
                    seatClassMapper.findByTrainId(train.id()),
                    fareMapper.findByTrainId(train.id())
            ));
        }

        List<TrainQueryResult> results = readTransactionTemplate.execute(status -> {
            List<TrainQueryResult> assembled = new ArrayList<>();
            for (Candidate candidate : candidates) {
                assembled.add(assemble(candidate));
            }
            return assembled;
        });
        if (results == null) {
            return List.of();
        }
        return results.stream()
                .sorted(Comparator.comparing(TrainQueryResult::departureAt).thenComparing(TrainQueryResult::trainNo))
                .toList();
    }

    private TrainQueryResult assemble(Candidate candidate) {
        List<FareRow> fares = candidate.fares();
        List<SeatClassAvailability> seats = new ArrayList<>();
        for (SeatClassRow seatClass : candidate.seatClasses()) {
            FareRow fare = fares.stream()
                    .filter(f -> f.seatClass().equals(seatClass.seatClass())
                            && f.fromStopSeq() == candidate.fromStop().stopSeq()
                            && f.toStopSeq() == candidate.toStop().stopSeq())
                    .findFirst().orElse(null);
            if (fare == null) {
                continue;
            }
            List<SegmentInventoryRow> segments = segmentInventoryMapper.findCovered(
                    candidate.runId(),
                    seatClass.seatClass(),
                    candidate.fromStop().stopSeq(),
                    candidate.toStop().stopSeq()
            );
            int expectedSegments = candidate.toStop().stopSeq() - candidate.fromStop().stopSeq();
            if (segments.size() != expectedSegments) {
                continue;
            }
            int availability = segments.stream()
                    .map(SegmentInventoryRow::remaining)
                    .filter(Objects::nonNull)
                    .mapToInt(Integer::intValue)
                    .min()
                    .orElse(0);
            seats.add(new SeatClassAvailability(seatClass.seatClass(), availability, fare.unitPrice()));
        }

        LocalDateTime departure = candidate.runDate().atStartOfDay().plusMinutes(candidate.fromStop().departMinute());
        LocalDateTime arrival = candidate.runDate().atStartOfDay().plusMinutes(candidate.toStop().arriveMinute());
        OffsetDateTime departureAt = timeService.offset(departure);
        OffsetDateTime arrivalAt = timeService.offset(arrival);
        long durationMinutes = ChronoUnit.MINUTES.between(departure, arrival);

        return new TrainQueryResult(
                candidate.trainNo(),
                candidate.runDate(),
                candidate.fromStation(),
                candidate.toStation(),
                departureAt,
                arrivalAt,
                durationMinutes,
                List.copyOf(seats)
        );
    }

    private record Candidate(
            String trainNo,
            LocalDate runDate,
            String fromStation,
            String toStation,
            TrainStopRow fromStop,
            TrainStopRow toStop,
            long runId,
            List<SeatClassRow> seatClasses,
            List<FareRow> fares
    ) {
    }
}
