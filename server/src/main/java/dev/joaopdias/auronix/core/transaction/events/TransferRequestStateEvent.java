package dev.joaopdias.auronix.core.transaction.events;

import java.time.Instant;
import java.util.UUID;

public record TransferRequestStateEvent(
    UUID eventId,
    UUID requestId,
    UUID payerUserId,
    String status,
    Instant updatedAt
) {
}
