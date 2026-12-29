package dev.joaopdias.auronix.core.fraud;

import java.time.Instant;
import java.util.UUID;

public record FraudTransferRequestResponseDto(
    UUID id,
    FraudTransferStatus status,
    long amount,
    String recipientName,
    String recipientEmail,
    Instant createdAt,
    Instant updatedAt
) {
    public static FraudTransferRequestResponseDto from(FraudTransferRequest request) {
        return new FraudTransferRequestResponseDto(
            request.getId(), request.getStatus(), request.getAmount(),
            request.getPayeeAccount().getUser().getName(), request.getPayeeAccount().getUser().getEmail(),
            request.getCreatedAt(), request.getUpdatedAt()
        );
    }
}
