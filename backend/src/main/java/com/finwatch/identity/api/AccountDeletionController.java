package com.finwatch.identity.api;

import com.finwatch.identity.application.AccountDeletionService;
import com.finwatch.identity.application.AccountDeletionService.Reason;
import com.finwatch.identity.application.FinwatchUserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AccountDeletionController {
    private final AccountDeletionService deletion;

    AccountDeletionController(AccountDeletionService deletion) {
        this.deletion = deletion;
    }

    /** The survey answers are optional and are stored without anything that identifies the person. */
    @PostMapping("/api/v1/auth/account-deletion")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(
            @AuthenticationPrincipal FinwatchUserPrincipal principal,
            @Valid @RequestBody DeletionRequest request,
            HttpServletRequest servletRequest) {
        deletion.delete(principal, request.password(), request.reason(), request.comment());
        HttpSession session = servletRequest.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
    }

    record DeletionRequest(
            @NotBlank @Size(max = 1024) String password,
            Reason reason,
            @Size(max = 500) String comment) {
    }
}
