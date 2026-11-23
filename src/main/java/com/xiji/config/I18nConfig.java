package com.xiji.config;

import com.xiji.common.i18n.LocaleUtils;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.util.Locale;

/**
 * 国际化配置：messages资源包（UTF-8）与请求语言解析
 * 默认包（messages.properties）为简体中文，按语言回退 messages_zh_TW / messages_en
 * @author liberty
 */
@Configuration
public class I18nConfig {

    private static final Logger log = LoggerFactory.getLogger(I18nConfig.class);

    @PostConstruct
    void logInit() {
        log.info("I18n initialized: localeResolver registered, defaultLocale={}", LocaleUtils.DEFAULT_LOCALE);
    }

    @Bean
    public MessageSource messageSource() {
        ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("messages");
        messageSource.setDefaultEncoding("UTF-8");
        // 缺key时返回code本身，避免运行时NoSuchMessageException
        messageSource.setUseCodeAsDefaultMessage(true);
        // 关闭系统语言回退：部分JDK版本（如服务器21.0.2）在fallbackToSystemLocale开启时
        // 会提前回落到系统语言包（en）而非基础包，导致无头请求zh_CN解析出英文。
        // 关闭后严格按 zh_CN -> zh -> 基础包(简中) 链条解析，回退行为由LocaleUtils显式控制
        messageSource.setFallbackToSystemLocale(false);
        return messageSource;
    }

    /**
     * MVC层语言解析器：DispatcherServlet每次请求会用LocaleResolver重写LocaleContextHolder，
     * 必须替换Boot默认的AcceptHeaderLocaleResolver——其无语言头时回落JVM系统语言（可能为en），
     * 导致老客户端（不带Accept-Language）收到英文。此处显式归一化，缺头固定简中。
     */
    @Bean
    public LocaleResolver localeResolver() {
        return new AcceptHeaderLocaleResolver() {
            @Override
            public Locale resolveLocale(HttpServletRequest request) {
                return LocaleUtils.resolveLocale(request.getHeader("Accept-Language"));
            }

            @Override
            public void setLocale(HttpServletRequest request, HttpServletResponse response, Locale locale) {
                // 语言由每请求Accept-Language决定，不支持服务端改写
            }
        };
    }
}
