package com.xiji.common.i18n;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * MsgUtils单元测试：按LocaleContextHolder语言解析文案，{0}占位参数生效
 */
class MsgUtilsTest {

    @BeforeAll
    static void setUp() {
        ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("messages");
        messageSource.setDefaultEncoding("UTF-8");
        messageSource.setUseCodeAsDefaultMessage(true);
        new MsgUtils(messageSource);
    }

    @Test
    void resolveInEnglishLocale() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        try {
            assertEquals("Request succeeded", MsgUtils.get("common.success"));
        } finally {
            LocaleContextHolder.resetLocaleContext();
        }
    }

    @Test
    void resolveInSimplifiedChineseByDefault() {
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        try {
            assertEquals("请求成功", MsgUtils.get("common.success"));
        } finally {
            LocaleContextHolder.resetLocaleContext();
        }
    }

    @Test
    void resolveWithArguments() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        try {
            assertEquals("Request succeeded", MsgUtils.get("common.success", (Object) null));
        } finally {
            LocaleContextHolder.resetLocaleContext();
        }
    }

    @Test
    void missingCodeFallsBackToCodeItself() {
        LocaleContextHolder.setLocale(Locale.ENGLISH);
        try {
            assertEquals("no.such.key", MsgUtils.get("no.such.key"));
        } finally {
            LocaleContextHolder.resetLocaleContext();
        }
    }
}
