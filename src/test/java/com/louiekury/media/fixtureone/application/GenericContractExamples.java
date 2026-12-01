package com.louiekury.media.fixtureone.application;

import java.util.List;

public class GenericContractExamples {
    public interface Lookup<I, O, U> {
        O get(I input);
    }

    public interface BoundedLookup {
        <T extends PrimaryBound & SecondaryBound<T>> T current();
    }

    public interface PrimaryBound {
    }

    public interface SecondaryBound<T extends SecondaryBound<T>> {
        String secondaryLabel();
    }

    public interface RelayedLookup<I, O, U> extends Lookup<I, List<O>, U> {
    }

    public static class Request {
    }

    public static class View {
        public String label() {
            return "view";
        }
    }

    public static class Unused {
    }
}
