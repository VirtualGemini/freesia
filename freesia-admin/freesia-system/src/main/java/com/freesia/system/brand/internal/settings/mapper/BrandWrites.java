package com.freesia.system.brand.internal.settings.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface BrandWrites {
    @Update("""
            UPDATE freesia.sys_brand SET settings=CAST(#{settings} AS jsonb),revision=revision+1,updated_at=now()
            WHERE scope_key='global' AND revision=#{revision}
            """)
    int save(int revision, String settings);
}
