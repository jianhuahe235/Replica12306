/*
 * 规格依据：
 * - spec/01-scope-and-domain.md §2.2 SCP-007（每日开行）
 * - spec/02-query-spec.md QRY-003（运行日由车次号+日期确定，支持跨日）
 * - spec/03-inventory-spec.md INV-001（运行实例+席别+相邻区间库存，初始余量=定员）
 * - spec/10-concurrency-and-test-design.md §3.1（按需幂等初始化运行实例与库存）
 */
package com.replica12306.service;

import com.replica12306.mapper.SeatClassMapper;
import com.replica12306.mapper.SegmentInventoryMapper;
import com.replica12306.mapper.TrainRunMapper;
import com.replica12306.mapper.TrainStopMapper;
import com.replica12306.model.SeatClassRow;
import com.replica12306.model.TrainRunRow;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;

@Service
public class TrainRunService {

    private final TrainRunMapper trainRunMapper;
    private final TrainStopMapper trainStopMapper;
    private final SeatClassMapper seatClassMapper;
    private final SegmentInventoryMapper segmentInventoryMapper;
    private final TransactionTemplate writeTransactionTemplate;
    private final TimeService timeService;

    public TrainRunService(TrainRunMapper trainRunMapper,
                           TrainStopMapper trainStopMapper,
                           SeatClassMapper seatClassMapper,
                           SegmentInventoryMapper segmentInventoryMapper,
                           @Qualifier("writeTransactionTemplate") TransactionTemplate writeTransactionTemplate,
                           TimeService timeService) {
        this.trainRunMapper = trainRunMapper;
        this.trainStopMapper = trainStopMapper;
        this.seatClassMapper = seatClassMapper;
        this.segmentInventoryMapper = segmentInventoryMapper;
        this.writeTransactionTemplate = writeTransactionTemplate;
        this.timeService = timeService;
    }

    /**
     * 确保运行实例及其所有初始库存行存在；操作幂等。
     * 从已有业务事务调用时会加入该事务，不能单独提交（INV-008、10 §3.1）。
     */
    public long ensureRun(long trainId, LocalDate runDate) {
        return writeTransactionTemplate.execute(status -> {
            trainRunMapper.insertIgnore(trainId, runDate, timeService.now());
            TrainRunRow run = trainRunMapper.find(trainId, runDate);
            if (run == null) {
                throw new IllegalStateException("Could not find or create train run");
            }
            List<SeatClassRow> seatClasses = seatClassMapper.findByTrainId(trainId);
            int segmentCount = trainStopMapper.findByTrainId(trainId).size() - 1;
            for (SeatClassRow seatClass : seatClasses) {
                for (int segment = 0; segment < segmentCount; segment++) {
                    segmentInventoryMapper.insertIgnore(run.id(), seatClass.seatClass(), segment,
                            seatClass.capacity(), seatClass.capacity());
                }
            }
            return run.id();
        });
    }
}
