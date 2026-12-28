package dev.joaopdias.auronix.core.fraud;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import dev.joaopdias.auronix.core.transaction.TransactionService;
import dev.joaopdias.auronix.core.transaction.events.CreateTransferEvent;

@ExtendWith(MockitoExtension.class)
class FraudTransferWorkflowServiceTest {
    private static final UUID EVENT_ID = UUID.fromString("019b1f0d-9b5c-76ab-9a57-34e2d66fbd16");
    private static final UUID PAYER_USER_ID = UUID.fromString("019b1f0d-9b5c-7c5f-9a57-34e2d66fbd10");
    private static final UUID PAYEE_ACCOUNT_ID = UUID.fromString("019b1f0d-9b5c-76ab-9a57-34e2d66fbd13");

    @Mock
    private TransactionService transactionService;
    @Mock
    private FraudTransferRequestService requestService;
    private FraudTransferWorkflowService workflowService;

    @BeforeEach
    void setUp() {
        workflowService = new FraudTransferWorkflowService();
        ReflectionTestUtils.setField(workflowService, "transactionService", transactionService);
        ReflectionTestUtils.setField(workflowService, "requestService", requestService);
    }

    @Test
    void settlesOnlyWhilePersistedApprovalIsStillPending() {
        CreateTransferEvent event = new CreateTransferEvent(EVENT_ID, PAYER_USER_ID, PAYEE_ACCOUNT_ID, 300L);
        when(requestService.lockApprovedRequestForSettlement(EVENT_ID, PAYER_USER_ID, PAYEE_ACCOUNT_ID, 300L)).thenReturn(true);

        assertTrue(workflowService.settle(event));

        verify(transactionService).transfer(event);
        verify(requestService).complete(EVENT_ID);
    }

    @Test
    void doesNotSettleWhenRequestBecameTerminalBeforeSettlement() {
        CreateTransferEvent event = new CreateTransferEvent(EVENT_ID, PAYER_USER_ID, PAYEE_ACCOUNT_ID, 300L);
        when(requestService.lockApprovedRequestForSettlement(EVENT_ID, PAYER_USER_ID, PAYEE_ACCOUNT_ID, 300L)).thenReturn(false);

        assertFalse(workflowService.settle(event));

        verify(transactionService, never()).transfer(event);
        verify(requestService, never()).complete(EVENT_ID);
    }
}
