package com.louiekury.media.fixtureone.application;

import com.louiekury.media.config.fixture.RootConfiguration;
import com.louiekury.media.fixtureone.config.ModuleConfiguration;
import com.louiekury.media.global.config.MediaConfiguration;
import com.louiekury.media.storage.application.fixture.InternalHelper;
import com.louiekury.media.storage.application.port.out.GetMediaObjectMetadataPort;
import jakarta.persistence.EntityManager;
import java.net.http.HttpClient;
import java.sql.Connection;
import org.hibernate.Session;
import org.springframework.context.ApplicationContext;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.services.s3.S3Client;

public class ArchitectureExamples {
    public static class InternalDependencies {
        InternalHelper helper;
        GetMediaObjectMetadataPort port;
    }

    public static class SameModuleService {
        public SameModuleService(AllowedService collaborator) {
        }
    }

    @Service
    @Transactional(readOnly = true)
    public static class AllowedService {
        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void perform() {
        }
    }

    @Service
    public static class TechnicalDependencyService {
        HttpClient http;
        MediaConfiguration configuration;
        RootConfiguration rootConfiguration;
        ModuleConfiguration moduleConfiguration;
        Pageable page;
        EntityManager persistence;
        Session session;
        Connection connection;
        S3Client s3;
        RestClient web;
        ApplicationContext context;
        Propagation propagation;

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void perform() {
        }
    }
}
