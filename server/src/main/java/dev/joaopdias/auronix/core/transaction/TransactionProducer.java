package dev.joaopdias.auronix.core.transaction;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.UUID;

import dev.joaopdias.auronix.config.RabbitNames;
import dev.joaopdias.auronix.core.transaction.events.CreateTransferEvent;
import dev.joaopdias.auronix.core.transaction.events.TransactionCompletedEvent;
import dev.joaopdias.auronix.core.transaction.events.TransferRequestStateEvent;
import dev.joaopdias.auronix.shared.outbox.OutboxService;

@Component
public class TransactionProducer {
    @Autowired
    private OutboxService outboxService;

    public void publishCreateTransfer(CreateTransferEvent event) {
        outboxService.enqueue(
            event.eventId(),
            "transfer.create",
            event.payeeAccountId(),
            RabbitNames.TRANSACTION_EXCHANGE,
            RabbitNames.TRANSFER_CREATE_ROUTING_KEY,
            event
        );
    }

    public void publishAuthorizedTransfer(CreateTransferEvent event) {
        // The request ID remains the idempotency key consumed by the worker.
        // The outbox row needs a distinct event ID because its first publish used the request ID.
        outboxService.enqueue(
            UUID.randomUUID(),
            "transfer.authorized",
            event.eventId(),
            RabbitNames.TRANSACTION_EXCHANGE,
            RabbitNames.TRANSFER_CREATE_ROUTING_KEY,
            event
        );
    }

    public void publishTransactionCompleted(TransactionCompletedEvent event) {
        outboxService.enqueue(
            event.eventId(),
            "transaction.completed",
            event.transactionId(),
            RabbitNames.TRANSACTION_EXCHANGE,
            RabbitNames.TRANSACTION_COMPLETED_ROUTING_KEY,
            event
        );
    }

    public void publishTransferRequestUpdated(TransferRequestStateEvent event) {
        outboxService.enqueue(
            event.eventId(),
            RabbitNames.TRANSFER_REQUEST_UPDATED_ROUTING_KEY,
            event.requestId(),
            RabbitNames.TRANSACTION_EXCHANGE,
            RabbitNames.TRANSFER_REQUEST_UPDATED_ROUTING_KEY,
            event
        );
    }
}
