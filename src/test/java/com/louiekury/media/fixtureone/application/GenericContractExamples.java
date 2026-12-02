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

    public interface Named {
        String name();
    }

    public interface Keyed<K> {
        K key();
    }

    public interface KeyLookup<K> {
        <R extends Named & Keyed<K>> R item();
    }

    public interface ReversedKeyLookup<K> {
        <R extends Keyed<K> & Named> R item();
    }

    public interface KeyInput<K> {
        <R extends Named & Keyed<K>> void accept(List<? extends R> items);
    }

    public interface ShadowedLookup<X> {
        <X extends Named & Keyed<X>> X item();
    }

    public static class UnusedBoundArgument {
    }

    public static class MediaKey {
        public String value() {
            return "media";
        }
    }

    public static class ReversedMediaKey {
        public String value() {
            return "reversed";
        }
    }

    public static class InputMediaKey {
        public String value() {
            return "input";
        }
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
