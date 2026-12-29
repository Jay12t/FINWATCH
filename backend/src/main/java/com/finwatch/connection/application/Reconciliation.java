package com.finwatch.connection.application;

import com.finwatch.connection.domain.ExternalLine;
import com.finwatch.connection.domain.ExternalLine.ReviewReason;
import com.finwatch.connection.domain.ExternalLine.Status;
import com.finwatch.connection.domain.LinkedAccount;
import com.finwatch.connection.infrastructure.JdbcConnectionRepository;
import com.finwatch.connection.infrastructure.JdbcExternalLineRepository;
import com.finwatch.connection.infrastructure.JdbcExternalLineRepository.Position;
import com.finwatch.connection.infrastructure.JdbcExternalLineRepository.Recorded;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.ledger.application.StatementImportService;
import com.finwatch.ledger.application.StatementImportService.ImportCommand;
import com.finwatch.ledger.application.StatementImportService.ImportLine;
import com.finwatch.ledger.application.StatementImportService.ImportedTransfer;
import com.finwatch.ledger.application.StatementImportService.Line;
import com.finwatch.ledger.application.TransactionException;
import com.finwatch.ledger.application.TransactionService;
import com.finwatch.ledger.application.TransactionView;
import com.finwatch.ledger.application.TransferCommand;
import com.finwatch.ledger.domain.TransactionType;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Decides what each reported line means: something already recorded, a move between the person's own accounts,
 * or new income or a new expense. Anything uncertain waits for the person and counts nowhere until then.
 */
@Service
@Transactional
public class Reconciliation {
    /** Banks and people often write the same payment on different days. */
    private static final int DAYS_APART = 3;
    private static final int REVERSAL_DAYS = 10;
    private static final Duration BALANCE_TOO_OLD = Duration.ofDays(3);
    private static final Pattern REVERSAL = Pattern.compile("revers|refund|returned", Pattern.CASE_INSENSITIVE);

    private final JdbcConnectionRepository connections;
    private final JdbcExternalLineRepository lines;
    private final StatementImportService statements;
    private final TransactionService transactions;

    Reconciliation(
            JdbcConnectionRepository connections,
            JdbcExternalLineRepository lines,
            StatementImportService statements,
            TransactionService transactions) {
        this.connections = connections;
        this.lines = lines;
        this.statements = statements;
        this.transactions = transactions;
    }

    /** Handles every line that nothing has been done with. All of it is stored, or none. */
    void settle(UUID tenantId, UUID userId) {
        connections.lockAll(tenantId, userId);
        List<ExternalLine> open = new ArrayList<>(lines.findUnmatched(tenantId, userId));
        if (open.isEmpty()) {
            return;
        }
        List<ExternalLine> waiting = lines.findForReview(tenantId, userId);
        matchRecorded(tenantId, open, ids(waiting, ExternalLine::suggestedTransactionId));

        if (!open.isEmpty()) {
            Set<UUID> suggested = ids(waiting, ExternalLine::suggestedLineId);
            List<ExternalLine> posted = new ArrayList<>(lines.findPosted(tenantId, userId,
                    open.get(0).occurredOn().minusDays(REVERSAL_DAYS),
                    open.get(open.size() - 1).occurredOn().plusDays(DAYS_APART)));
            posted.removeIf(line -> suggested.contains(line.id()));
            findReversals(tenantId, open, posted);
            findTransfers(tenantId, userId, open, posted);
        }
        open.stream().collect(Collectors.groupingBy(line -> List.of(line.accountId(), line.inOpeningBalance())))
                .values().forEach(group -> post(tenantId, userId, group));
    }

    /** The same day is taken as the same record. A day or more apart, the person decides. */
    private void matchRecorded(UUID tenantId, List<ExternalLine> open, Set<UUID> alreadySuggested) {
        for (UUID accountId : open.stream().map(ExternalLine::accountId).distinct().toList()) {
            List<ExternalLine> own = open.stream().filter(line -> line.accountId().equals(accountId)).toList();
            List<Recorded> recorded = new ArrayList<>(lines.findUnclaimed(tenantId, accountId,
                    own.get(0).occurredOn().minusDays(DAYS_APART),
                    own.get(own.size() - 1).occurredOn().plusDays(DAYS_APART)));
            recorded.removeIf(record -> alreadySuggested.contains(record.transactionId()));
            for (int apart = 0; apart <= DAYS_APART; apart++) {
                for (ExternalLine line : own) {
                    int days = apart;
                    Optional<Recorded> match = !open.contains(line) ? Optional.empty() : recorded.stream()
                            .filter(record -> record.amount().compareTo(line.amount()) == 0
                                    && daysApart(record.day(), line.occurredOn()) == days)
                            .findFirst();
                    match.ifPresent(record -> {
                        recorded.remove(record);
                        open.remove(line);
                        lines.save(tenantId, days == 0 ? line.settle(Status.MATCHED, record.transactionId())
                                : line.review(ReviewReason.POSSIBLE_DUPLICATE, record.transactionId(), null));
                    });
                }
            }
        }
    }

    /** Money that came back is not income, and money that was taken back is not an expense. */
    private void findReversals(UUID tenantId, List<ExternalLine> open, List<ExternalLine> posted) {
        for (ExternalLine line : List.copyOf(open)) {
            boolean named = line.description() != null && REVERSAL.matcher(line.description()).find();
            Optional<ExternalLine> original = pool(open, posted)
                    .filter(other -> other.accountId().equals(line.accountId())
                            && other.amount().compareTo(line.amount().negate()) == 0
                            && !other.occurredOn().isAfter(line.occurredOn())
                            && daysApart(other.occurredOn(), line.occurredOn()) <= REVERSAL_DAYS
                            && (named || sameReference(line, other)))
                    .max(Comparator.comparing(ExternalLine::occurredOn));
            original.ifPresent(other -> {
                open.remove(line);
                posted.remove(other);
                lines.save(tenantId, line.review(ReviewReason.POSSIBLE_REVERSAL, null, other.id()));
            });
        }
    }

    /**
     * Only two unrecorded lines that carry the same reference are joined without asking. Equal amounts alone can
     * be a coincidence, which would hide real income and a real expense.
     */
    private void findTransfers(UUID tenantId, UUID userId, List<ExternalLine> open, List<ExternalLine> posted) {
        for (ExternalLine line : List.copyOf(open)) {
            if (!open.contains(line)) {
                continue;
            }
            List<ExternalLine> partners = pool(open, posted)
                    .filter(other -> !other.accountId().equals(line.accountId())
                            && other.currency().equals(line.currency())
                            && other.amount().compareTo(line.amount().negate()) == 0
                            && daysApart(other.occurredOn(), line.occurredOn()) <= DAYS_APART)
                    .sorted(Comparator.comparing((ExternalLine other) -> !sameReference(line, other))
                            .thenComparing(other -> daysApart(other.occurredOn(), line.occurredOn()))
                            .thenComparing(ExternalLine::settled))
                    .toList();
            if (partners.isEmpty()) {
                continue;
            }
            ExternalLine partner = partners.get(0);
            boolean clear = !partner.settled() && sameReference(line, partner)
                    && partners.stream().filter(other -> sameReference(line, other)).count() == 1;
            open.remove(line);
            open.remove(partner);
            posted.remove(partner);
            if (clear) {
                move(tenantId, userId, line, partner);
            } else {
                lines.save(tenantId, line.review(ReviewReason.POSSIBLE_TRANSFER, null, partner.id()));
                if (!partner.settled()) {
                    lines.save(tenantId, partner.review(ReviewReason.POSSIBLE_TRANSFER, null, line.id()));
                }
            }
        }
    }

    @Transactional(readOnly = true)
    public List<Review> reviews(FinwatchUserPrincipal principal) {
        return lines.findForReview(principal.tenantId(), principal.userId()).stream()
                .map(line -> new Review(line,
                        line.suggestedLineId() == null ? null
                                : lines.find(principal.tenantId(), principal.userId(), line.suggestedLineId()).orElse(null),
                        recordOf(principal, line)))
                .toList();
    }

    /** Does what the person chose for one line, and then matches again whatever depended on it. */
    public void decide(FinwatchUserPrincipal principal, UUID lineId, Decision decision) {
        UUID tenantId = principal.tenantId();
        UUID userId = principal.userId();
        connections.lockAll(tenantId, userId);
        ExternalLine line = lines.find(tenantId, userId, lineId).filter(found -> found.reviewReason() != null)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "There is nothing to decide about this any more."));
        Optional<ExternalLine> partner = Optional.ofNullable(line.suggestedLineId())
                .flatMap(id -> lines.find(tenantId, userId, id));
        switch (decision) {
            case CONFIRM -> confirm(tenantId, userId, line, partner);
            case SEPARATE -> separate(tenantId, userId, line, partner);
            case IGNORE -> {
                if (line.settled()) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This is already in your records.");
                }
                lines.save(tenantId, line.unsettle(Status.IGNORED));
            }
        }
        lines.clearSuggestionsOf(tenantId, lineId);
        if (decision == Decision.CONFIRM) {
            // The other line is spoken for now, so nothing else can be suggested to belong with it.
            partner.ifPresent(other -> lines.clearSuggestionsOf(tenantId, other.id()));
        }
        connections.find(tenantId, userId, line.connectionId()).ifPresent(connection -> connections.recordEvent(
                connection, "LINE_DECIDED", Map.of("reason", line.reviewReason(), "decision", decision)));
        settle(tenantId, userId);
    }

    private void confirm(UUID tenantId, UUID userId, ExternalLine line, Optional<ExternalLine> partner) {
        switch (line.reviewReason()) {
            case POSSIBLE_DUPLICATE -> {
                boolean free = lines.findUnclaimed(tenantId, line.accountId(), line.occurredOn().minusDays(DAYS_APART),
                                line.occurredOn().plusDays(DAYS_APART)).stream()
                        .anyMatch(record -> record.transactionId().equals(line.suggestedTransactionId()));
                if (!free) {
                    throw changed();
                }
                lines.save(tenantId, line.settle(Status.MATCHED, line.suggestedTransactionId()));
            }
            case POSSIBLE_TRANSFER -> {
                ExternalLine other = partner.orElseThrow(Reconciliation::changed);
                if (other.status() == Status.POSTED) {
                    statements.undo(tenantId, userId, other.transactionId(), other.inOpeningBalance());
                    other = other.unsettle(Status.NEW);
                } else if (other.status() != Status.NEW) {
                    throw changed();
                }
                move(tenantId, userId, line, other);
            }
            case POSSIBLE_REVERSAL -> {
                ExternalLine other = partner.orElseThrow(Reconciliation::changed);
                if (line.inOpeningBalance() != other.inOpeningBalance()) {
                    // Leaving both out would change the balance by the one that was not in it.
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "The first payment was already in your starting balance. Record this one on its own.");
                }
                if (other.status() == Status.POSTED) {
                    statements.undo(tenantId, userId, other.transactionId(), other.inOpeningBalance());
                } else if (other.status() != Status.NEW) {
                    throw changed();
                }
                lines.save(tenantId, other.unsettle(Status.IGNORED));
                lines.save(tenantId, line.unsettle(Status.IGNORED));
            }
            case CHANGED -> {
                undo(tenantId, userId, line);
                post(tenantId, userId, List.of(line.unsettle(Status.NEW)));
            }
            case WITHDRAWN -> {
                undo(tenantId, userId, line);
                lines.save(tenantId, line.unsettle(Status.REMOVED));
            }
        }
    }

    private void separate(UUID tenantId, UUID userId, ExternalLine line, Optional<ExternalLine> partner) {
        if (line.settled()) {
            lines.save(tenantId, line.keep());
            return;
        }
        post(tenantId, userId, List.of(line));
        if (line.reviewReason() == ReviewReason.POSSIBLE_TRANSFER) {
            // Not a move, so the other side is income or an expense of its own too.
            partner.filter(other -> other.status() == Status.NEW && line.id().equals(other.suggestedLineId()))
                    .ifPresent(other -> post(tenantId, userId, List.of(other)));
        }
    }

    private void undo(UUID tenantId, UUID userId, ExternalLine line) {
        if (!transactions.get(tenantId, line.transactionId()).hasReversibleType()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "This is recorded as a transfer. Keep it, and correct it yourself in Transfers.");
        }
        statements.undo(tenantId, userId, line.transactionId(), line.inOpeningBalance());
    }

    private void move(UUID tenantId, UUID userId, ExternalLine one, ExternalLine two) {
        ExternalLine out = one.amount().signum() < 0 ? one : two;
        ExternalLine in = out == one ? two : one;
        UUID id = statements.recordTransfer(new ImportedTransfer(
                new TransferCommand(tenantId, userId, "external-transfer:" + out.id() + ":" + out.revision(),
                        out.accountId(), in.accountId(), in.amount(), in.currency(), null, null, out.occurredOn()),
                out.inOpeningBalance(), in.inOpeningBalance()));
        lines.save(tenantId, out.settle(Status.TRANSFER, id));
        lines.save(tenantId, in.settle(Status.TRANSFER, id));
    }

    /** The lines belong to one account, and all or none were in its opening balance. */
    private void post(UUID tenantId, UUID userId, List<ExternalLine> group) {
        ExternalLine first = group.get(0);
        statements.record(new ImportCommand(tenantId, userId, first.accountId(), first.currency(),
                first.inOpeningBalance(), group.stream().map(line -> new ImportLine(
                        new Line(line.amount().signum() > 0 ? TransactionType.INCOME : TransactionType.EXPENSE,
                                line.amount().abs().stripTrailingZeros(), line.occurredOn(), source(line)),
                        null, line.description())).toList()));
        group.forEach(line -> lines.save(tenantId, line.settle(Status.POSTED,
                statements.findImported(tenantId, line.accountId(), source(line)).orElseThrow())));
    }

    /** Compares the two balances. It never changes either. */
    static Comparison compare(LinkedAccount account, Position position) {
        if (position == null) {
            return null;
        }
        // Money in savings goals has left the FINWATCH account, but not the institution.
        BigDecimal own = position.balance().add(position.setAside());
        if (account.reportedBalance() == null || account.balanceAsOf() == null
                || account.balanceAsOf().isBefore(Instant.now().minus(BALANCE_TOO_OLD))) {
            return new Comparison(position.balance(), position.setAside(), null, Agreement.UNKNOWN, position.reviews());
        }
        BigDecimal difference = account.reportedBalance().subtract(own);
        Predicate<BigDecimal> explains = amount -> amount.signum() != 0 && difference.compareTo(amount) == 0;
        Agreement agreement = difference.signum() == 0 ? Agreement.AGREES
                : explains.test(position.unrecorded()) || explains.test(position.unrecorded().add(position.pending()))
                        ? Agreement.WAITING : Agreement.DIFFERENT;
        return new Comparison(position.balance(), position.setAside(), difference, agreement, position.reviews());
    }

    private TransactionView recordOf(FinwatchUserPrincipal principal, ExternalLine line) {
        UUID id = line.settled() ? line.transactionId() : line.suggestedTransactionId();
        try {
            return id == null ? null : transactions.get(principal.tenantId(), id);
        } catch (TransactionException exception) {
            return null;
        }
    }

    private static Stream<ExternalLine> pool(List<ExternalLine> open, List<ExternalLine> posted) {
        return Stream.concat(open.stream(), posted.stream());
    }

    private static Set<UUID> ids(List<ExternalLine> from, Function<ExternalLine, UUID> id) {
        return from.stream().map(id).filter(Objects::nonNull).collect(Collectors.toCollection(HashSet::new));
    }

    private static boolean sameReference(ExternalLine one, ExternalLine two) {
        return one.reference() != null && one.reference().equalsIgnoreCase(two.reference());
    }

    private static long daysApart(LocalDate one, LocalDate two) {
        return Math.abs(ChronoUnit.DAYS.between(one, two));
    }

    private static String source(ExternalLine line) {
        return "external|" + line.id() + "|" + line.revision();
    }

    private static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Your records have changed since. Look again.");
    }

    public enum Decision {
        /** What FINWATCH suggested is right. */
        CONFIRM,
        /** It is something of its own, or the record stays as it is. */
        SEPARATE,
        /** It should not count. */
        IGNORE
    }

    public enum Agreement {
        AGREES,
        /** The difference is exactly the lines that wait. */
        WAITING,
        /** Unexplained. Shown, and never corrected silently. */
        DIFFERENT,
        /** The institution gave no balance, or an old one. */
        UNKNOWN
    }

    /**
     * @param setAside money in savings goals, which the institution still counts
     * @param difference the institution's balance less FINWATCH's with savings, or null
     */
    public record Comparison(
            BigDecimal finwatchBalance, BigDecimal setAside, BigDecimal difference, Agreement agreement, int reviews) {
    }

    /**
     * @param otherLine the line it may belong with, or null
     * @param record the record it is or may be, or null
     */
    public record Review(ExternalLine line, ExternalLine otherLine, TransactionView record) {
    }
}
