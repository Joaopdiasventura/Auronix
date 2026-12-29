package dev.joaopdias.auronix.core.fraud;

import dev.joaopdias.auronix.core.fraud.model.FraudModel;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import dev.joaopdias.auronix.core.transaction.events.CreateTransferEvent;

@Service
public class FraudScoringService {
    @Autowired
    private FraudModelRegistry modelRegistry;

    @Autowired
    private FraudFeatureService featureService;

    public FraudDecision evaluate(CreateTransferEvent event) {
        FraudModel model = modelRegistry.requireActiveModel();
        double[] features = featureService.features(
            event.eventId(), event.payerUserId(), event.payeeAccountId(), event.amount(),
            featureService.requestCreatedAt(event.eventId())
        );
        double score = model.score(features);
        return new FraudDecision(model, score, score >= model.reviewThreshold());
    }
}
