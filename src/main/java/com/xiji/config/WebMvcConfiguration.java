package com.xiji.config;

import com.xiji.filter.LocaleFilter;
import com.xiji.filter.LoginCheckFilter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 配置类，注册web层相关组件
 * @author liberty
 */
@Configuration
@Slf4j
public class WebMvcConfiguration implements WebMvcConfigurer {

    /**
     * 语言过滤器：最高优先级，先于LoginCheckFilter执行，写入请求语言
     */
    @Bean
    public FilterRegistrationBean<LocaleFilter> localeFilterRegistration() {
        FilterRegistrationBean<LocaleFilter> registration = new FilterRegistrationBean<>(new LocaleFilter());
        registration.setName("LocaleFilter");
        registration.addUrlPatterns("/*");
        registration.setOrder(0);
        return registration;
    }

    /**
     * 登录检查过滤器：显式注册（order=10），替代原@WebFilter的未定义顺序
     */
    @Bean
    public FilterRegistrationBean<LoginCheckFilter> loginCheckFilterRegistration() {
        FilterRegistrationBean<LoginCheckFilter> registration = new FilterRegistrationBean<>(new LoginCheckFilter());
        registration.setName("LoginCheckFilter");
        registration.addUrlPatterns("/*");
        registration.setOrder(10);
        return registration;
    }

    /**
     * 设置静态资源映射
     * 注意：不要使用 /** 覆盖所有路径，这会干扰 springdoc-openapi 的资源映射
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        // 只映射 /static/** 路径，避免覆盖 springdoc 的资源
        registry.addResourceHandler("/static/**")
                .addResourceLocations("classpath:/static/");
        
        // 文件已全部上传到OSS，不再需要本地uploads目录映射
        // 保留此方法以便未来可能的其他静态资源映射
        
        registry.addResourceHandler("/webjars/**")
                .addResourceLocations("classpath:/META-INF/resources/webjars/");
    }

}
