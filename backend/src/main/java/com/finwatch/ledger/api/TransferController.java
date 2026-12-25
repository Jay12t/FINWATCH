package com.finwatch.ledger.api;

import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.ledger.application.TransactionService;
import com.finwatch.ledger.application.TransactionService.RecordedTransfer;
import com.finwatch.ledger.application.TransactionService.TransferPage;
import com.finwatch.ledger.application.TransferCommand;
import com.finwatch.ledger.application.TransferView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Moves money between the signed-in user's own accounts. */
@RestController
@RequestMapping("/api/v1/transfers")
class TransferController {
    private static final int MAX_PAGE_SIZE = 100;

    private final TransactionService transactions;

    TransferController(TransactionService transactions) {
        this.transactions = transactions;
    }

    /** Returns 201 for a new transfer and 200 when the same submission was already posted. */
    @PostMapping
    ResponseEntity<TransferResponse> transfer(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody TransferRequest request,
            @AuthenticationPrincipal FinwatchUserPrincipal principal) {
        RecordedTransfer recorded = transactions.transfer(new TransferCommand(
                principal.tenantId(),
                principal.userId(),
                idempotencyKey,
                request.sourceAccountId(),
                request.destinationAccountId(),
                request.amount(),
                request.currency(),
                request.description(),
                request.reference(),
                request.occurredOn()));
        TransferResponse body = TransferResponse.from(recorded.transfer());
        return recorded.replayed()
                ? ResponseEntity.ok(body)
                : ResponseEntity.created(URI.create("/api/v1/transfers/" + body.id())).body(body);
    }

    @GetMapping("/{transferId}")
    TransferResponse get(@PathVariable UUID transferId, @AuthenticationPrincipal FinwatchUserPrincipal principal) {
        return TransferResponse.from(transactions.getTransfer(principal.tenantId(), transferId));
    }

    @GetMapping
    TransferHistoryResponse history(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @AuthenticationPrincipal FinwatchUserPrincipal principal) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Use a page of 0 or more and a size from 1 to " + MAX_PAGE_SIZE + ".");
        }
        return TransferHistoryResponse.from(transactions.transfers(principal.tenantId(), page, size));
    }

    record TransferRequest(
            @NotNull UUID sourceAccountId,
            @NotNull UUID destinationAccountId,
            @NotNull @Positive @Digits(integer = 16, fraction = 8) BigDecimal amount,
            @NotBlank @Pattern(regexp = "[A-Z0-9]{3,12}") String currency,
            @Size(max = 500) String description,
            @Size(max = 160) String reference,
            @NotNull LocalDate occurredOn) {
    }

    /** {@code amount} is a decimal string so JavaScript clients do not lose precision. */
    record TransferResponse(
            UUID id,
            UUID sourceAccountId,
            String sourceAccountName,
            UUID destinationAccountId,
            String destinationAccountName,
            String amount,
            String currency,
            String description,
            String reference,
            LocalDate occurredOn,
            LocalDateTime postedAt) {
        private static TransferResponse from(TransferView view) {
            return new TransferResponse(
                    view.id(),
                    view.sourceAccountId(),
                    view.sourceAccountName(),
                    view.destinationAccountId(),
                    view.destinationAccountName(),
                    view.amount().stripTrailingZeros().toPlainString(),
                    view.currency(),
                    view.description(),
                    view.reference(),
                    view.occurredOn(),
                    view.postedAt());
        }
    }

    record TransferHistoryResponse(List<TransferResponse> items, int page, int size, long totalItems) {
        private static TransferHistoryResponse from(TransferPage history) {
            return new TransferHistoryResponse(
                    history.items().stream().map(TransferResponse::from).toList(),
                    history.page(),
                    history.size(),
                    history.totalItems());
        }
    }
}
