package dev.joaopdias.auronix.shared.notification;

import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import dev.joaopdias.auronix.config.RabbitNames;
import dev.joaopdias.auronix.core.transaction.events.TransferRequestStateEvent;
import dev.joaopdias.auronix.shared.messaging.IdempotentMessageService;

@Component
public class TransferRequestNotificationConsumer {
    @Autowired
    private NotificationService notificationService;

    @Autowired
    private IdempotentMessageService idempotentMessageService;

    @RabbitListener(queues = RabbitNames.TRANSFER_REQUEST_UPDATED_QUEUE)
    public void handle(TransferRequestStateEvent event) {
        idempotentMessageService.process(
            event.eventId(),
            RabbitNames.TRANSFER_REQUEST_UPDATED_ROUTING_KEY,
            event.requestId(),
            () -> notificationService.notifyTransferRequestUpdated(event)
        );
    }
}
