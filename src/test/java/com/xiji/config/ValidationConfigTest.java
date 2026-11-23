package com.xiji.config;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * ValidationConfig单元测试：校验消息按LocaleContextHolder语言插值（不依赖Spring容器）
 */
class ValidationConfigTest {

    private static Validator validator;

    static class SampleRequest {
        @NotBlank(message = "{validation.phone.required}")
        public String field;

        SampleRequest(String field) {
            this.field = field;
        }
    }

    @BeforeAll
    static void setUp() {
        LocalValidatorFactoryBean factory = new ValidationConfig().defaultValidator();
        factory.afterPropertiesSet();
        validator = factory.getValidator();
    }

    @AfterEach
    void cleanUp() {
        LocaleContextHolder.resetLocaleContext();
    }

    private String firstMessage(SampleRequest request) {
        Set<ConstraintViolation<SampleRequest>> violations = validator.validate(request);
        assertEquals(1, violations.size());
        return violations.iterator().next().getMessage();
    }

    @Test
    void interpolateInEnglish() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        assertEquals("Phone number is required", firstMessage(new SampleRequest(" ")));
    }

    @Test
    void interpolateInSimplifiedChinese() {
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertEquals("手机号不能为空", firstMessage(new SampleRequest(" ")));
    }

    @Test
    void interpolateInTraditionalChinese() {
        LocaleContextHolder.setLocale(Locale.TRADITIONAL_CHINESE);
        assertEquals("手機號不能為空", firstMessage(new SampleRequest(" ")));
    }
}
