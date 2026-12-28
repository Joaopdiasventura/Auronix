package dev.joaopdias.auronix.core.fraud;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.joaopdias.auronix.core.transaction.TransactionService;
import dev.joaopdias.auronix.core.transaction.events.CreateTransferEvent;

@Service
public class FraudTransferWorkflowService {
    @Autowired
    private TransactionService transactionService;

    @Autowired
    private FraudTransferRequestService requestService;

    @Transactional
    public boolean settle(CreateTransferEvent event) {
        if (!requestService.lockApprovedRequestForSettlement(
            event.eventId(), event.payerUserId(), event.payeeAccountId(), event.amount())) return false;
        transactionService.transfer(event);
        requestService.complete(event.eventId());
        return true;
    }
}
