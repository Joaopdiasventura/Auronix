package dev.joaopdias.auronix.core.fraud;

import dev.joaopdias.auronix.core.fraud.entities.FraudTransferRequest;
import dev.joaopdias.auronix.core.fraud.enums.FraudTransferStatus;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FraudTransferRequestRepository extends JpaRepository<FraudTransferRequest, UUID> {
    @EntityGraph(attributePaths = {"payeeAccount.user"})
    Page<FraudTransferRequest> findByPayerUser_IdAndStatus(UUID payerUserId, FraudTransferStatus status, Pageable pageable);

    @EntityGraph(attributePaths = {"payeeAccount.user"})
    Optional<FraudTransferRequest> findByIdAndPayerUserId(UUID id, UUID payerUserId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select request from FraudTransferRequest request where request.id = :id")
    Optional<FraudTransferRequest> findForUpdate(@Param("id") UUID id);
}
