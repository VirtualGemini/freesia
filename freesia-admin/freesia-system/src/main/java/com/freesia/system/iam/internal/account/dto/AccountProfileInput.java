package com.freesia.system.iam.internal.account.dto;

import com.freesia.system.iam.internal.profile.dto.ProfilePatch;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class AccountProfileInput extends ProfilePatch {
    @Pattern(regexp = "[\\p{L}\\p{N}_.@-]{3,50}")
    private String username;
    @Size(max = 500)
    private String remark;
    private boolean usernameSupplied;
    private boolean remarkSupplied;

    public String getUsername() { return username; }
    public void setUsername(String value) { usernameSupplied = true; username = value; }
    public String getRemark() { return remark; }
    public void setRemark(String value) { remarkSupplied = true; remark = value; }
    public boolean hasUsername() { return usernameSupplied; }
    public boolean hasRemark() { return remarkSupplied; }

    @Override @Size(max = 100)
    public String getNickname() { return super.getNickname(); }
    @Override @Size(max = 254)
    public String getEmail() { return super.getEmail(); }
    @Override @Size(max = 32)
    public String getPhone() { return super.getPhone(); }
}
