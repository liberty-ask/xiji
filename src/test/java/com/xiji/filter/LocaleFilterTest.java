package com.xiji.filter;

import com.xiji.common.i18n.LocaleUtils;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/**
 * LocaleFilter单元测试：Accept-Language归一化与LocaleContextHolder写入/清理
 */
class LocaleFilterTest {

    private final LocaleFilter filter = new LocaleFilter();

    /** 在chain内部捕获LocaleContextHolder，验证请求期间语言已写入 */
    private Locale doFilterCapturingChainLocale(String acceptLanguage) throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        if (acceptLanguage != null) {
            request.addHeader("Accept-Language", acceptLanguage);
        }
        Locale[] captured = new Locale[1];
        filter.doFilter(request, response, (req, res) -> captured[0] = LocaleContextHolder.getLocale());
        return captured[0];
    }

    @Test
    void resolveLocale_normalization() {
        assertEquals(Locale.SIMPLIFIED_CHINESE, LocaleUtils.resolveLocale(null));
        assertEquals(Locale.SIMPLIFIED_CHINESE, LocaleUtils.resolveLocale(""));
        assertEquals(Locale.SIMPLIFIED_CHINESE, LocaleUtils.resolveLocale("zh-CN"));
        assertEquals(Locale.SIMPLIFIED_CHINESE, LocaleUtils.resolveLocale("zh"));
        assertEquals(Locale.SIMPLIFIED_CHINESE, LocaleUtils.resolveLocale("zh-Hans-CN"));
        assertEquals(Locale.SIMPLIFIED_CHINESE, LocaleUtils.resolveLocale("fr"));
        assertEquals(Locale.TRADITIONAL_CHINESE, LocaleUtils.resolveLocale("zh-TW"));
        assertEquals(Locale.TRADITIONAL_CHINESE, LocaleUtils.resolveLocale("zh_Hant_TW"));
        assertEquals(Locale.TRADITIONAL_CHINESE, LocaleUtils.resolveLocale("zh-Hant"));
        assertEquals(Locale.TRADITIONAL_CHINESE, LocaleUtils.resolveLocale("zh-HK"));
        assertEquals(Locale.ENGLISH, LocaleUtils.resolveLocale("en"));
        assertEquals(Locale.ENGLISH, LocaleUtils.resolveLocale("en-US"));
        // 带q权重列表取首选
        assertEquals(Locale.TRADITIONAL_CHINESE, LocaleUtils.resolveLocale("zh-TW,zh-CN;q=0.9,en;q=0.8"));
    }

    @Test
    void doFilter_chainSeesResolvedLocale() throws ServletException, IOException {
        assertEquals(Locale.TRADITIONAL_CHINESE, doFilterCapturingChainLocale("zh-TW"));
        assertEquals(Locale.ENGLISH, doFilterCapturingChainLocale("en"));
        assertEquals(Locale.SIMPLIFIED_CHINESE, doFilterCapturingChainLocale("fr"));
        assertEquals(Locale.SIMPLIFIED_CHINESE, doFilterCapturingChainLocale(null));
    }

    @Test
    void doFilter_clearsLocaleContextAfterwards() throws ServletException, IOException {
        LocaleContextHolder.resetLocaleContext();
        doFilterCapturingChainLocale("zh-TW");
        // 请求结束后ThreadLocal已清理，回退系统默认locale
        assertEquals(Locale.getDefault(), LocaleContextHolder.getLocale());
        LocaleContextHolder.resetLocaleContext();
    }
}
