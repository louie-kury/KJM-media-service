package com.louiekury.media.fixtureone.application.port.in.query;

import com.louiekury.media.fixtureone.application.GenericContractExamples.BoundedLookup;
import com.louiekury.media.fixtureone.application.GenericContractExamples.RelayedLookup;
import com.louiekury.media.fixtureone.application.GenericContractExamples.Request;
import com.louiekury.media.fixtureone.application.GenericContractExamples.Unused;
import com.louiekury.media.fixtureone.application.GenericContractExamples.View;

public interface CatalogQuery extends RelayedLookup<Request, View, Unused>, BoundedLookup {
}
