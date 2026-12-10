package org.brlog.workaudit.tests;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import org.brlog.workaudit.model.EntityRef;

/** Shared test helpers. */
final class Fixtures {
    static final ZoneId UTC = ZoneOffset.UTC;

    private Fixtures() {
    }

    static EntityRef ref(String entity) {
        return new EntityRef("dev-is.example.test:6555", "MyPackage", entity);
    }

    static EntityRef ref(String server, String pkg, String entity) {
        return new EntityRef(server, pkg, entity);
    }

    static Clock clock(String iso, ZoneId zone) {
        return Clock.fixed(Instant.parse(iso), zone);
    }

    /** A settable clock for the nanoTime / instant sources. */
    static final class Ticker implements java.util.function.LongSupplier {
        final AtomicLong nanos = new AtomicLong(1_000_000_000L);

        @Override
        public long getAsLong() {
            return nanos.get();
        }

        void advanceMillis(long ms) {
            nanos.addAndGet(ms * 1_000_000L);
        }
    }

    /** Mutable java.time clock. */
    static final class MutableClock extends Clock {
        private Instant now;
        private final ZoneId zone;

        MutableClock(Instant now, ZoneId zone) {
            this.now = now;
            this.zone = zone;
        }

        void set(Instant i) {
            now = i;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId z) {
            return new MutableClock(now, z);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
