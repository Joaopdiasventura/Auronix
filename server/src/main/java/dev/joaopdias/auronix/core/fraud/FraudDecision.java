package dev.joaopdias.auronix.core.fraud;

import dev.joaopdias.auronix.core.fraud.model.FraudModel;

public record FraudDecision(FraudModel model, double score, boolean review) {
}
