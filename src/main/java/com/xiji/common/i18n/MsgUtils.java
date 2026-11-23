package com.xiji.common.i18n;

import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * 国际化文案工具：按当前请求语言（Accept-Language）取译文
 * LocaleFilter已将请求语言写入LocaleContextHolder，全链路（Controller/Service/Filter/切面）统一走此处取文案
 * Spring环境使用容器注入的MessageSource；无容器环境（单元测试）懒加载等价配置兜底
 * 注意：ResourceBundleMessageSource必须关闭fallbackToSystemLocale（见I18nConfig注释）
 * @author liberty
 */
@Component
public class MsgUtils {

    private static volatile MessageSource messageSource;

    public MsgUtils(MessageSource messageSource) {
        MsgUtils.messageSource = messageSource;
    }

    /**
     * 按当前Locale解析文案，支持 {0}/{1} 占位参数
     * 缺key时返回code本身（useCodeAsDefaultMessage兜底）
     */
    public static String get(String code, Object... args) {
        MessageSource source = messageSource;
        if (source == null) {
            synchronized (MsgUtils.class) {
                source = messageSource;
                if (source == null) {
                    ResourceBundleMessageSource fallback = new ResourceBundleMessageSource();
                    fallback.setBasename("messages");
                    fallback.setDefaultEncoding("UTF-8");
                    fallback.setUseCodeAsDefaultMessage(true);
                    fallback.setFallbackToSystemLocale(false);
                    messageSource = fallback;
                    source = fallback;
                }
            }
        }
        return source.getMessage(code, args, LocaleContextHolder.getLocale());
    }
}
