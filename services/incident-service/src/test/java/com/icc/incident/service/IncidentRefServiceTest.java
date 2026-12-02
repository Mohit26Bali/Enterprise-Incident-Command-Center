package com.icc.incident.service;

import com.icc.common.error.NotFoundException;
import com.icc.incident.entity.IncidentRef;
import com.icc.incident.entity.IncidentState;
import com.icc.incident.itsm.IncidentRecord;
import com.icc.incident.repository.IncidentRefRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The numeric key of an incident of ServiceNow (D44). */
@ExtendWith(MockitoExtension.class)
class IncidentRefServiceTest {

    @Mock
    private IncidentRefRepository repository;

    private IncidentRefService service;

    @BeforeEach
    void setUp() {
        service = new IncidentRefService(repository);
    }

    private static IncidentRecord record(String sysId, String number) {
        return new IncidentRecord(sysId, number, "s", "d", "Network", null, 3, 3, 4, IncidentState.NEW, null, "u1", null, "Network",
                null, null, LocalDateTime.now(), LocalDateTime.now(), null, null);
    }

    private static IncidentRef ref(Long id, String sysId, String number) {
        IncidentRef ref = new IncidentRef(sysId, number);
        ReflectionTestUtils.setField(ref, "id", id);
        return ref;
    }

    @Test
    void anIncidentICCKnows_getsItsExistingKey() {
        when(repository.findBySysId("s1")).thenReturn(Optional.of(ref(7L, "s1", "INC0010007")));

        assertEquals(7L, service.forRecord(record("s1", "INC0010007")).getId());
        verify(repository, never()).save(any());
    }

    @Test
    void aNewIncident_getsAKeyTheFirstTimeItIsSeen() {
        when(repository.findBySysId("s2")).thenReturn(Optional.empty());
        when(repository.save(any(IncidentRef.class))).thenAnswer(i -> {
            IncidentRef saved = i.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 8L);
            return saved;
        });

        IncidentRef key = service.forRecord(record("s2", "INC0010008"));

        assertEquals(8L, key.getId());
        assertEquals("INC0010008", key.getNumber());
    }

    @Test
    void twoRequestsForTheSameNewIncident_endUpWithOneKey() {
        when(repository.findBySysId("s3")).thenReturn(Optional.empty(), Optional.of(ref(9L, "s3", "INC0010009")));
        when(repository.save(any(IncidentRef.class))).thenThrow(new DataIntegrityViolationException("duplicate sys_id"));

        assertEquals(9L, service.forRecord(record("s3", "INC0010009")).getId());
    }

    @Test
    void aPage_isLookedUpWithOneQuery_andOnlyTheNewOnesAreSaved() {
        when(repository.findBySysIdIn(List.of("s1", "s2"))).thenReturn(List.of(ref(7L, "s1", "INC0010007")));
        when(repository.save(any(IncidentRef.class))).thenAnswer(i -> {
            IncidentRef saved = i.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 8L);
            return saved;
        });

        Map<String, IncidentRef> keys = service.forRecords(List.of(record("s1", "INC0010007"), record("s2", "INC0010008")));

        assertEquals(7L, keys.get("s1").getId());
        assertEquals(8L, keys.get("s2").getId());
        verify(repository, times(1)).save(any());
    }

    @Test
    void anEmptyPage_asksNothing() {
        assertEquals(Map.of(), service.forRecords(List.of()));
        verify(repository, never()).findBySysIdIn(any());
    }

    @Test
    void byId_ofAnIncidentICCHasNeverSeen_isNotFound() {
        when(repository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.byId(99L));
    }
}
