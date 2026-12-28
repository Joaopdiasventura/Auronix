package dev.joaopdias.auronix.core.fraud;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FraudTransferRequestRepository extends JpaRepository<FraudTransferRequest, UUID> {
    Optional<FraudTransferRequest> findByIdAndPayerUserId(UUID id, UUID payerUserId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select request from FraudTransferRequest request where request.id = :id")
    Optional<FraudTransferRequest> findForUpdate(@Param("id") UUID id);
}
