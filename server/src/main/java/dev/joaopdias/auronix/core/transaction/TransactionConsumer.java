package dev.joaopdias.auronix.core.transaction;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.joaopdias.auronix.config.RabbitNames;
import dev.joaopdias.auronix.core.transaction.events.CreateTransferEvent;
import dev.joaopdias.auronix.core.fraud.FraudDecision;
import dev.joaopdias.auronix.core.fraud.enums.FraudDecisionResult;
import dev.joaopdias.auronix.core.fraud.FraudModelUnavailableException;
import dev.joaopdias.auronix.core.fraud.FraudScoringService;
import dev.joaopdias.auronix.core.fraud.FraudTransferRequestService;
import dev.joaopdias.auronix.core.fraud.FraudTransferWorkflowService;
import dev.joaopdias.auronix.shared.messaging.IdempotentMessageService;
import org.springframework.web.server.ResponseStatusException;

@Component
public class TransactionConsumer {

    private static final Logger logger = LoggerFactory.getLogger(TransactionConsumer.class);

    @Autowired
    private IdempotentMessageService idempotentMessageService;

    @Autowired
    private FraudScoringService fraudScoringService;

    @Autowired
    private FraudTransferRequestService fraudTransferRequestService;

    @Autowired
    private FraudTransferWorkflowService fraudTransferWorkflowService;

    @RabbitListener(queues = RabbitNames.TRANSFER_CREATE_QUEUE)
    public void handleCreateTransfer(CreateTransferEvent event) {
        if (!fraudTransferRequestService.canProcess(event.eventId()))
            return;
        try {
            if (!fraudTransferRequestService.isAuthorized(event.eventId())) {
                FraudDecision decision = fraudScoringService.evaluate(event);
                if (fraudTransferRequestService.recordDecision(event.eventId(),
                        decision) != FraudDecisionResult.APPROVE_FOR_SETTLEMENT)
                    return;
            }
            idempotentMessageService.process(
                    event.eventId(),
                    "transfer.create",
                    event.payeeAccountId(),
                    () -> fraudTransferWorkflowService.settle(event));
        } catch (FraudModelUnavailableException exception) {
            fraudTransferRequestService.markTechnicalFailure(event.eventId(), "MODEL_UNAVAILABLE");
        } catch (ResponseStatusException exception) {
            fraudTransferRequestService.reject(event.eventId(), "SETTLEMENT_REVALIDATION_FAILED");
        } catch (RuntimeException exception) {
            logger.error(
                    "Transfer processing failed for eventId={}",
                    event.eventId(),
                    exception);
            fraudTransferRequestService.markTechnicalFailure(event.eventId(), "PROCESSING_FAILURE");
        }
    }
}
