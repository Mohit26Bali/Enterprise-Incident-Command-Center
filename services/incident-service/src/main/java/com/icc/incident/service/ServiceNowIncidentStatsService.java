package com.icc.incident.service;

import com.icc.incident.dto.IncidentStatsResponse;
import com.icc.incident.dto.IncidentStatsResponse.DailyCount;
import com.icc.incident.entity.IncidentState;
import com.icc.incident.exception.ServiceNowUnavailableException;
import com.icc.incident.itsm.IncidentStore;
import com.icc.servicenow.ServiceNowException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

/**
 * The numbers for the Dashboard service when the incidents live in ServiceNow (D44, teacher's rule 2). ServiceNow counts (its
 * Aggregate API); nothing is downloaded except the creation and resolution times of the last days. Only ICC's incidents count
 * (the assignment group ends with _eicc). The shape of the answer is the same as before.
 * <p>
 * Speed: the numbers need five questions to ServiceNow (about two seconds one after the other), and the Dashboard service gives up
 * on a slow answer. So the five questions are asked at the same time, the answer is kept for a few seconds, and an answer that has
 * become old is still returned at once while a new one is fetched in the background. The cache is filled when the service starts.
 */
@Service
@ConditionalOnProperty(name = "icc.incident.store", havingValue = "servicenow")
public class ServiceNowIncidentStatsService implements IncidentStatsApi {

    private static final Logger log = LoggerFactory.getLogger(ServiceNowIncidentStatsService.class);
    private static final Set<IncidentState> OPEN_STATES = EnumSet.of(IncidentState.NEW, IncidentState.IN_PROGRESS, IncidentState.ON_HOLD);
    /** The Dashboard asks every 30 seconds; an answer is fresh for this long. */
    private static final long FRESH_MS = 15_000;
    private static final int[] WARM_UP_DAYS = {7, 30};

    private record Cached(IncidentStatsResponse value, long at) {
    }

    private final IncidentStore store;
    private final Executor executor;
    private final LongSupplier clock;
    private final Map<Integer, Cached> cache = new ConcurrentHashMap<>();
    private final Set<Integer> refreshing = ConcurrentHashMap.newKeySet();

    @Autowired
    public ServiceNowIncidentStatsService(IncidentStore store) {
        this(store, Executors.newFixedThreadPool(6, task -> {
            Thread thread = new Thread(task, "incident-stats");
            thread.setDaemon(true);
            return thread;
        }), System::currentTimeMillis);
    }

    /** For the tests: the executor and the clock are given. */
    ServiceNowIncidentStatsService(IncidentStore store, Executor executor, LongSupplier clock) {
        this.store = store;
        this.executor = executor;
        this.clock = clock;
    }

    /** Fills the cache when the service has started, so that the first dashboard does not wait for ServiceNow. */
    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        for (int days : WARM_UP_DAYS) {
            refreshInBackground(days);
        }
    }

    @Override
    public IncidentStatsResponse stats(int days) {
        Cached cached = cache.get(days);
        if (cached == null) {
            return fetchAndRemember(days);
        }
        if (clock.getAsLong() - cached.at() > FRESH_MS) {
            refreshInBackground(days);   // the old answer is returned now; the new one is ready for the next request
        }
        return cached.value();
    }

    private void refreshInBackground(int days) {
        if (!refreshing.add(days)) {
            return;   // one refresh at a time
        }
        executor.execute(() -> {
            try {
                fetchAndRemember(days);
            } catch (RuntimeException e) {
                log.warn("The dashboard numbers could not be refreshed from ServiceNow: {}", e.getMessage());
            } finally {
                refreshing.remove(days);
            }
        });
    }

    private IncidentStatsResponse fetchAndRemember(int days) {
        IncidentStatsResponse fresh = stats(days, LocalDate.now());
        cache.put(days, new Cached(fresh, clock.getAsLong()));
        return fresh;
    }

    IncidentStatsResponse stats(int days, LocalDate today) {
        try {
            // The five questions to ServiceNow are asked at the same time.
            CompletableFuture<Map<IncidentState, Long>> states = CompletableFuture.supplyAsync(store::countByState, executor);
            CompletableFuture<Map<Integer, Long>> priorities = CompletableFuture.supplyAsync(store::countByPriority, executor);
            CompletableFuture<Long> critical = CompletableFuture.supplyAsync(store::countCriticalOpen, executor);
            CompletableFuture<List<LocalDateTime>> createdTimes = CompletableFuture.supplyAsync(() -> store.createdTimes(days), executor);
            CompletableFuture<List<LocalDateTime>> resolvedTimes = CompletableFuture.supplyAsync(() -> store.resolvedTimes(days), executor);

            Map<IncidentState, Long> counts = states.join();
            Map<String, Long> byState = new LinkedHashMap<>();
            long total = 0;
            long open = 0;
            for (IncidentState state : IncidentState.values()) {
                Long count = counts.get(state);
                if (count != null) {
                    byState.put(state.name(), count);
                    total += count;
                    if (OPEN_STATES.contains(state)) {
                        open += count;
                    }
                }
            }
            List<DailyCount> daily = dailyCounts(days, today, createdTimes.join(), resolvedTimes.join());
            // "Resolved today" is the last bar of the chart, so the two always agree (ServiceNow's own "today" is in its time zone).
            long resolvedToday = daily.get(daily.size() - 1).resolved();
            return new IncidentStatsResponse(total, open, critical.join(), resolvedToday,
                    byState, new TreeMap<>(priorities.join()), daily);
        } catch (CompletionException e) {
            if (e.getCause() instanceof ServiceNowException serviceNow) {
                throw new ServiceNowUnavailableException("The numbers come from ServiceNow and it could not answer now (" + serviceNow.kind() + ").");
            }
            throw e;
        }
    }

    /** Created and resolved per day for the last N days, oldest first. Days without incidents show 0. */
    private static List<DailyCount> dailyCounts(int days, LocalDate today, List<LocalDateTime> createdTimes, List<LocalDateTime> resolvedTimes) {
        LocalDate first = today.minusDays(days - 1L);
        Map<LocalDate, Long> created = perDay(createdTimes, first);
        Map<LocalDate, Long> resolved = perDay(resolvedTimes, first);
        List<DailyCount> result = new ArrayList<>();
        for (LocalDate day = first; !day.isAfter(today); day = day.plusDays(1)) {
            result.add(new DailyCount(day, created.getOrDefault(day, 0L), resolved.getOrDefault(day, 0L)));
        }
        return result;
    }

    private static Map<LocalDate, Long> perDay(List<LocalDateTime> times, LocalDate first) {
        Map<LocalDate, Long> perDay = new TreeMap<>();
        for (LocalDateTime time : times) {
            if (!time.toLocalDate().isBefore(first)) {
                perDay.merge(time.toLocalDate(), 1L, Long::sum);
            }
        }
        return perDay;
    }
}
