package com.xiji.common.i18n;

import java.util.Locale;

/**
 * Accept-Language归一化工具：LocaleFilter与I18nLocaleResolver共用，避免归一化规则漂移
 * @author liberty
 */
public final class LocaleUtils {

    /** 简体中文为默认语言（无语言头/未知语言/缺译文时回退） */
    public static final Locale DEFAULT_LOCALE = Locale.SIMPLIFIED_CHINESE;

    private LocaleUtils() {
    }

    /**
     * Accept-Language归一化（取首选语言）：
     * zh-TW/zh-HK/zh-Hant* -> 繁中(zh_TW)；zh/zh-CN/zh-Hans* -> 简中；en* -> 英文；其他/缺失 -> 简中
     * 注意：缺失/未知必须显式返回简中而非依赖JVM默认locale（服务器默认语言可能是en）
     */
    public static Locale resolveLocale(String acceptLanguage) {
        if (acceptLanguage == null || acceptLanguage.isEmpty()) {
            return DEFAULT_LOCALE;
        }
        // 首个语言标签即客户端首选语言（含q权重的列表已按权重降序排列）
        String value = acceptLanguage.split(",")[0].trim().toLowerCase(Locale.ROOT);
        if (value.startsWith("zh")) {
            if (value.contains("hant") || value.contains("tw") || value.contains("hk") || value.contains("mo")) {
                return Locale.TRADITIONAL_CHINESE;
            }
            return Locale.SIMPLIFIED_CHINESE;
        }
        if (value.startsWith("en")) {
            return Locale.ENGLISH;
        }
        return DEFAULT_LOCALE;
    }
}
