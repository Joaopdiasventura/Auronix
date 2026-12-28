package dev.joaopdias.auronix.core.fraud;

public record FraudDecision(FraudModel model, double score, boolean review) {
}
