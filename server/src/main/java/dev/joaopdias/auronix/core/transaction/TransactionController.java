package dev.joaopdias.auronix.core.transaction;

import dev.joaopdias.auronix.core.fraud.dto.FraudTransferRequestResponseDto;

import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.joaopdias.auronix.core.transaction.dto.CreateTransferDto;
import dev.joaopdias.auronix.core.transaction.dto.TransactionResponseDto;
import dev.joaopdias.auronix.shared.security.AuthenticatedUser;
import dev.joaopdias.auronix.core.fraud.FraudTransferRequestService;
import dev.joaopdias.auronix.core.fraud.enums.FraudTransferStatus;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/transaction")
public class TransactionController {
    private static final int MAX_REVIEW_PAGE_SIZE = 50;

    @Autowired
    private TransactionService transactionService;

    @Autowired
    private FraudTransferRequestService fraudTransferRequestService;

    @PostMapping()
    public FraudTransferRequestResponseDto create(
        @AuthenticationPrincipal AuthenticatedUser authentication,
        @RequestBody() @Valid CreateTransferDto createTransferDto
    ) {
        return transactionService.create(authentication.id(), createTransferDto);
    }

    @GetMapping()
    public Page<TransactionResponseDto> findMany(
        @AuthenticationPrincipal AuthenticatedUser authentication,
        Pageable pageable
    ) {
        return transactionService.findByUserId(authentication.id(), pageable);
    }

    @GetMapping("/{id}")
    public TransactionResponseDto findById(
        @AuthenticationPrincipal AuthenticatedUser authentication,
        @PathVariable UUID id
    ) {
        return transactionService.findById(authentication.id(), id);
    }

    @GetMapping("/requests")
    public Page<FraudTransferRequestResponseDto> findTransferRequests(
        @AuthenticationPrincipal AuthenticatedUser authentication,
        @RequestParam(defaultValue = "UNDER_REVIEW") FraudTransferStatus status,
        @PageableDefault(size = 10, sort = "createdAt", direction = org.springframework.data.domain.Sort.Direction.DESC)
        Pageable pageable
    ) {
        if (status != FraudTransferStatus.UNDER_REVIEW)
            throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.BAD_REQUEST,
                "Only transfer requests under review can be listed here"
            );
        Pageable boundedPageable = org.springframework.data.domain.PageRequest.of(
            pageable.getPageNumber(), Math.min(pageable.getPageSize(), MAX_REVIEW_PAGE_SIZE), pageable.getSort()
        );
        return fraudTransferRequestService.findUnderReviewByPayer(authentication.id(), boundedPageable);
    }

    @GetMapping("/request/{id}")
    public FraudTransferRequestResponseDto findTransferRequest(
        @AuthenticationPrincipal AuthenticatedUser authentication,
        @PathVariable UUID id
    ) {
        return fraudTransferRequestService.findByPayer(id, authentication.id());
    }
}
