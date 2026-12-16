package com.freesia.system.iam.internal.profile.controller;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.iam.internal.profile.service.PersonalAvatars;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.UUID;

@RestController
@RequireAuthenticated
@RequestMapping("/api/account")
class AvatarController {
    private final PersonalAvatars avatars;
    AvatarController(PersonalAvatars avatars) { this.avatars = avatars; }

    @GetMapping("/avatar/available") R<Boolean> available() { return R.ok(avatars.available()); }

    @PostMapping(path = "/avatar", consumes = "application/octet-stream")
    R<String> upload(@RequestHeader("Authorization") String token, HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null) throw new ApiException(CommonErrorCode.BAD_REQUEST);
        return R.ok(avatars.upload(token, request.getInputStream(), request.getContentLengthLong()));
    }

    @PostMapping(path = "/{account}/avatar", consumes = "application/octet-stream")
    R<String> replace(@RequestHeader("Authorization") String token, @PathVariable UUID account,
                      HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null) throw new ApiException(CommonErrorCode.BAD_REQUEST);
        return R.ok(avatars.replace(token, account, request.getInputStream(), request.getContentLengthLong(),
                org.slf4j.MDC.get("traceId")));
    }

    @GetMapping("/avatar/{account}/{file}")
    void read(@RequestHeader("Authorization") String token, @PathVariable UUID account, @PathVariable UUID file,
              HttpServletResponse response) throws IOException {
        try (var content = avatars.read(token, account, file)) {
            response.setHeader("Cache-Control", "private, no-store");
            response.setContentType("image/png");
            content.transferTo(response.getOutputStream());
        }
    }
}
