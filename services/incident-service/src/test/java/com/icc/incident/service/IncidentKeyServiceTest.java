package com.icc.incident.service;

import com.icc.common.error.BadRequestException;
import com.icc.incident.dto.IncidentKey;
import com.icc.incident.entity.IncidentRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

/** ICC's ids for the incidents ServiceNow names (D48). */
@ExtendWith(MockitoExtension.class)
class IncidentKeyServiceTest {

    @Mock
    private IncidentRefService refs;
    @InjectMocks
    private IncidentKeyService service;

    private static IncidentRef ref(Long id, String sysId, String number) {
        IncidentRef ref = new IncidentRef(sysId, number);
        ReflectionTestUtils.setField(ref, "id", id);
        return ref;
    }

    @Test
    void idsOf_answersOneEntryPerKey_inTheSameOrder() {
        when(refs.forKey("s9", "INC0010009")).thenReturn(ref(9L, "s9", "INC0010009"));
        when(refs.forKey("s4", "INC0010004")).thenReturn(ref(4L, "s4", "INC0010004"));

        List<IncidentKey> keys = service.idsOf(List.of("s9:INC0010009", "s4:INC0010004"));

        assertEquals(List.of(new IncidentKey("s9", 9L), new IncidentKey("s4", 4L)), keys);
    }

    @Test
    void aKeyThatIsNotSysIdColonNumber_isABadRequest() {
        assertThrows(BadRequestException.class, () -> service.idsOf(List.of("s9")));
        assertThrows(BadRequestException.class, () -> service.idsOf(List.of(":INC1")));
        assertThrows(BadRequestException.class, () -> service.idsOf(List.of("s9:")));
    }
}
