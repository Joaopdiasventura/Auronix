package dev.joaopdias.auronix.core.fraud;

import dev.joaopdias.auronix.core.fraud.model.FraudModel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import org.junit.jupiter.api.Test;

import dev.joaopdias.auronix.core.fraud.model.FraudFeatureSchema;

class FraudModelParityTest {
    private static final double SCORE_TOLERANCE = 1.0e-12;

    @Test
    void calculatesThePythonFixedVectorScoreWithinDocumentedTolerance() {
        FraudModel model = new FraudModel(
            "parity-v1",
            "0".repeat(64),
            FraudFeatureSchema.FEATURES,
            new double[] {1000, 100, 0, 1, 30, 0, 0, 1},
            new double[] {500, 100, 2, 4, 60, 1, 3, 2},
            new double[] {0.001, 0.2, 0.5, -0.1, 0.02, 0.4, 0.1, 0.3},
            -1.5,
            0.6
        );

        double score = model.score(new double[] {2500, 200, 3, 5, 10, 1, 2, 4});

        assertThat(score).isCloseTo(0.5653736147259241, within(SCORE_TOLERANCE));
    }

    @Test
    void rejectsFeatureOrderMismatch() {
        FraudModel model = new FraudModel("bad", "0".repeat(64),
            java.util.List.of("amount_minor", "account_age_days"), new double[2], new double[] {1, 1},
            new double[2], 0, 0.5);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> model.score(new double[] {1, 2}))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("schema or order");
    }
}
