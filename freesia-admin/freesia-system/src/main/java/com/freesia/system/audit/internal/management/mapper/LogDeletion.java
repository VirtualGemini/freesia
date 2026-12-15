package com.freesia.system.audit.internal.management.mapper;

import com.freesia.system.audit.internal.management.dto.LogKind;
import org.apache.ibatis.annotations.DeleteProvider;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.UUID;

@Mapper
public interface LogDeletion {
    @DeleteProvider(type = Sql.class, method = "selected")
    int selected(@Param("kind") LogKind kind, @Param("ids") List<UUID> ids);

    @DeleteProvider(type = Sql.class, method = "all")
    long all(@Param("kind") LogKind kind);

    final class Sql {
        // The enum supplies a fixed table identifier. An empty selection can never become a clear.
        public static String selected(@Param("kind") LogKind kind) {
            return "<script>DELETE FROM " + kind.table + " WHERE id IN "
                    + "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>";
        }

        public static String all(@Param("kind") LogKind kind) {
            return "DELETE FROM " + kind.table;
        }
    }
}
