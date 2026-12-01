package com.louiekury.media.upload.fixture;

import com.louiekury.media.domain.exception.ErrorCode;
import com.louiekury.media.fixtureone.application.port.in.query.FixtureQuery;

public class PublicContractDependency {
    com.louiekury.media.storage.application.fixture.PublicUseCase useCase;
    com.louiekury.media.storage.application.fixture.PublicResult result;
    com.louiekury.media.shared.MediaUsage usage;
    ErrorCode error;
    FixtureQuery query;
    FixtureQuery.Result queryResult;
}
