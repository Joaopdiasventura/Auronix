package dev.joaopdias.auronix.core.transaction;

import static org.mockito.Mockito.any;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import dev.joaopdias.auronix.core.fraud.FraudDecision;
import dev.joaopdias.auronix.core.fraud.enums.FraudDecisionResult;
import dev.joaopdias.auronix.core.fraud.model.FraudModel;
import dev.joaopdias.auronix.core.fraud.FraudModelUnavailableException;
import dev.joaopdias.auronix.core.fraud.FraudScoringService;
import dev.joaopdias.auronix.core.fraud.FraudTransferRequestService;
import dev.joaopdias.auronix.core.fraud.FraudTransferWorkflowService;
import dev.joaopdias.auronix.core.transaction.events.CreateTransferEvent;
import dev.joaopdias.auronix.core.fraud.model.FraudFeatureSchema;
import dev.joaopdias.auronix.shared.messaging.IdempotentMessageService;

@ExtendWith(MockitoExtension.class)
class TransactionConsumerTest {
    private static final UUID PAYER_USER_ID = UUID.fromString("019b1f0d-9b5c-7c5f-9a57-34e2d66fbd10");
    private static final UUID EVENT_ID = UUID.fromString("019b1f0d-9b5c-76ab-9a57-34e2d66fbd16");
    private static final UUID PAYEE_ACCOUNT_ID = UUID.fromString("019b1f0d-9b5c-76ab-9a57-34e2d66fbd13");

    @Mock
    private IdempotentMessageService idempotentMessageService;
    @Mock
    private FraudScoringService fraudScoringService;
    @Mock
    private FraudTransferRequestService fraudTransferRequestService;
    @Mock
    private FraudTransferWorkflowService fraudTransferWorkflowService;
    private TransactionConsumer transactionConsumer;

    @BeforeEach
    void setUp() {
        transactionConsumer = new TransactionConsumer();
        ReflectionTestUtils.setField(transactionConsumer, "idempotentMessageService", idempotentMessageService);
        ReflectionTestUtils.setField(transactionConsumer, "fraudScoringService", fraudScoringService);
        ReflectionTestUtils.setField(transactionConsumer, "fraudTransferRequestService", fraudTransferRequestService);
        ReflectionTestUtils.setField(transactionConsumer, "fraudTransferWorkflowService", fraudTransferWorkflowService);
    }

    @Test
    void scoresBeforeIdempotentSettlement() {
        CreateTransferEvent event = new CreateTransferEvent(EVENT_ID, PAYER_USER_ID, PAYEE_ACCOUNT_ID, 300L);
        FraudDecision decision = new FraudDecision(model(), 0.1, false);
        when(fraudTransferRequestService.canProcess(EVENT_ID)).thenReturn(true);
        when(fraudTransferRequestService.isAuthorized(EVENT_ID)).thenReturn(false);
        when(fraudScoringService.evaluate(event)).thenReturn(decision);
        when(fraudTransferRequestService.recordDecision(EVENT_ID, decision)).thenReturn(FraudDecisionResult.APPROVE_FOR_SETTLEMENT);
        when(idempotentMessageService.process(eq(EVENT_ID), eq("transfer.create"), eq(PAYEE_ACCOUNT_ID), any(Runnable.class)))
            .thenAnswer(invocation -> {
                Runnable action = invocation.getArgument(3);
                action.run();
                return true;
            });

        transactionConsumer.handleCreateTransfer(event);

        verify(fraudScoringService).evaluate(event);
        verify(fraudTransferRequestService).recordDecision(EVENT_ID, decision);
        verify(idempotentMessageService).process(eq(EVENT_ID), eq("transfer.create"), eq(PAYEE_ACCOUNT_ID), any(Runnable.class));
        verify(fraudTransferWorkflowService).settle(event);
    }

    @Test
    void reviewDecisionDoesNotSettle() {
        CreateTransferEvent event = new CreateTransferEvent(EVENT_ID, PAYER_USER_ID, PAYEE_ACCOUNT_ID, 300L);
        FraudDecision decision = new FraudDecision(model(), 0.8, true);
        when(fraudTransferRequestService.canProcess(EVENT_ID)).thenReturn(true);
        when(fraudTransferRequestService.isAuthorized(EVENT_ID)).thenReturn(false);
        when(fraudScoringService.evaluate(event)).thenReturn(decision);
        when(fraudTransferRequestService.recordDecision(EVENT_ID, decision)).thenReturn(FraudDecisionResult.UNDER_REVIEW);

        transactionConsumer.handleCreateTransfer(event);

        verify(fraudTransferRequestService).recordDecision(EVENT_ID, decision);
        verifyNoInteractions(idempotentMessageService, fraudTransferWorkflowService);
    }

    @Test
    void repeatedDeliveryOfTerminalRequestDoesNotRescore() {
        CreateTransferEvent event = new CreateTransferEvent(EVENT_ID, PAYER_USER_ID, PAYEE_ACCOUNT_ID, 300L);
        when(fraudTransferRequestService.canProcess(EVENT_ID)).thenReturn(false);

        transactionConsumer.handleCreateTransfer(event);

        verify(fraudScoringService, never()).evaluate(event);
        verifyNoInteractions(idempotentMessageService, fraudTransferWorkflowService);
    }

    @Test
    void missingActiveModelMarksRequestTechnicalFailureAndNeverSettles() {
        CreateTransferEvent event = new CreateTransferEvent(EVENT_ID, PAYER_USER_ID, PAYEE_ACCOUNT_ID, 300L);
        when(fraudTransferRequestService.canProcess(EVENT_ID)).thenReturn(true);
        when(fraudTransferRequestService.isAuthorized(EVENT_ID)).thenReturn(false);
        when(fraudScoringService.evaluate(event)).thenThrow(new FraudModelUnavailableException("no active model"));

        transactionConsumer.handleCreateTransfer(event);

        verify(fraudTransferRequestService).markTechnicalFailure(EVENT_ID, "MODEL_UNAVAILABLE");
        verifyNoInteractions(idempotentMessageService, fraudTransferWorkflowService);
    }

    @Test
    void authorizedReviewedRequestSkipsFraudRescoringAndSettlesThroughIdempotentWorkflow() {
        CreateTransferEvent event = new CreateTransferEvent(EVENT_ID, PAYER_USER_ID, PAYEE_ACCOUNT_ID, 300L);
        when(fraudTransferRequestService.canProcess(EVENT_ID)).thenReturn(true);
        when(fraudTransferRequestService.isAuthorized(EVENT_ID)).thenReturn(true);
        when(idempotentMessageService.process(eq(EVENT_ID), eq("transfer.create"), eq(PAYEE_ACCOUNT_ID), any(Runnable.class)))
            .thenAnswer(invocation -> {
                Runnable action = invocation.getArgument(3);
                action.run();
                return true;
            });

        transactionConsumer.handleCreateTransfer(event);

        verify(fraudScoringService, never()).evaluate(event);
        verify(fraudTransferWorkflowService).settle(event);
    }

    private FraudModel model() {
        return new FraudModel("test", "0".repeat(64), FraudFeatureSchema.FEATURES,
            new double[8], new double[] {1, 1, 1, 1, 1, 1, 1, 1}, new double[8], 0, 0.5);
    }
}
