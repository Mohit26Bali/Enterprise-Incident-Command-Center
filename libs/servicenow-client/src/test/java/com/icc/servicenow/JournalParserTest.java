package com.icc.servicenow;

import com.icc.servicenow.JournalParser.Entry;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The comment text of ServiceNow (read from the instance on 2026-11-28) becomes entries. */
class JournalParserTest {

    private static final ZoneId PST = ZoneId.of("America/Los_Angeles");
    private static final ZoneId UTC = ZoneId.of("UTC");

    private static final String REAL_TEXT =
            "2026-11-27 11:25:03 - ICC Integration (Comments)\nReopened: Live test: it came back\n\n"
                    + "2026-11-27 11:23:27 - ICC Integration (Comments)\nLive test: a comment the reporter can see\n\n";

    @Test
    void theTextOfTheInstance_givesOneEntryPerComment_newestFirst() {
        List<Entry> entries = JournalParser.parse(REAL_TEXT, PST, UTC);

        assertEquals(2, entries.size());
        assertEquals("Reopened: Live test: it came back", entries.get(0).body());
        assertEquals("Live test: a comment the reporter can see", entries.get(1).body());
        assertEquals("Comments", entries.get(0).kind());
        assertFalse(entries.get(0).isWorkNote());
    }

    @Test
    void theTimeIsConvertedFromTheInstancesZone() {
        Entry first = JournalParser.parse(REAL_TEXT, PST, UTC).get(0);

        // 11:25:03 at UTC-8 is 19:25:03 UTC
        assertEquals(LocalDateTime.of(2026, 11, 27, 19, 25, 3), first.time());
    }

    @Test
    void anAuthorInBrackets_isTheAuthor_andIsTakenOutOfTheBody() {
        List<Entry> entries = JournalParser.parse("2026-11-27 11:25:03 - ICC Integration (Comments)\n[Sai Vivek] Please send a screenshot\n\n", PST, UTC);

        assertEquals("Sai Vivek", entries.get(0).author());
        assertEquals("Please send a screenshot", entries.get(0).body());
    }

    @Test
    void withoutBrackets_theAuthorIsTheNameInTheHeader() {
        List<Entry> entries = JournalParser.parse("2026-11-27 11:25:03 - Abel Tuter (Work notes)\nChecked the cable\n\n", PST, UTC);

        assertEquals("Abel Tuter", entries.get(0).author());
        assertEquals("Checked the cable", entries.get(0).body());
        assertTrue(entries.get(0).isWorkNote());
    }

    @Test
    void aCommentWithSeveralLinesAndABlankLine_staysOneEntry() {
        String text = "2026-11-27 11:25:03 - ICC Integration (Comments)\n[Priya Nair] First line\n\nSecond paragraph\n\n"
                + "2026-11-27 11:20:00 - ICC Integration (Comments)\nAn older one\n\n";

        List<Entry> entries = JournalParser.parse(text, PST, UTC);

        assertEquals(2, entries.size());
        assertEquals("First line\n\nSecond paragraph", entries.get(0).body());
    }

    @Test
    void aTextThatLooksLikeAHeaderInsideABody_isStillOnlyAsSplitAsServiceNowWroteIt() {
        // a body that merely mentions a date is not a header (a header is a whole line: time - name (kind))
        List<Entry> entries = JournalParser.parse("2026-11-27 11:25:03 - ICC Integration (Comments)\nSee the log of 2026-11-26 10:00:00 for details\n\n", PST, UTC);

        assertEquals(1, entries.size());
    }

    @Test
    void noText_givesNoEntries() {
        assertTrue(JournalParser.parse(null, PST, UTC).isEmpty());
        assertTrue(JournalParser.parse("", PST, UTC).isEmpty());
        assertTrue(JournalParser.parse("   \n  ", PST, UTC).isEmpty());
    }

    @Test
    void aTextWithNoHeader_givesNoEntries_insteadOfFailing() {
        assertTrue(JournalParser.parse("just some text", PST, UTC).isEmpty());
    }
}
