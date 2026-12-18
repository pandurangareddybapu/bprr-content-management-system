package com.bprr.ecm;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Modular-monolith entry point. Each top-level package is a domain module with
 * its own api / application / domain / infrastructure layers and can later be
 * extracted into an independently deployable service (see docs/architecture.md).
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
@EnableCaching
@EnableAsync
public class EcmApplication {
  public static void main(String[] args) {
    SpringApplication.run(EcmApplication.class, args);
  }
}
