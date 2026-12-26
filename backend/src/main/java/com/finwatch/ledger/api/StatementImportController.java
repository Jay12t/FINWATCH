package com.finwatch.ledger.api;

import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.ledger.application.StatementImportService;
import com.finwatch.ledger.application.StatementImportService.ImportCommand;
import com.finwatch.ledger.application.StatementImportService.ImportLine;
import com.finwatch.ledger.application.StatementImportService.ImportResult;
import com.finwatch.ledger.application.StatementImportService.Line;
import com.finwatch.ledger.application.StatementImportService.LineStatus;
import com.finwatch.ledger.domain.TransactionType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Takes transactions read from a statement. The statement itself is never sent here. */
@RestController
@RequestMapping("/api/v1/statement-imports")
public class StatementImportController {
    private static final int MAX_LINES = 500;

    private final StatementImportService statements;

    public StatementImportController(StatementImportService statements) {
        this.statements = statements;
    }

    /** Records nothing. */
    @PostMapping("/check")
    public CheckResponse check(@Valid @RequestBody CheckRequest request, Authentication authentication) {
        return new CheckResponse(statements.check(
                principal(authentication).tenantId(),
                request.accountId(),
                request.lines().stream()
                        .map(line -> new Line(line.type().transactionType(), line.amount(), line.occurredOn(), line.source()))
                        .toList()));
    }

    @PostMapping
    public ImportResponse record(@Valid @RequestBody ImportRequest request, Authentication authentication) {
        FinwatchUserPrincipal principal = principal(authentication);
        ImportResult result = statements.record(new ImportCommand(
                principal.tenantId(),
                principal.userId(),
                request.accountId(),
                request.currency(),
                request.keepBalance(),
                request.lines().stream()
                        .map(line -> new ImportLine(
                                new Line(line.type().transactionType(), line.amount(), line.occurredOn(), line.source()),
                                line.categoryId(),
                                line.description()))
                        .toList()));
        return new ImportResponse(
                result.imported(), result.skipped(), result.balance().stripTrailingZeros().toPlainString());
    }

    private static FinwatchUserPrincipal principal(Authentication authentication) {
        if (authentication == null
                || !(authentication.getPrincipal() instanceof FinwatchUserPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "An authenticated user is required");
        }
        return principal;
    }

    /** A statement line is money in or money out, and nothing else. */
    public enum LineType {
        INCOME(TransactionType.INCOME),
        EXPENSE(TransactionType.EXPENSE);

        private final TransactionType transactionType;

        LineType(TransactionType transactionType) {
            this.transactionType = transactionType;
        }

        private TransactionType transactionType() {
            return transactionType;
        }
    }

    public record CheckRequest(
            @NotNull UUID accountId,
            @NotEmpty @Size(max = MAX_LINES) List<@NotNull @Valid CheckLine> lines) {
    }

    public record CheckLine(
            @NotNull LineType type,
            @NotNull @Positive @Digits(integer = 16, fraction = 8) BigDecimal amount,
            @NotNull LocalDate occurredOn,
            @NotBlank @Size(max = 1000) String source) {
    }

    public record CheckResponse(List<LineStatus> statuses) {
    }

    public record ImportRequest(
            @NotNull UUID accountId,
            @NotBlank @Pattern(regexp = "[A-Z0-9]{3,12}") String currency,
            boolean keepBalance,
            @NotEmpty @Size(max = MAX_LINES) List<@NotNull @Valid RecordLine> lines) {
    }

    public record RecordLine(
            @NotNull LineType type,
            @NotNull @Positive @Digits(integer = 16, fraction = 8) BigDecimal amount,
            @NotNull LocalDate occurredOn,
            @NotBlank @Size(max = 1000) String source,
            UUID categoryId,
            @NotBlank @Size(max = 500) String description) {
    }

    /** {@code balance} is a decimal string so JavaScript clients do not lose precision. */
    public record ImportResponse(int imported, int skipped, String balance) {
    }
}
