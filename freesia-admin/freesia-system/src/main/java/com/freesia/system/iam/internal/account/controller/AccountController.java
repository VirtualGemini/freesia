package com.freesia.system.iam.internal.account.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.iam.internal.profile.dto.AccountInfo;
import com.freesia.system.iam.internal.account.service.ChangeAccountLanguage;
import com.freesia.system.iam.internal.profile.query.CurrentAccountQueries;
import com.freesia.system.iam.internal.session.service.Sessions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "iam.message.openapi.account.tag")
class AccountController {
    private final CurrentAccountQueries accounts;
    private final Sessions sessions;
    private final ChangeAccountLanguage language;

    AccountController(CurrentAccountQueries accounts, Sessions sessions, ChangeAccountLanguage language) {
        this.accounts = accounts;
        this.sessions = sessions;
        this.language = language;
    }

    @RequireAuthenticated
    @Operation(summary = "iam.message.openapi.account.current")
    @GetMapping("/api/account/info")
    R<AccountInfo> current(@RequestHeader("Authorization") String token) {
        return R.ok(accounts.current(sessions.authenticate(token)));
    }

    record LanguageChange(String language) {}

    @RequireAuthenticated
    @Operation(summary = "iam.message.openapi.account.language")
    @PutMapping("/api/account/language")
    R<Boolean> language(@RequestHeader("Authorization") String token, @RequestBody LanguageChange input) {
        return R.ok(language.change(sessions.authenticate(token), input.language()));
    }
}
