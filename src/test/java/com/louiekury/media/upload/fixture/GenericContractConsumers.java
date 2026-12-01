package com.louiekury.media.upload.fixture;

import com.louiekury.media.fixtureone.application.GenericContractExamples.Request;
import com.louiekury.media.fixtureone.application.GenericContractExamples.Unused;
import com.louiekury.media.fixtureone.application.GenericContractExamples.View;
import com.louiekury.media.fixtureone.application.port.in.query.CatalogQuery;

public class GenericContractConsumers {
    public static class PublicContractConsumer {
        public String label(CatalogQuery query, Request request) {
            View view = query.get(request).get(0);
            return view.label();
        }
    }

    public static class InvalidConsumer {
        Unused unused;
    }

    public static class IntersectionBoundConsumer {
        public String label(CatalogQuery query) {
            return query.current().secondaryLabel();
        }
    }
}
