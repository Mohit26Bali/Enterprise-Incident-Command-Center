package com.icc.servicenow;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the text ServiceNow keeps for the comments (or the work notes) of a record into entries (D44).
 * ServiceNow gives them as one text, newest first:
 * <pre>
 * 2026-11-27 11:25:03 - ICC Integration (Comments)
 * [Sai Vivek] Reopened: it came back
 *
 * 2026-11-27 11:23:27 - Abel Tuter (Work notes)
 * Checked the cable
 * </pre>
 * The journal table itself cannot be read by the integration user, so this text is what there is. The time is in the time zone
 * the instance shows (the PDI is at UTC-8); the caller says which. When the text starts with [Name], that is the author
 * (ICC writes it, because every ICC comment is saved by the integration user); otherwise the author is the name in the header line.
 */
public final class JournalParser {

    private static final Pattern HEADER = Pattern.compile("(?m)^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}) - (.+) \\(([^()]+)\\)\\s*$");
    private static final Pattern BRACKET_AUTHOR = Pattern.compile("^\\[([^\\]]{1,100})]\\s*(.*)$", Pattern.DOTALL);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private JournalParser() {
    }

    /** One comment or work note. kind is what ServiceNow wrote in the header: "Comments" or "Work notes". */
    public record Entry(LocalDateTime time, String author, String kind, String body) {
        public boolean isWorkNote() {
            return "Work notes".equalsIgnoreCase(kind);
        }
    }

    /**
     * @param text         the text of the comments or work notes field read with display values (null or blank gives no entries)
     * @param instanceZone the time zone the instance used to write the times
     * @param resultZone   the time zone of the times that are returned (the zone of this application)
     */
    public static List<Entry> parse(String text, ZoneId instanceZone, ZoneId resultZone) {
        List<Entry> entries = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return entries;
        }
        Matcher matcher = HEADER.matcher(text);
        List<int[]> spans = new ArrayList<>();
        List<String[]> headers = new ArrayList<>();
        while (matcher.find()) {
            spans.add(new int[]{matcher.start(), matcher.end()});
            headers.add(new String[]{matcher.group(1), matcher.group(2).trim(), matcher.group(3).trim()});
        }
        for (int i = 0; i < spans.size(); i++) {
            int bodyStart = spans.get(i)[1];
            int bodyEnd = i + 1 < spans.size() ? spans.get(i + 1)[0] : text.length();
            String body = text.substring(bodyStart, bodyEnd).strip();
            String author = headers.get(i)[1];
            Matcher bracket = BRACKET_AUTHOR.matcher(body);
            if (bracket.matches()) {
                author = bracket.group(1).trim();
                body = bracket.group(2).strip();
            }
            entries.add(new Entry(toResultTime(headers.get(i)[0], instanceZone, resultZone), author, headers.get(i)[2], body));
        }
        return entries;
    }

    private static LocalDateTime toResultTime(String text, ZoneId instanceZone, ZoneId resultZone) {
        try {
            return LocalDateTime.parse(text, TIME).atZone(instanceZone).withZoneSameInstant(resultZone).toLocalDateTime();
        } catch (DateTimeParseException e) {
            return LocalDateTime.now(resultZone);
        }
    }
}
