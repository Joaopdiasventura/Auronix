package dev.joaopdias.auronix.core.fraud;

import dev.joaopdias.auronix.core.fraud.entities.FraudTransferRequest;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import dev.joaopdias.auronix.core.account.AccountRepository;
import dev.joaopdias.auronix.core.account.entities.Account;
import dev.joaopdias.auronix.core.fraud.model.FraudFeatureSchema;

@Service
public class FraudFeatureService {
    private static final double DEFAULT_MEDIAN_AMOUNT_MINOR = 5_000.0;
    private static final double MAX_HISTORY_MINUTES = 43_200.0;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private FraudTransferRequestRepository requestRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    public Instant requestCreatedAt(UUID requestId) {
        return requestRepository.findById(requestId)
                .map(FraudTransferRequest::getCreatedAt)
                .orElseThrow(() -> new IllegalStateException(
                        "transfer request was not persisted before evaluation"));
    }

    public double[] features(
            UUID requestId,
            UUID payerUserId,
            UUID payeeAccountId,
            long amount,
            Instant occurredAt) {
        requestRepository.findById(requestId)
                .orElseThrow(() -> new IllegalStateException(
                        "transfer request was not persisted before evaluation"));

        Account payerAccount = accountRepository.findWithUserByUserId(payerUserId)
                .orElseThrow(() -> new IllegalStateException("payer account is missing"));

        Timestamp lastHourStart = Timestamp.from(occurredAt.minus(Duration.ofHours(1)));
        Timestamp lastDayStart = Timestamp.from(occurredAt.minus(Duration.ofHours(24)));
        Timestamp last30DaysStart = Timestamp.from(occurredAt.minus(Duration.ofDays(30)));
        Timestamp requestTime = Timestamp.from(occurredAt);

        History history = jdbcTemplate.queryForObject(
                """
                        SELECT
                           count(*) FILTER (WHERE created_at >= ?) AS last_hour,
                           count(*) FILTER (WHERE created_at >= ?) AS last_day,
                           count(*) FILTER (
                               WHERE created_at >= ? AND payee_account_id = ?
                           ) AS beneficiary_count,
                           percentile_cont(0.5) WITHIN GROUP (ORDER BY amount)
                             FILTER (WHERE created_at >= ?) AS median_amount,
                           max(created_at) AS last_attempt
                         FROM fraud_transfer_requests
                         WHERE payer_account_id = ?
                           AND id <> ?
                           AND created_at < ?
                        """,
                (result, row) -> {
                    double medianValue = result.getDouble("median_amount");
                    Double medianAmount = result.wasNull() ? null : medianValue;
                    Timestamp lastAttempt = result.getTimestamp("last_attempt");

                    return new History(
                            result.getLong("last_hour"),
                            result.getLong("last_day"),
                            result.getLong("beneficiary_count"),
                            medianAmount,
                            lastAttempt == null ? null : lastAttempt.toInstant());
                },
                lastHourStart,
                lastDayStart,
                last30DaysStart,
                payeeAccountId,
                last30DaysStart,
                payerAccount.getId(),
                requestId,
                requestTime);

        if (history == null) {
            history = new History(0, 0, 0, null, null);
        }

        Instant accountCreatedAt = payerAccount.getUser().getCreatedAt();
        double ageDays = Math.max(
                0.0,
                Duration.between(accountCreatedAt, occurredAt).toNanos() / 86_400_000_000_000.0);

        double minutesSinceLast = history.lastAttempt() == null
                ? MAX_HISTORY_MINUTES
                : Math.min(
                        MAX_HISTORY_MINUTES,
                        Math.max(
                                0.0,
                                Math.floor(
                                        Duration.between(history.lastAttempt(), occurredAt).toNanos()
                                                / 60_000_000_000.0)));

        double medianAmount = history.medianAmount() == null
                ? DEFAULT_MEDIAN_AMOUNT_MINOR
                : history.medianAmount();

        Map<String, Double> named = new LinkedHashMap<>();
        named.put("amount_minor", (double) amount);
        named.put("account_age_days", ageDays);
        named.put("outgoing_count_last_hour", (double) history.lastHour());
        named.put("outgoing_count_last_24h", (double) history.lastDay());
        named.put("minutes_since_last_outgoing", minutesSinceLast);
        named.put("is_new_beneficiary", history.beneficiaryCount() == 0 ? 1.0 : 0.0);
        named.put("beneficiary_count_last_30d", (double) history.beneficiaryCount());
        named.put(
                "amount_vs_median_30d",
                Math.round(amount / Math.max(1.0, medianAmount) * 100_000_000.0) / 100_000_000.0);

        return FraudFeatureSchema.FEATURES.stream()
                .mapToDouble(named::get)
                .toArray();
    }

    private record History(
            long lastHour,
            long lastDay,
            long beneficiaryCount,
            Double medianAmount,
            Instant lastAttempt) {
    }
}
