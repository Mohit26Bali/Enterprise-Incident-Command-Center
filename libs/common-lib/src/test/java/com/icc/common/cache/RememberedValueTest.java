package com.icc.common.cache;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RememberedValueTest {

    private final AtomicInteger asked = new AtomicInteger();
    private final AtomicLong clock = new AtomicLong();
    private final Deque<Runnable> background = new ArrayDeque<>(); // runs only when the test says so
    private boolean broken;

    private final RememberedValue<Integer> value = new RememberedValue<>("test", () -> {
        if (broken) {
            throw new IllegalStateException("no answer");
        }
        return asked.incrementAndGet();
    }, Duration.ofSeconds(15), Duration.ofMinutes(5), background::add, clock::get);

    @Test
    void aYoungAnswerIsReturnedWithoutAskingAgain() {
        assertEquals(1, value.get());
        clock.set(10_000);

        assertEquals(1, value.get());
        assertEquals(0, background.size());
    }

    @Test
    void anOldAnswerIsReturnedAtOnceAndRefreshedInTheBackground() {
        value.get();
        clock.set(20_000);

        assertEquals(1, value.get());
        assertEquals(1, value.get());
        assertEquals(1, background.size()); // only one refresh at a time

        background.pop().run();
        assertEquals(2, value.get());
    }

    @Test
    void aFailedRefreshKeepsTheOldAnswer_untilItIsTooOld() {
        value.get();
        broken = true;
        clock.set(20_000);
        value.get();
        background.pop().run();
        assertEquals(1, value.get());

        clock.set(6 * 60_000);
        assertThrows(IllegalStateException.class, value::get);
    }

    @Test
    void afterForgetTheCallerGetsANewAnswer() {
        value.get();
        value.forget();

        assertEquals(2, value.get());
    }

    @Test
    void aRefreshThatStartedBeforeForgetIsNotKept() {
        RememberedValue<Integer>[] self = new RememberedValue[1];
        self[0] = new RememberedValue<>("test", () -> {
            int answer = asked.incrementAndGet();
            if (answer == 2) {
                self[0].forget(); // something changes while ServiceNow is answering
            }
            return answer;
        }, Duration.ofSeconds(15), Duration.ofMinutes(5), background::add, clock::get);
        self[0].get();
        clock.set(20_000);
        self[0].get();
        background.pop().run();

        assertEquals(3, self[0].get());
    }
}
