package com.louiekury.media.fixtureone.adapter.in;

import com.louiekury.media.fixtureone.application.ArchitectureExamples.AllowedService;
import com.louiekury.media.fixtureone.application.port.in.query.FixtureQuery;
import com.louiekury.media.fixtureone.application.port.in.query.FixtureQuery.Result;
import java.util.List;

public class InboundDependencyExamples {
    public static class InvalidInboundAdapter {
        private final AllowedService service;

        public InvalidInboundAdapter(AllowedService service) {
            this.service = service;
        }
    }

    public static class ValidInboundAdapter {
        private final FixtureQuery query;

        public ValidInboundAdapter(FixtureQuery query) {
            this.query = query;
        }

        public Result execute() {
            return query.get().orElseThrow();
        }
    }

    public static class InvalidArrayFieldAdapter {
        AllowedService[] services;
    }

    public static class InvalidArrayConstructorAdapter {
        public InvalidArrayConstructorAdapter(AllowedService[][] services) {
        }
    }

    public static class InvalidGenericArrayAdapter {
        List<AllowedService[]> services;
    }

    public static class ValidPortArrayAdapter {
        private final FixtureQuery[] queries;

        public ValidPortArrayAdapter(FixtureQuery[] queries) {
            this.queries = queries;
        }
    }
}
