package com.finwatch.identity.api;

import com.finwatch.identity.application.FinwatchUserPrincipal;
import com.finwatch.identity.application.SignInHistory;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
class SignInHistoryController {
    private final SignInHistory history;

    SignInHistoryController(SignInHistory history) {
        this.history = history;
    }

    @GetMapping("/api/v1/auth/sign-ins")
    List<SignInHistory.Entry> list(@AuthenticationPrincipal FinwatchUserPrincipal principal) {
        return history.list(principal.userId());
    }
}
