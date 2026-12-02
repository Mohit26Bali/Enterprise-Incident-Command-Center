package com.icc.majorincident.service;

import com.icc.common.error.NotFoundException;
import com.icc.majorincident.entity.MajorIncidentRef;
import com.icc.majorincident.entity.MajorIncidentStatus;
import com.icc.majorincident.itsm.MajorIncidentRecord;
import com.icc.majorincident.repository.MajorIncidentRefRepository;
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

/** The numeric key of a major incident of ServiceNow (D48). */
@ExtendWith(MockitoExtension.class)
class MajorIncidentRefServiceTest {

    @Mock
    private MajorIncidentRefRepository repository;

    private MajorIncidentRefService service;

    @BeforeEach
    void setUp() {
        service = new MajorIncidentRefService(repository);
    }

    private static MajorIncidentRecord record(String sysId, String number) {
        return new MajorIncidentRecord(sysId, number, "t", "s", "i", MajorIncidentStatus.DECLARED, 1, null, null, LocalDateTime.now(), null, null);
    }

    private static MajorIncidentRef ref(Long id, String sysId, String number) {
        MajorIncidentRef ref = new MajorIncidentRef(sysId, number);
        ReflectionTestUtils.setField(ref, "id", id);
        return ref;
    }

    @Test
    void aMajorIncidentICCKnows_getsItsExistingKey() {
        when(repository.findBySysId("m1")).thenReturn(Optional.of(ref(7L, "m1", "INC0010065")));

        assertEquals(7L, service.forRecord(record("m1", "INC0010065")).getId());
        verify(repository, never()).save(any());
    }

    @Test
    void aNewMajorIncident_getsAKeyTheFirstTimeItIsSeen() {
        when(repository.findBySysId("m2")).thenReturn(Optional.empty());
        when(repository.save(any(MajorIncidentRef.class))).thenAnswer(i -> {
            MajorIncidentRef saved = i.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 8L);
            return saved;
        });

        assertEquals(8L, service.forRecord(record("m2", "INC0010066")).getId());
    }

    @Test
    void twoRequestsForTheSameNewMajorIncident_endUpWithOneKey() {
        when(repository.findBySysId("m3")).thenReturn(Optional.empty(), Optional.of(ref(9L, "m3", "INC0010067")));
        when(repository.save(any(MajorIncidentRef.class))).thenThrow(new DataIntegrityViolationException("duplicate sys_id"));

        assertEquals(9L, service.forRecord(record("m3", "INC0010067")).getId());
    }

    @Test
    void aPage_isLookedUpWithOneQuery_andOnlyTheNewOnesAreSaved() {
        when(repository.findBySysIdIn(List.of("m1", "m2"))).thenReturn(List.of(ref(7L, "m1", "INC0010065")));
        when(repository.save(any(MajorIncidentRef.class))).thenAnswer(i -> {
            MajorIncidentRef saved = i.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 8L);
            return saved;
        });

        Map<String, MajorIncidentRef> keys = service.forRecords(List.of(record("m1", "INC0010065"), record("m2", "INC0010066")));

        assertEquals(7L, keys.get("m1").getId());
        assertEquals(8L, keys.get("m2").getId());
        verify(repository, times(1)).save(any());
    }

    @Test
    void anEmptyPage_asksNothing() {
        assertEquals(Map.of(), service.forRecords(List.of()));
        verify(repository, never()).findBySysIdIn(any());
    }

    @Test
    void byId_ofAMajorIncidentICCHasNeverSeen_isNotFound() {
        when(repository.findById(99L)).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.byId(99L));
    }
}
