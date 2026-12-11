package com.freesia.system.iam.internal.profile.dto;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Account-center response; contact details never establish a security identity. */
public record PersonalProfile(UUID accountId, String userName, String email, String phone, String avatar,
                              String language, String timeZone, List<String> roles, Set<String> buttons,
                              UUID organizationId, String organizationName, String nickname, String realName,
                              Integer gender, String address, String introduction, String signature,
                              String position, String company, List<String> tags, String securityEmail) {}
