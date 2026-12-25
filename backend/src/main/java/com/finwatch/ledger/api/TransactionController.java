package com.finwatch.ledger.api;

import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.ledger.application.RecordTransactionCommand;
import com.finwatch.ledger.application.TransactionCategoryService;
import com.finwatch.ledger.application.TransactionRepository.HistoryFilter;
import com.finwatch.ledger.application.TransactionService;
import com.finwatch.ledger.application.TransactionService.HistoryPage;
import com.finwatch.ledger.application.TransactionService.RecordedTransaction;
import com.finwatch.ledger.application.TransactionView;
import com.finwatch.ledger.domain.EntrySide;
import com.finwatch.ledger.domain.TransactionCategory;
import com.finwatch.ledger.domain.TransactionType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class TransactionController {
    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    private static final int MAX_PAGE_SIZE = 100;

    private final TransactionService transactions;
    private final TransactionCategoryService categories;

    public TransactionController(TransactionService transactions, TransactionCategoryService categories) {
        this.transactions = transactions;
        this.categories = categories;
    }

    /** Returns 201 for a new posting and 200 when the same submission was already posted. */
    @PostMapping("/transactions")
    public ResponseEntity<TransactionResponse> record(
            @RequestHeader(IDEMPOTENCY_KEY) String idempotencyKey,
            @Valid @RequestBody RecordTransactionRequest request,
            Authentication authentication) {
        FinwatchUserPrincipal principal = principal(authentication);
        return response(transactions.record(new RecordTransactionCommand(
                principal.tenantId(),
                principal.userId(),
                idempotencyKey,
                request.type(),
                request.accountId(),
                request.amount(),
                request.currency(),
                request.categoryId(),
                request.description(),
                request.occurredOn())));
    }

    @PostMapping("/transactions/{transactionId}/reversal")
    public ResponseEntity<TransactionResponse> reverse(
            @PathVariable UUID transactionId,
            @RequestHeader(IDEMPOTENCY_KEY) String idempotencyKey,
            Authentication authentication) {
        FinwatchUserPrincipal principal = principal(authentication);
        return response(transactions.reverse(
                principal.tenantId(), principal.userId(), idempotencyKey, transactionId));
    }

    @GetMapping("/transactions/{transactionId}")
    public TransactionResponse get(@PathVariable UUID transactionId, Authentication authentication) {
        return TransactionResponse.from(transactions.get(principal(authentication).tenantId(), transactionId));
    }

    @GetMapping("/transactions")
    public HistoryResponse history(
            @RequestParam(required = false) UUID accountId,
            @RequestParam(required = false) TransactionType type,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to,
            @RequestParam(defaultValue = "false") boolean trackedOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            Authentication authentication) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Use a page of 0 or more and a size from 1 to " + MAX_PAGE_SIZE + ".");
        }
        return HistoryResponse.from(transactions.history(
                principal(authentication).tenantId(),
                new HistoryFilter(accountId, type, from, to, trackedOnly), page, size));
    }

    @GetMapping("/transaction-categories")
    public List<CategoryResponse> listCategories(Authentication authentication) {
        return categories.list(principal(authentication).tenantId()).stream()
                .map(CategoryResponse::from)
                .toList();
    }

    @PostMapping("/transaction-categories")
    @ResponseStatus(HttpStatus.CREATED)
    public CategoryResponse createCategory(
            @Valid @RequestBody CreateCategoryRequest request,
            Authentication authentication) {
        return CategoryResponse.from(categories.create(
                principal(authentication).tenantId(), request.kind(), request.name()));
    }

    @DeleteMapping("/transaction-categories/{categoryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archiveCategory(@PathVariable UUID categoryId, Authentication authentication) {
        categories.archive(principal(authentication).tenantId(), categoryId);
    }

    private static ResponseEntity<TransactionResponse> response(RecordedTransaction recorded) {
        TransactionResponse body = TransactionResponse.from(recorded.transaction());
        return recorded.replayed()
                ? ResponseEntity.ok(body)
                : ResponseEntity.created(URI.create("/api/v1/transactions/" + body.id())).body(body);
    }

    private static FinwatchUserPrincipal principal(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof FinwatchUserPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An authenticated user is required");
        }
        return principal;
    }

    public record RecordTransactionRequest(
            @NotNull TransactionType type,
            @NotNull UUID accountId,
            @NotNull @Positive @Digits(integer = 16, fraction = 8) BigDecimal amount,
            @NotBlank @Pattern(regexp = "[A-Z0-9]{3,12}") String currency,
            UUID categoryId,
            @NotBlank @Size(max = 500) String description,
            @NotNull LocalDate occurredOn) {
    }

    public record CreateCategoryRequest(
            @NotNull TransactionCategory.Kind kind,
            @NotBlank @Size(max = 100) String name) {
    }

    /** {@code amount} is a decimal string so JavaScript clients do not lose precision. */
    public record TransactionResponse(
            UUID id,
            TransactionType type,
            Direction direction,
            String description,
            String amount,
            String currency,
            UUID accountId,
            String accountName,
            UUID categoryId,
            String categoryName,
            LocalDate occurredOn,
            LocalDateTime postedAt,
            UUID reversalOfTransactionId,
            UUID reversedByTransactionId,
            boolean reversible) {
        private static TransactionResponse from(TransactionView view) {
            return new TransactionResponse(
                    view.id(),
                    view.type(),
                    view.accountSide() == EntrySide.DEBIT ? Direction.IN : Direction.OUT,
                    view.description(),
                    view.amount().stripTrailingZeros().toPlainString(),
                    view.currency(),
                    view.accountId(),
                    view.accountName(),
                    view.categoryId(),
                    view.categoryName(),
                    view.occurredOn(),
                    view.postedAt(),
                    view.reversalOfTransactionId(),
                    view.reversedByTransactionId(),
                    view.reversible());
        }
    }

    public enum Direction {
        IN,
        OUT
    }

    public record HistoryResponse(List<TransactionResponse> items, int page, int size, long totalItems) {
        private static HistoryResponse from(HistoryPage history) {
            return new HistoryResponse(
                    history.items().stream().map(TransactionResponse::from).toList(),
                    history.page(),
                    history.size(),
                    history.totalItems());
        }
    }

    public record CategoryResponse(UUID id, String name, TransactionCategory.Kind kind) {
        private static CategoryResponse from(TransactionCategory category) {
            return new CategoryResponse(category.id(), category.name(), category.kind());
        }
    }
}
