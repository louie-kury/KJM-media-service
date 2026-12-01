package com.louiekury.media.upload.fixture;

import com.louiekury.media.fixtureone.application.GenericContractExamples.InputMediaKey;
import com.louiekury.media.fixtureone.application.GenericContractExamples.Keyed;
import com.louiekury.media.fixtureone.application.GenericContractExamples.Named;
import com.louiekury.media.fixtureone.application.GenericContractExamples.Request;
import com.louiekury.media.fixtureone.application.GenericContractExamples.Unused;
import com.louiekury.media.fixtureone.application.GenericContractExamples.UnusedBoundArgument;
import com.louiekury.media.fixtureone.application.GenericContractExamples.View;
import com.louiekury.media.fixtureone.application.port.in.query.CatalogQuery;
import com.louiekury.media.fixtureone.application.port.in.query.CatalogQuery.KeyInputQuery;
import com.louiekury.media.fixtureone.application.port.in.query.CatalogQuery.KeyQuery;
import com.louiekury.media.fixtureone.application.port.in.query.CatalogQuery.ReversedKeyQuery;
import com.louiekury.media.fixtureone.application.port.in.query.CatalogQuery.ShadowedQuery;
import java.util.List;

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

    public static class ParameterizedBoundConsumer {
        public String read(KeyQuery query) {
            return query.item().key().value();
        }
    }

    public static class ReversedBoundConsumer {
        public String read(ReversedKeyQuery query) {
            return query.item().key().value();
        }
    }

    public static class WildcardParameterConsumer {
        public <R extends Named & Keyed<InputMediaKey>> String send(KeyInputQuery query, R item) {
            query.accept(List.of(item));
            return item.key().value();
        }
    }

    public static class ShadowedPublicConsumer {
        public String read(ShadowedQuery query) {
            return query.item().key().name();
        }
    }

    public static class ShadowedTypeConsumer {
        UnusedBoundArgument unused;
    }
}
