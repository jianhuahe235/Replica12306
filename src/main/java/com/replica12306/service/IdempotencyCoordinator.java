/*
 * 规格依据：
 * - spec/04-order-spec.md IDM-001 ~ IDM-004、ORD-010、ORD-013
 * - spec/04-order-spec.md TMO-002（到期后支付必须拒绝）
 * - spec/09-api-and-web-spec.md §5（幂等、并发与重试耗尽语义）
 * - spec/10-concurrency-and-test-design.md §4、§5（唯一约束、完整响应记录、整事务重试）
 * 职责：为下单/支付请求建立幂等事务；无论业务成功还是确定性拒绝都记录可重放响应。
 */
package com.replica12306.service;

import com.replica12306.config.AppProperties;
import com.replica12306.mapper.IdempotencyMapper;
import com.replica12306.model.IdempotencyRecord;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.function.Supplier;

@Service
public class IdempotencyCoordinator {

    private final IdempotencyMapper idempotencyMapper;
    private final TransactionTemplate writeTransactionTemplate;
    private final TimeService timeService;
    private final RetryPolicy retryPolicy;
    private final AppProperties properties;
    private final ApiResponseFactory responseFactory;

    public IdempotencyCoordinator(IdempotencyMapper idempotencyMapper,
                                  @Qualifier("writeTransactionTemplate") TransactionTemplate writeTransactionTemplate,
                                  TimeService timeService,
                                  RetryPolicy retryPolicy,
                                  AppProperties properties,
                                  ApiResponseFactory responseFactory) {
        this.idempotencyMapper = idempotencyMapper;
        this.writeTransactionTemplate = writeTransactionTemplate;
        this.timeService = timeService;
        this.retryPolicy = retryPolicy;
        this.properties = properties;
        this.responseFactory = responseFactory;
    }

    public ServiceResult execute(long userId,
                                 String operation,
                                 String idempotencyKey,
                                 String fingerprint,
                                 Supplier<ServiceResult> businessAction) {
        int attempt = 1;
        int collisionRetries = 0;
        int maxAttempts = retryPolicy.maxAttempts();

        while (attempt <= maxAttempts) {
            try {
                return runAttempt(userId, operation, idempotencyKey, fingerprint, businessAction);
            } catch (IdempotencyKeyCollisionException collision) {
                ExistingResult existing = inspectExisting(userId, operation, idempotencyKey, fingerprint);
                if (existing.replay() != null) {
                    return existing.replay();
                }
                if (++collisionRetries > 3) {
                    throw new IllegalStateException("Could not resolve an expired idempotency record", collision);
                }
                // The next attempt deletes an expired record before inserting the new one.
            } catch (RetryableConflictException conflict) {
                if (attempt >= maxAttempts) {
                    break;
                }
                retryPolicy.sleepBeforeNextAttempt(attempt);
                attempt++;
            } catch (TransientDataAccessException transientFailure) {
                if (attempt >= maxAttempts) {
                    break;
                }
                retryPolicy.sleepBeforeNextAttempt(attempt);
                attempt++;
            }
        }

        return recordConcurrencyFailure(userId, operation, idempotencyKey, fingerprint);
    }

    private ServiceResult runAttempt(long userId,
                                     String operation,
                                     String idempotencyKey,
                                     String fingerprint,
                                     Supplier<ServiceResult> businessAction) {
        return writeTransactionTemplate.execute(status -> {
            LocalDateTime now = timeService.now();
            idempotencyMapper.deleteExpired(userId, operation, idempotencyKey, now);

            IdempotencyRecord record = new IdempotencyRecord();
            record.setUserId(userId);
            record.setOperation(operation);
            record.setIdempotencyKey(idempotencyKey);
            record.setRequestFingerprint(fingerprint);
            record.setCreatedAt(now);
            record.setExpiresAt(now.plus(properties.getIdempotency().getRetention()));
            try {
                idempotencyMapper.insert(record);
            } catch (DuplicateKeyException e) {
                throw new IdempotencyKeyCollisionException();
            }

            ServiceResult result = businessAction.get();
            if (result == null) {
                throw new IllegalStateException("Business action returned no API result");
            }
            int updated = idempotencyMapper.updateResult(record.getId(), result.status(), result.body(), result.orderId());
            if (updated != 1) {
                throw new IllegalStateException("Could not complete idempotency record");
            }
            return result;
        });
    }

    private ServiceResult recordConcurrencyFailure(long userId,
                                                   String operation,
                                                   String idempotencyKey,
                                                   String fingerprint) {
        ServiceResult failure = responseFactory.error(
                HttpStatus.CONFLICT,
                "CONCURRENCY_CONFLICT",
                "系统繁忙，请稍后重试"
        );
        int attempts = 0;
        while (attempts < 3) {
            attempts++;
            try {
                return runAttempt(userId, operation, idempotencyKey, fingerprint, () -> failure);
            } catch (IdempotencyKeyCollisionException collision) {
                ExistingResult existing = inspectExisting(userId, operation, idempotencyKey, fingerprint);
                if (existing.replay() != null) {
                    return existing.replay();
                }
            }
        }
        throw new IllegalStateException("Could not record CONCURRENCY_CONFLICT for idempotent request");
    }

    /**
     * Returns a replay/conflict result when the key already has an unexpired result.
     * A null replay means the record expired or vanished, so the caller may retry as a new request.
     */
    private ExistingResult inspectExisting(long userId,
                                           String operation,
                                           String idempotencyKey,
                                           String fingerprint) {
        IdempotencyRecord existing = idempotencyMapper.find(userId, operation, idempotencyKey);
        if (existing == null) {
            return new ExistingResult(null);
        }
        LocalDateTime now = timeService.now();
        if (!now.isBefore(existing.getExpiresAt())) {
            return new ExistingResult(null);
        }
        if (!existing.getRequestFingerprint().equals(fingerprint)) {
            return new ExistingResult(responseFactory.error(
                    HttpStatus.CONFLICT,
                    "IDEMPOTENCY_CONFLICT",
                    "该幂等键已用于不同的请求内容"
            ));
        }
        if (existing.getHttpStatus() == null || existing.getResponseBody() == null) {
            throw new IllegalStateException("Committed idempotency record has no response");
        }
        String location = null;
        if (IdempotencyOperations.CREATE_ORDER.equals(operation)
                && existing.getHttpStatus() == HttpStatus.CREATED.value()
                && existing.getOrderId() != null) {
            location = "/api/orders/" + existing.getOrderId();
        }
        return new ExistingResult(new ServiceResult(
                existing.getHttpStatus(),
                existing.getResponseBody(),
                existing.getOrderId(),
                location
        ));
    }

    private record ExistingResult(ServiceResult replay) {
    }
}
