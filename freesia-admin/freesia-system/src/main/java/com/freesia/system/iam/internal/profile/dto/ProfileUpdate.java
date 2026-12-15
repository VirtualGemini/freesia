package com.freesia.system.iam.internal.profile.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Self-service contact limits are narrower than the existing account management contract. */
public final class ProfileUpdate extends ProfilePatch {
    @Override
    @Size(max = 50, message = "{iam.validation.profile-name-length}")
    public String getNickname() { return super.getNickname(); }

    @Override
    @Email(message = "{iam.validation.profile-email-format}")
    @Size(max = 100, message = "{iam.validation.profile-email-length}")
    public String getEmail() { return super.getEmail(); }

    @Override
    @Pattern(regexp = "^1[3-9]\\d{9}$", message = "{iam.validation.profile-phone-format}")
    public String getPhone() { return super.getPhone(); }
}
