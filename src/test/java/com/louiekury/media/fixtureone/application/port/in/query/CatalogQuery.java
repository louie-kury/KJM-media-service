package com.louiekury.media.fixtureone.application.port.in.query;

import com.louiekury.media.fixtureone.application.GenericContractExamples.BoundedLookup;
import com.louiekury.media.fixtureone.application.GenericContractExamples.InputMediaKey;
import com.louiekury.media.fixtureone.application.GenericContractExamples.KeyInput;
import com.louiekury.media.fixtureone.application.GenericContractExamples.KeyLookup;
import com.louiekury.media.fixtureone.application.GenericContractExamples.MediaKey;
import com.louiekury.media.fixtureone.application.GenericContractExamples.RelayedLookup;
import com.louiekury.media.fixtureone.application.GenericContractExamples.Request;
import com.louiekury.media.fixtureone.application.GenericContractExamples.ReversedKeyLookup;
import com.louiekury.media.fixtureone.application.GenericContractExamples.ReversedMediaKey;
import com.louiekury.media.fixtureone.application.GenericContractExamples.ShadowedLookup;
import com.louiekury.media.fixtureone.application.GenericContractExamples.Unused;
import com.louiekury.media.fixtureone.application.GenericContractExamples.UnusedBoundArgument;
import com.louiekury.media.fixtureone.application.GenericContractExamples.View;

public interface CatalogQuery extends RelayedLookup<Request, View, Unused>, BoundedLookup {
    interface KeyQuery extends KeyLookup<MediaKey> {
    }

    interface ReversedKeyQuery extends ReversedKeyLookup<ReversedMediaKey> {
    }

    interface KeyInputQuery extends KeyInput<InputMediaKey> {
    }

    interface ShadowedQuery extends ShadowedLookup<UnusedBoundArgument> {
    }
}
