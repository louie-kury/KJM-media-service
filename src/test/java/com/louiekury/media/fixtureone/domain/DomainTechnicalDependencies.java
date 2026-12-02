package com.louiekury.media.fixtureone.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.louiekury.media.config.fixture.RootConfiguration;
import com.louiekury.media.fixtureone.config.ModuleConfiguration;
import com.louiekury.media.global.config.MediaConfiguration;
import jakarta.persistence.EntityManager;
import java.net.URI;
import java.net.http.HttpClient;
import org.hibernate.Session;
import org.springframework.context.ApplicationContext;
import software.amazon.awssdk.services.s3.S3Client;

public class DomainTechnicalDependencies {
    URI location;
    @JsonIgnore
    MediaConfiguration configuration;
    RootConfiguration rootConfiguration;
    ModuleConfiguration moduleConfiguration;
    ApplicationContext spring;
    EntityManager persistence;
    Session session;
    S3Client s3;

    HttpClient http() {
        return HttpClient.newHttpClient();
    }
}
