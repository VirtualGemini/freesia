package com.freesia.system.iam.internal.profile.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Selected profile fields and limits ported from Velox AccountProfileUpdateCommand.
 * Omission preserves the field; null or blank text clears it.
 */
public class ProfileUpdate {
    private final Set<String> supplied = new HashSet<>();
    @Size(max = 50, message = "{iam.validation.profile-name-length}")
    private String realName;
    @Size(max = 50, message = "{iam.validation.profile-name-length}")
    private String nickname;
    @Email(message = "{iam.validation.profile-email-format}")
    @Size(max = 100, message = "{iam.validation.profile-email-length}")
    private String email;
    @Pattern(regexp = "^1[3-9]\\d{9}$", message = "{iam.validation.profile-phone-format}")
    private String phone;
    @Min(value = 0, message = "{iam.validation.profile-gender}")
    @Max(value = 3, message = "{iam.validation.profile-gender}")
    private Integer gender;
    @Size(max = 255, message = "{iam.validation.profile-text-length}")
    private String address;
    @Size(max = 1000, message = "{iam.validation.profile-introduction-length}")
    private String introduction;
    @Size(max = 255, message = "{iam.validation.profile-text-length}")
    private String signature;
    @Size(max = 50, message = "{iam.validation.profile-name-length}")
    private String position;
    @Size(max = 100, message = "{iam.validation.profile-company-length}")
    private String company;
    @Size(max = 10, message = "{iam.validation.profile-tags-count}")
    private List<@Size(max = 16, message = "{iam.validation.profile-tag-length}") String> tags = List.of();

    public boolean has(String field) { return supplied.contains(field); }

    public String getRealName() { return realName; }
    public void setRealName(String value) { supplied.add("realName"); realName = nullable(value); }
    public String getNickname() { return nickname; }
    public void setNickname(String value) { supplied.add("nickname"); nickname = nullable(value); }
    public String getEmail() { return email; }
    public void setEmail(String value) { supplied.add("email"); email = nullable(value); }
    public String getPhone() { return phone; }
    public void setPhone(String value) { supplied.add("phone"); phone = nullable(value); }
    public Integer getGender() { return gender; }
    public void setGender(Integer value) { supplied.add("gender"); gender = value; }
    public String getAddress() { return address; }
    public void setAddress(String value) { supplied.add("address"); address = nullable(value); }
    public String getIntroduction() { return introduction; }
    public void setIntroduction(String value) { supplied.add("introduction"); introduction = nullable(value); }
    public String getSignature() { return signature; }
    public void setSignature(String value) { supplied.add("signature"); signature = nullable(value); }
    public String getPosition() { return position; }
    public void setPosition(String value) { supplied.add("position"); position = nullable(value); }
    public String getCompany() { return company; }
    public void setCompany(String value) { supplied.add("company"); company = nullable(value); }
    public List<String> getTags() { return tags; }
    public void setTags(List<String> value) {
        supplied.add("tags");
        tags = value == null ? List.of() : value;
    }

    @JsonAnySetter
    public void rejectUnknown(String name, Object value) {
        throw new IllegalArgumentException("Unsupported personal profile field");
    }

    private static String nullable(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
