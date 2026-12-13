package com.fitfood.config;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class JpaViewConfig implements WebMvcConfigurer {
    private final EntityManagerFactory entityManagerFactory;

    public JpaViewConfig(EntityManagerFactory entityManagerFactory) {
        this.entityManagerFactory = entityManagerFactory;
    }

    @Bean
    public OpenEntityManagerInViewInterceptor fitfoodEntityManagerInViewInterceptor() {
        OpenEntityManagerInViewInterceptor interceptor = new OpenEntityManagerInViewInterceptor();
        interceptor.setEntityManagerFactory(entityManagerFactory);
        return interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // Event streams remain open for up to 30 minutes; they must not retain a JPA session.
        registry.addWebRequestInterceptor(fitfoodEntityManagerInViewInterceptor())
                .addPathPatterns("/**")
                .excludePathPatterns("/api/support/events", "/admin/support/api/events");
    }
}
