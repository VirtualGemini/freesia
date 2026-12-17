package com.freesia.system.iam.internal.profile.controller;

import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.iam.internal.profile.dto.PersonalProfile;
import com.freesia.system.iam.internal.profile.dto.ProfileUpdate;
import com.freesia.system.iam.internal.profile.dto.TimeZoneUpdate;
import com.freesia.system.iam.internal.profile.query.ProfileQueries;
import com.freesia.system.iam.internal.profile.service.ChangeTimeZone;
import com.freesia.system.iam.internal.profile.service.SaveProfile;
import com.freesia.system.iam.internal.session.service.Sessions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "iam.message.openapi.profile.tag")
class ProfileController {
    private final Sessions sessions;
    private final ProfileQueries profiles;
    private final SaveProfile save;
    private final ChangeTimeZone timeZone;

    ProfileController(Sessions sessions, ProfileQueries profiles, SaveProfile save, ChangeTimeZone timeZone) {
        this.sessions = sessions;
        this.profiles = profiles;
        this.save = save;
        this.timeZone = timeZone;
    }

    @RequireAuthenticated
    @Operation(summary = "iam.message.openapi.profile.detail")
    @GetMapping("/api/account/detail")
    ResponseEntity<R<PersonalProfile>> detail(@RequestHeader("Authorization") String token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(R.ok(profiles.detail(sessions.authenticate(token))));
    }

    @RequireAuthenticated
    @Operation(summary = "iam.message.openapi.profile.save")
    @PutMapping("/api/account/profile")
    R<Boolean> save(@RequestHeader("Authorization") String token, @Valid @RequestBody ProfileUpdate input) {
        return R.ok(save.save(token, input));
    }

    @RequireAuthenticated
    @Operation(summary = "iam.message.openapi.profile.time-zone")
    @PutMapping("/api/account/time-zone")
    R<Boolean> timeZone(@RequestHeader("Authorization") String token, @RequestBody TimeZoneUpdate input) {
        return R.ok(timeZone.change(token, input));
    }
}
