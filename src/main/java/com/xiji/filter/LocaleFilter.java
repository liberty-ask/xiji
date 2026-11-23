package com.xiji.filter;

import com.xiji.common.i18n.LocaleUtils;
import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Enumeration;
import java.util.Locale;

import org.springframework.context.i18n.LocaleContextHolder;

/**
 * 语言过滤器：读取请求头 Accept-Language，归一化后写入 LocaleContextHolder，
 * 并用请求包装器直接重写 request.getLocale()/getLocales()
 * 以最高优先级（order=0）注册，先于 LoginCheckFilter 执行，保证Filter层文案解析可用
 * 包装器兜底所有MVC路径：无论Spring走 LocaleResolver、LocaleContextHolder 还是
 * FrameworkServlet 的 SimpleLocaleContext(request.getLocale())，拿到的都是归一化后的语言，
 * 不依赖框架版本内部的解析分支（服务器JVM默认语言可能是en，缺头时不能回落到它）
 * @author liberty
 */
public class LocaleFilter implements Filter {

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain filterChain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) servletRequest;
        Locale locale = LocaleUtils.resolveLocale(request.getHeader("Accept-Language"));
        LocaleContextHolder.setLocale(locale);
        try {
            filterChain.doFilter(new LocaleRequestWrapper(request, locale), servletResponse);
        } finally {
            // ThreadLocal用完必须清理，避免线程池复用串语言
            LocaleContextHolder.resetLocaleContext();
        }
    }

    /**
     * 请求包装器：重写getLocale()/getLocales()，使请求的"客户端语言"固定为归一化结果。
     * 未带Accept-Language头时，Tomcat的request.getLocale()会返回JVM默认locale，
     * 在默认语言为en的服务器上会绕过LocaleResolver直接产生英文文案，此处显式拦断。
     */
    private static final class LocaleRequestWrapper extends HttpServletRequestWrapper {

        private final Locale locale;

        LocaleRequestWrapper(HttpServletRequest request, Locale locale) {
            super(request);
            this.locale = locale;
        }

        @Override
        public Locale getLocale() {
            return locale;
        }

        @Override
        public Enumeration<Locale> getLocales() {
            return Collections.enumeration(List.of(locale));
        }
    }
}
