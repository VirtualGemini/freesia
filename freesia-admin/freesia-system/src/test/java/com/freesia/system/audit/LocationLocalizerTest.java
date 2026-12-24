package com.freesia.system.audit;

import com.freesia.system.audit.internal.location.service.LocationLocalizer;
import com.freesia.system.audit.internal.location.service.LocationLocalizer.Names;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class LocationLocalizerTest {
    @AfterEach
    void resetLocale() { LocaleContextHolder.resetLocaleContext(); }

    @Test
    void respectsRegionBoundariesAndFallsBackWithoutMixingLanguages() throws IOException {
        var locations = new LocationLocalizer(JsonMapper.builder().build());
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertThat(locations.localize("CN", new Names("中国", "广东省", "广州市")))
                .isEqualTo(new Names("China", "Guangdong", "Guangzhou"));
        assertThat(locations.localize("CN", new Names("中国", "北京", "北京市")))
                .isEqualTo(new Names("China", null, "Beijing"));
        assertThat(locations.localize("CN", new Names("中国", "未收录", "广州市")))
                .isEqualTo(new Names("China", null, null));
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertThat(locations.localize("jp", new Names("Japan", "Tokyo", "Tokyo")))
                .isEqualTo(new Names("日本", null, "东京"));
        assertThat(locations.localize("US", new Names("United States", "California", "No such place")))
                .isEqualTo(new Names("美国", "加利福尼亚州", null));
        assertThat(locations.localize("0", new Names("Reserved", "0", "unknown")))
                .isEqualTo(new Names(null, null, null));
        assertThat(locations.localize(null, new Names(null, null, null))).isEqualTo(new Names(null, null, null));
    }
}
