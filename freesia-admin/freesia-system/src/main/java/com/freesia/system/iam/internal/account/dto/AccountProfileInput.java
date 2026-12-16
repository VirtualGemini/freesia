package com.freesia.system.iam.internal.account.dto;

import com.freesia.system.iam.internal.profile.dto.ProfilePatch;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class AccountProfileInput extends ProfilePatch {
    @Pattern(regexp = "[\\p{L}\\p{N}_.@-]{3,50}", message = "{iam.validation.username-format}")
    private String username;
    @Size(max = 500, message = "{iam.validation.remark-length}")
    private String remark;
    private boolean usernameSupplied;
    private boolean remarkSupplied;

    public String getUsername() { return username; }
    public void setUsername(String value) { usernameSupplied = true; username = value; }
    public String getRemark() { return remark; }
    public void setRemark(String value) { remarkSupplied = true; remark = value; }
    public boolean hasUsername() { return usernameSupplied; }
    public boolean hasRemark() { return remarkSupplied; }

    @Override @Size(max = 100, message = "{iam.validation.profile-name-length}")
    public String getNickname() { return super.getNickname(); }
    @Override @Size(max = 254, message = "{iam.validation.profile-email-length}")
    public String getEmail() { return super.getEmail(); }
    @Override @Size(max = 32, message = "{iam.validation.profile-text-length}")
    public String getPhone() { return super.getPhone(); }
}
