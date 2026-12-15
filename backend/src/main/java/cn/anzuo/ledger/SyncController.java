package cn.anzuo.ledger;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
final class SyncController {
    static final int PAGE_SIZE = 100;
    private final ExpenseRepository repository;

    SyncController(ExpenseRepository repository) {
        this.repository = repository;
    }

    @PostMapping("/api/v1/sync")
    SyncPage sync(@Valid @RequestBody SyncRequest request) {
        return repository.sync(request);
    }

    @PostMapping("/api/v2/sync")
    ChangePage syncChanges(@Valid @RequestBody ChangeRequest request) {
        return repository.syncChanges(request);
    }

    record SyncRequest(@NotNull @Min(0) Long after,
                       @NotNull @Size(max = PAGE_SIZE) List<@NotNull @Valid Expense> expenses) {}

    record Expense(@NotNull UUID id,
                   @NotNull @Min(1) @Max(9999999999L) Long amountCents,
                   @NotBlank @Size(max = 120) String merchant,
                   @NotNull Source source,
                   @NotNull @Min(1) @Max(253402300799999L) Long occurredAt) {}

    enum Source { WECHAT, ALIPAY, MANUAL }

    record SyncPage(long nextCursor, boolean hasMore, List<Expense> expenses) {}

    record ChangeRequest(@NotNull @Min(0) Long after,
                         @NotNull @Size(max = PAGE_SIZE) List<@NotNull @Valid Change> changes) {}

    enum Operation { CREATE, EDIT, DELETE }

    record Change(@NotNull UUID changeId,
                  @NotNull UUID id,
                  @NotNull Operation operation,
                  @JsonProperty(required = true) @Valid ExpenseDetails expense) {
        @AssertTrue
        public boolean isExpenseValidForOperation() {
            return (operation == Operation.DELETE) == (expense == null);
        }
    }

    record ExpenseDetails(@NotNull @Min(1) @Max(9999999999L) Long amountCents,
                          @NotNull @Size(max = 120) String merchant,
                          @NotNull @Size(max = 120) String note,
                          @NotNull Source source,
                          @NotNull @Min(1) @Max(253402300799999L) Long occurredAt) {}

    record ExpenseRecord(UUID id, long sequence, ExpenseDetails expense) {}

    record ChangePage(long nextCursor, boolean hasMore, List<ExpenseRecord> records,
                      List<ExpenseRecord> acknowledged) {}
}
