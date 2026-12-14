package com.freesia.framework.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.MessageSource;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = NonWebInternationalizationTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.messages.basename=i18n/sample/messages")
class NonWebInternationalizationTest {
    @Autowired MessageSource messages;
    @Autowired RuntimeLogMessages logs;

    @ParameterizedTest
    @ValueSource(strings = {"zh", "zh-CN", "zh-Hans-SG", "zh-TW", "zh-Hant-HK", "zh-MO"})
    void chineseDisplayLanguagesAlwaysUseTheSimplifiedTranslation(String language) {
        var local = new RuntimeLogMessages(messages, Locale.forLanguageTag(language));
        assertThat(local.resolve("common.message.log.failed", "GET", "/sample")).isEqualTo("GET /sample 请求失败");
    }

    @ParameterizedTest
    @ValueSource(strings = {"en-US", "fr-FR", "ja-JP", "de-CN", "und"})
    void otherOrUnspecifiedDisplayLanguagesUseEnglish(String language) {
        var local = new RuntimeLogMessages(messages, Locale.forLanguageTag(language));
        assertThat(local.resolve("common.message.log.failed", "GET", "/sample")).isEqualTo("GET /sample failed");
    }

    @Test
    void backgroundDiagnosticsUseTheHostLanguageAndMissingTextDoesNotInterruptWork() {
        var result = CompletableFuture.supplyAsync(() -> logs.resolve("common.message.log.failed", "GET", "/sample"));
        assertThat(result.join()).isEqualTo(Locale.getDefault(Locale.Category.DISPLAY).getLanguage().equals("zh")
                ? "GET /sample 请求失败" : "GET /sample failed");
        assertThat(logs.resolve("sample.message.log.missing", "id=7")).contains("sample.message.log.missing", "id=7");
    }

    @Test
    void backgroundWorkUsesTheExplicitLocaleWithoutAnyHttpRequest() {
        var english = CompletableFuture.supplyAsync(
                () -> messages.getMessage("common.error.forbidden", null, Locale.ENGLISH));
        var chinese = CompletableFuture.supplyAsync(
                () -> messages.getMessage("common.error.forbidden", null, Locale.CHINESE));

        assertThat(english.join()).isEqualTo("Insufficient permissions. Please contact your administrator.");
        assertThat(chinese.join()).isEqualTo("权限不足，请联系管理员。");
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApplication {}
}
