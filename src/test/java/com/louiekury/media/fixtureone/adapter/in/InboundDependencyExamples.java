package com.louiekury.media.fixtureone.adapter.in;

import com.louiekury.media.fixtureone.application.ArchitectureExamples.AllowedService;
import com.louiekury.media.fixtureone.application.port.in.query.FixtureQuery;
import com.louiekury.media.fixtureone.application.port.in.query.FixtureQuery.Result;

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
}
