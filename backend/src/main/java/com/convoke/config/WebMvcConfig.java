package com.convoke.config;

import com.convoke.security.ActingMemberResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.*;

import java.util.List;


@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    @Value("${disable.cors}")
    private boolean disableCors;

    private final ActingMemberResolver actingMemberResolver;

    public WebMvcConfig(ActingMemberResolver actingMemberResolver) {
        this.actingMemberResolver = actingMemberResolver;
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(actingMemberResolver);
    }


    private static final String[] CLASSPATH_RESOURCE_LOCATIONS = {
            "classpath:/META-INF/resources/", "classpath:/resources/",
            "classpath:/static/", "classpath:/public/" };

    /**
     * Added to allow spring boot to find html content in the frontend dependency jar
     * @param registry holds the ResourceHandlerRegistry object
     */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/**")
                .addResourceLocations(CLASSPATH_RESOURCE_LOCATIONS);

        registry.addResourceHandler("/static/**")
                .addResourceLocations("classpath:/static/");
    }


    /**
     * Allow CORS requests to come from anywhere
     * -- Should be used for local debugging only
     * @param registry holds the CorsRegistry
     */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE")
                .allowedHeaders("*")
                .exposedHeaders("X-Accel-Buffering", "Cache-Control", "Retry-After")
                .allowCredentials(true);
    }
}
