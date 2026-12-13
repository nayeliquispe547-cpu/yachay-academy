package com.yachay.config;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    @Value("${app.uploads:uploads}") private String dir;

    // Videos: http://localhost:8080/videos/...   Materiales: http://localhost:8080/materiales/...
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/videos/**").addResourceLocations(ubicacion("")).setCachePeriod(3600);
        registry.addResourceHandler("/materiales/**").addResourceLocations(ubicacion("materiales")).setCachePeriod(3600);
    }

    private String ubicacion(String sub) {
        String u = Path.of(dir, sub).toAbsolutePath().toUri().toString();
        return u.endsWith("/") ? u : u + "/";
    }
}
