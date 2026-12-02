package com.icc.rca.service;

import com.icc.common.error.NotFoundException;
import com.icc.rca.entity.ProblemRef;
import com.icc.rca.entity.ProblemStatus;
import com.icc.rca.itsm.ProblemRecord;
import com.icc.rca.repository.ProblemRefRepository;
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

/** The numeric key of a problem of ServiceNow (D44). */
@ExtendWith(MockitoExtension.class)
class ProblemRefServiceTest {

    @Mock
    private ProblemRefRepository repository;

    private ProblemRefService service;

    @BeforeEach
    void setUp() {
        service = new ProblemRefService(repository);
    }

    private static ProblemRecord record(String sysId, String number) {
        return new ProblemRecord(sysId, number, "t", "d", ProblemStatus.NEW, 3, 3, 5, null, null, null, null, false, null, null, null, 0,
                LocalDateTime.now(), LocalDateTime.now(), null, null, null);
    }

    private static ProblemRef ref(Long id, String sysId, String number) {
        ProblemRef ref = new ProblemRef(sysId, number);
        ReflectionTestUtils.setField(ref, "id", id);
        return ref;
    }

    @Test
    void aProblemICCKnows_getsItsExistingKey() {
        when(repository.findBySysId("p1")).thenReturn(Optional.of(ref(7L, "p1", "PRB0040020")));

        assertEquals(7L, service.forRecord(record("p1", "PRB0040020")).getId());
        verify(repository, never()).save(any());
    }

    @Test
    void aNewProblem_getsAKeyTheFirstTimeItIsSeen() {
        when(repository.findBySysId("p2")).thenReturn(Optional.empty());
        when(repository.save(any(ProblemRef.class))).thenAnswer(i -> {
            ProblemRef saved = i.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 8L);
            return saved;
        });

        ProblemRef key = service.forRecord(record("p2", "PRB0040021"));

        assertEquals(8L, key.getId());
        assertEquals("PRB0040021", key.getNumber());
    }

    @Test
    void twoRequestsForTheSameNewProblem_endUpWithOneKey() {
        when(repository.findBySysId("p3")).thenReturn(Optional.empty(), Optional.of(ref(9L, "p3", "PRB0040022")));
        when(repository.save(any(ProblemRef.class))).thenThrow(new DataIntegrityViolationException("duplicate sys_id"));

        assertEquals(9L, service.forRecord(record("p3", "PRB0040022")).getId());
    }

    @Test
    void aPage_isLookedUpWithOneQuery_andOnlyTheNewOnesAreSaved() {
        when(repository.findBySysIdIn(List.of("p1", "p2"))).thenReturn(List.of(ref(7L, "p1", "PRB0040020")));
        when(repository.save(any(ProblemRef.class))).thenAnswer(i -> {
            ProblemRef saved = i.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 8L);
            return saved;
        });

        Map<String, ProblemRef> keys = service.forRecords(List.of(record("p1", "PRB0040020"), record("p2", "PRB0040021")));

        assertEquals(7L, keys.get("p1").getId());
        assertEquals(8L, keys.get("p2").getId());
        verify(repository, times(1)).save(any());
    }

    @Test
    void anEmptyPage_asksNothing() {
        assertEquals(Map.of(), service.forRecords(List.of()));
        verify(repository, never()).findBySysIdIn(any());
    }

    @Test
    void byId_ofAProblemICCHasNeverSeen_isNotFound() {
        when(repository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.byId(99L));
    }

    @Test
    void theRootCauseCategoryAndTheMajorIncident_areICCsOwnDataOnTheKey() {
        ProblemRef key = ref(7L, "p1", "PRB0040020");
        when(repository.save(key)).thenReturn(key);

        key.setRootCauseCategory("Capacity");
        key.setMajorIncidentId(24L);
        service.save(key);

        assertEquals("Capacity", key.getRootCauseCategory());
        assertEquals(24L, key.getMajorIncidentId());
        verify(repository).save(key);
    }
}
