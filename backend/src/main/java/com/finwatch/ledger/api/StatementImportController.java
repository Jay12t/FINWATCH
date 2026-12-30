package com.finwatch.ledger.api;

import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.ledger.application.StatementImportRepository.StatementImport;
import com.finwatch.ledger.application.StatementImportService;
import com.finwatch.ledger.application.StatementImportService.ImportCommand;
import com.finwatch.ledger.application.StatementImportService.ImportLine;
import com.finwatch.ledger.application.StatementImportService.ImportResult;
import com.finwatch.ledger.application.StatementImportService.Line;
import com.finwatch.ledger.application.StatementImportService.LineStatus;
import com.finwatch.ledger.application.StatementImportService.Removal;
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
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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
        return new ImportResponse(result.imported(), result.skipped(), plain(result.balance()));
    }

    /** Imports that can be deleted, newest first. */
    @GetMapping
    public List<ImportedStatement> list(Authentication authentication) {
        return statements.list(principal(authentication).tenantId()).stream().map(ImportedStatement::from).toList();
    }

    /** Takes back every transaction of one import. The statement can be imported again afterwards. */
    @DeleteMapping("/{importId}")
    public RemovalResponse remove(@PathVariable UUID importId, Authentication authentication) {
        FinwatchUserPrincipal principal = principal(authentication);
        Removal removal = statements.remove(principal.tenantId(), principal.userId(), importId);
        return new RemovalResponse(removal.removed(), plain(removal.balance()));
    }

    private static String plain(BigDecimal amount) {
        return amount.stripTrailingZeros().toPlainString();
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

    public record RemovalResponse(int removed, String balance) {
    }

    /** The balances are of the account, now and once this import is deleted. */
    public record ImportedStatement(
            UUID id,
            UUID accountId,
            String accountName,
            boolean accountRemoved,
            String currency,
            LocalDate importedOn,
            int count,
            LocalDate from,
            LocalDate to,
            String balance,
            String balanceAfterRemoval) {
        private static ImportedStatement from(StatementImport statement) {
            return new ImportedStatement(statement.id(), statement.accountId(), statement.accountName(),
                    statement.accountRemoved(), statement.currency(), statement.importedOn(), statement.count(),
                    statement.from(), statement.to(),
                    plain(statement.balance()), plain(statement.balanceAfterRemoval()));
        }
    }
}
