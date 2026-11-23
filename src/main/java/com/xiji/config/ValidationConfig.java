package com.xiji.config;

import jakarta.validation.MessageInterpolator;
import org.hibernate.validator.messageinterpolation.ResourceBundleMessageInterpolator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.util.Locale;

/**
 * Bean Validation国际化配置：
 * 校验注解message用{key}占位，从ValidationMessages资源包按请求语言（LocaleContextHolder）插值
 * @author liberty
 */
@Configuration
public class ValidationConfig {

    @Bean
    public LocalValidatorFactoryBean defaultValidator() {
        LocalValidatorFactoryBean factory = new LocalValidatorFactoryBean();
        MessageInterpolator defaultInterpolator = new ResourceBundleMessageInterpolator();
        MessageInterpolator localeAwareInterpolator = new MessageInterpolator() {
            @Override
            public String interpolate(String messageTemplate, Context context) {
                // 覆盖默认行为：不按系统locale插值，改按当前请求locale
                return defaultInterpolator.interpolate(messageTemplate, context, LocaleContextHolder.getLocale());
            }

            @Override
            public String interpolate(String messageTemplate, Context context, Locale locale) {
                return defaultInterpolator.interpolate(messageTemplate, context, locale);
            }
        };
        factory.setMessageInterpolator(localeAwareInterpolator);
        return factory;
    }
}
