package dev.joaopdias.auronix.core.fraud;

import java.time.Instant;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import dev.joaopdias.auronix.core.transaction.TransactionProducer;
import dev.joaopdias.auronix.core.transaction.events.TransferRequestStateEvent;

@Service
public class FraudTransferRequestService {
    @Autowired
    private FraudTransferRequestRepository requestRepository;

    @Autowired
    private TransactionProducer transactionProducer;

    @Transactional(readOnly = true)
    public FraudTransferRequestResponseDto findByPayer(UUID requestId, UUID payerUserId) {
        return requestRepository.findByIdAndPayerUserId(requestId, payerUserId)
            .map(FraudTransferRequestResponseDto::from)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Transferência não encontrada"));
    }

    @Transactional(readOnly = true)
    public boolean isPending(UUID requestId) {
        return requestRepository.findById(requestId)
            .map(request -> request.getStatus() == FraudTransferStatus.PENDING_EVALUATION)
            .orElse(false);
    }

    @Transactional
    public boolean lockApprovedRequestForSettlement(UUID requestId, UUID payerUserId, UUID payeeAccountId, long amount) {
        FraudTransferRequest request = requestRepository.findForUpdate(requestId).orElseThrow();
        if (!request.getPayerUser().getId().equals(payerUserId) ||
            !request.getPayeeAccount().getId().equals(payeeAccountId) || request.getAmount() != amount) {
            throw new IllegalStateException("transfer event does not match its persisted request");
        }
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
        transitionPending(requestId, FraudTransferStatus.COMPLETED, "SETTLEMENT_COMPLETED");
    }

    @Transactional
    public void reject(UUID requestId, String reasonCode) {
        transitionPending(requestId, FraudTransferStatus.REJECTED, reasonCode);
    }

    @Transactional
    public void markTechnicalFailure(UUID requestId, String reasonCode) {
        transitionPending(requestId, FraudTransferStatus.TECHNICAL_FAILURE, reasonCode);
    }

    private void transitionPending(UUID requestId, FraudTransferStatus status, String reasonCode) {
        FraudTransferRequest request = requestRepository.findForUpdate(requestId).orElseThrow();
        if (request.getStatus() != FraudTransferStatus.PENDING_EVALUATION) return;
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
