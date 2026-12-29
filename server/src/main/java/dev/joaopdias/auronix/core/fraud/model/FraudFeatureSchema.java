package dev.joaopdias.auronix.core.fraud.model;

import java.util.List;

public final class FraudFeatureSchema {
    public static final int VERSION = 1;
    public static final List<String> FEATURES = List.of(
        "amount_minor",
        "account_age_days",
        "outgoing_count_last_hour",
        "outgoing_count_last_24h",
        "minutes_since_last_outgoing",
        "is_new_beneficiary",
        "beneficiary_count_last_30d",
        "amount_vs_median_30d"
    );

    private FraudFeatureSchema() {}
}
