package com.freesia.system.iam.internal.authorization.entity;

import com.freesia.system.audit.api.Creator;

import java.util.UUID;

/** Shared by the four IAM entities inserted via MyBatis-Flex rather than explicit INSERTs. */
public abstract class CreatedRow {
    private UUID creatorId;
    private String creatorName;

    public void createdBy(Creator creator) {
        creatorId = creator.id();
        creatorName = creator.name();
    }

    public UUID getCreatorId() { return creatorId; }
    public void setCreatorId(UUID creatorId) { this.creatorId = creatorId; }
    public String getCreatorName() { return creatorName; }
    public void setCreatorName(String creatorName) { this.creatorName = creatorName; }
}
