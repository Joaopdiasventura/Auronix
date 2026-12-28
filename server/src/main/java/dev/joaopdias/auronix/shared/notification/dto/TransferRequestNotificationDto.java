package dev.joaopdias.auronix.shared.notification.dto;

import java.time.Instant;
import java.util.UUID;

public record TransferRequestNotificationDto(
    UUID requestId,
    String status,
    Instant updatedAt,
    String type
) {
}
