package com.convoke;

import com.convoke.services.VersionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Main Application
 **/
@SpringBootApplication(exclude = {DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class})
@EnableScheduling
public class Application
{
    private static final Logger logger = LoggerFactory.getLogger(Application.class);


    /**
     * Web Application Starts Here
     **/
    public static void main( String[] args )
    {
        logger.debug("main() started.");

        // Start up Spring Boot but disable the banner
        SpringApplication app = new SpringApplication(Application.class);
        app.setBannerMode(Banner.Mode.OFF);
        ConfigurableApplicationContext context = app.run(args);

        // Get a reference to the versionService
        VersionService versionService = (VersionService) context.getBean("com.lessons.services.VersionService");

        // Log a message so that Tier 3 Support knows which version and commit Id is actually running
        logger.info("WebApp is Up / {} / {}", versionService.getAppVersion(), versionService.getCommitId() );
    }
}
