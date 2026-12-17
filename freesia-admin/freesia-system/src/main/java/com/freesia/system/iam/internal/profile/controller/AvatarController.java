package com.freesia.system.iam.internal.profile.controller;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.common.result.R;
import com.freesia.framework.security.RequireAuthenticated;
import com.freesia.system.iam.internal.profile.service.PersonalAvatars;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.UUID;

@RestController
@Tag(name = "iam.message.openapi.avatar.tag")
@RequireAuthenticated
@RequestMapping("/api/account")
class AvatarController {
    private final PersonalAvatars avatars;
    AvatarController(PersonalAvatars avatars) { this.avatars = avatars; }

    @Operation(summary = "iam.message.openapi.avatar.available")
    @GetMapping("/avatar/available") R<Boolean> available() { return R.ok(avatars.available()); }

    @Operation(summary = "iam.message.openapi.avatar.upload")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content =
            @Content(mediaType = "application/octet-stream", schema = @Schema(type = "string", format = "binary")))
    @PostMapping(path = "/avatar", consumes = "application/octet-stream")
    R<String> upload(@RequestHeader("Authorization") String token, HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null) throw new ApiException(CommonErrorCode.BAD_REQUEST);
        return R.ok(avatars.upload(token, request.getInputStream(), request.getContentLengthLong()));
    }

    @Operation(summary = "iam.message.openapi.avatar.replace")
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true, content =
            @Content(mediaType = "application/octet-stream", schema = @Schema(type = "string", format = "binary")))
    @PostMapping(path = "/{account}/avatar", consumes = "application/octet-stream")
    R<String> replace(@RequestHeader("Authorization") String token, @PathVariable UUID account,
                      HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null) throw new ApiException(CommonErrorCode.BAD_REQUEST);
        return R.ok(avatars.replace(token, account, request.getInputStream(), request.getContentLengthLong(),
                org.slf4j.MDC.get("traceId")));
    }

    @Operation(summary = "iam.message.openapi.avatar.read")
    @ApiResponse(responseCode = "200", content =
            @Content(mediaType = "image/png", schema = @Schema(type = "string", format = "binary")))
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
