package com.louiekury.media.fixtureone.application.port.in.query;

import java.util.Optional;

public interface FixtureQuery {
    Optional<Result> get();

    static HelperResult helper() {
        return new HelperResult();
    }

    final class Result {
    }

    final class HelperResult {
    }
}
