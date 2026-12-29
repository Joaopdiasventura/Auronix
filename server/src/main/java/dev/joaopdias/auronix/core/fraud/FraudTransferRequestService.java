package dev.joaopdias.auronix.core.fraud;

import dev.joaopdias.auronix.core.fraud.dto.FraudTransferRequestResponseDto;
import dev.joaopdias.auronix.core.fraud.entities.FraudTransferRequest;
import dev.joaopdias.auronix.core.fraud.enums.FraudDecisionResult;
import dev.joaopdias.auronix.core.fraud.enums.FraudTransferStatus;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import dev.joaopdias.auronix.core.transaction.TransactionProducer;
import dev.joaopdias.auronix.core.transaction.events.TransferRequestStateEvent;
import dev.joaopdias.auronix.core.account.AccountRepository;

@Service
public class FraudTransferRequestService {
    @Autowired
    private FraudTransferRequestRepository requestRepository;

    @Autowired
    private TransactionProducer transactionProducer;

    @Autowired
    private AccountRepository accountRepository;

    @Transactional(readOnly = true)
    public FraudTransferRequestResponseDto findByPayer(UUID requestId, UUID payerUserId) {
        return requestRepository.findByIdAndPayerUserId(requestId, payerUserId)
            .map(FraudTransferRequestResponseDto::from)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Transferência não encontrada"));
    }

    @Transactional(readOnly = true)
    public Page<FraudTransferRequestResponseDto> findUnderReviewByPayer(UUID payerUserId, Pageable pageable) {
        return requestRepository.findByPayerUser_IdAndStatus(payerUserId, FraudTransferStatus.UNDER_REVIEW, pageable)
            .map(FraudTransferRequestResponseDto::from);
    }

    @Transactional(readOnly = true)
    public boolean isPending(UUID requestId) {
        return requestRepository.findById(requestId)
            .map(request -> request.getStatus() == FraudTransferStatus.PENDING_EVALUATION)
            .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean canProcess(UUID requestId) {
        return requestRepository.findById(requestId)
            .map(request -> request.getStatus() == FraudTransferStatus.PENDING_EVALUATION ||
                request.getStatus() == FraudTransferStatus.AUTHORIZED_FOR_SETTLEMENT)
            .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean isAuthorized(UUID requestId) {
        return requestRepository.findById(requestId)
            .map(request -> request.getStatus() == FraudTransferStatus.AUTHORIZED_FOR_SETTLEMENT)
            .orElse(false);
    }

    @Transactional
    public boolean lockApprovedRequestForSettlement(UUID requestId, UUID payerUserId, UUID payeeAccountId, long amount) {
        FraudTransferRequest request = requestRepository.findForUpdate(requestId).orElseThrow();
        UUID currentPayerAccountId = accountRepository.findIdByUserId(payerUserId).orElse(null);
        if (!request.getPayerUser().getId().equals(payerUserId) ||
            !request.getPayerAccount().getId().equals(currentPayerAccountId) ||
            !request.getPayeeAccount().getId().equals(payeeAccountId) || request.getAmount() != amount) {
            throw new IllegalStateException("transfer event does not match its persisted request");
        }
        if (request.getStatus() == FraudTransferStatus.AUTHORIZED_FOR_SETTLEMENT) return true;
        return request.getStatus() == FraudTransferStatus.PENDING_EVALUATION &&
            request.getModelVersion() != null && request.getFraudScore() != null &&
            request.getReviewThreshold() != null && request.getFraudScore() < request.getReviewThreshold();
    }

    @Transactional
    public FraudDecisionResult recordDecision(UUID requestId, FraudDecision decision) {
        FraudTransferRequest request = requestRepository.findForUpdate(requestId).orElseThrow();
        if (request.getStatus() != FraudTransferStatus.PENDING_EVALUATION) return FraudDecisionResult.ALREADY_TERMINAL;
        request.setModelVersion(decision.model().modelVersion());
        request.setFraudScore(decision.score());
        request.setReviewThreshold(decision.model().reviewThreshold());
        if (decision.review()) {
            request.setReasonCodes("[\"REVIEW_THRESHOLD_EXCEEDED\"]");
            moveTo(request, FraudTransferStatus.UNDER_REVIEW);
        } else {
            request.setReasonCodes("[\"BELOW_REVIEW_THRESHOLD\"]");
            request.setUpdatedAt(Instant.now());
            requestRepository.save(request);
        }
        return decision.review() ? FraudDecisionResult.UNDER_REVIEW : FraudDecisionResult.APPROVE_FOR_SETTLEMENT;
    }

    @Transactional
    public void complete(UUID requestId) {
        FraudTransferRequest request = requestRepository.findForUpdate(requestId).orElseThrow();
        if (request.getStatus() != FraudTransferStatus.PENDING_EVALUATION &&
            request.getStatus() != FraudTransferStatus.AUTHORIZED_FOR_SETTLEMENT) return;
        request.setReasonCodes("[\"SETTLEMENT_COMPLETED\"]");
        moveTo(request, FraudTransferStatus.COMPLETED);
    }

    @Transactional
    public void reject(UUID requestId, String reasonCode) {
        transitionProcessable(requestId, FraudTransferStatus.REJECTED, reasonCode);
    }

    @Transactional
    public void markTechnicalFailure(UUID requestId, String reasonCode) {
        transitionProcessable(requestId, FraudTransferStatus.TECHNICAL_FAILURE, reasonCode);
    }

    private void transitionProcessable(UUID requestId, FraudTransferStatus status, String reasonCode) {
        FraudTransferRequest request = requestRepository.findForUpdate(requestId).orElseThrow();
        if (request.getStatus() != FraudTransferStatus.PENDING_EVALUATION &&
            request.getStatus() != FraudTransferStatus.AUTHORIZED_FOR_SETTLEMENT) return;
        request.setReasonCodes("[\"" + reasonCode + "\"]");
        moveTo(request, status);
    }

    private void moveTo(FraudTransferRequest request, FraudTransferStatus status) {
        request.setStatus(status);
        request.setUpdatedAt(Instant.now());
        requestRepository.save(request);
        transactionProducer.publishTransferRequestUpdated(new TransferRequestStateEvent(
            UUID.randomUUID(), request.getId(), request.getPayerUser().getId(), status.name(), request.getUpdatedAt()
        ));
    }
}
