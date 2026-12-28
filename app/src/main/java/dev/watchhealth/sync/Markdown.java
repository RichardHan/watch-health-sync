package dev.watchhealth.sync;

import java.util.ArrayList;
import java.util.List;

/**
 * The small part of Markdown that chat models use in a summary: headings ("# ", or a line that is
 * all **bold**), bullets ("- ", "* ", "• "), numbered lines and **bold** inside a line. Pure Java
 * so it can be tested; the app turns each line into styled text.
 */
final class Markdown {
    enum Kind { TEXT, HEADING, BULLET, NUMBERED, BLANK }

    static final class Line {
        final Kind kind;
        /** Text with the Markdown marks removed (a bullet line has no "• " here). */
        final String text;
        /** Bold ranges in {@link #text} as {start, end}. */
        final List<int[]> bold;

        Line(Kind kind, String text, List<int[]> bold) {
            this.kind = kind;
            this.text = text;
            this.bold = bold;
        }
    }

    private Markdown() {}

    /** The first line with text, without Markdown marks, for a notification. */
    static String firstLine(String markdown) {
        for (Line line : parse(markdown)) if (!line.text.isEmpty()) return line.text;
        return "";
    }

    static List<Line> parse(String markdown) {
        List<Line> lines = new ArrayList<>();
        if (markdown == null) return lines;
        for (String raw : markdown.replace("\r", "").split("\n", -1)) {
            String line = raw.trim();
            if (line.isEmpty()) {
                lines.add(new Line(Kind.BLANK, "", List.of()));
                continue;
            }
            Kind kind = Kind.TEXT;
            if (line.startsWith("#")) {
                int marks = 0;
                while (marks < line.length() && line.charAt(marks) == '#') marks++;
                if (marks < line.length() && line.charAt(marks) == ' ') {
                    kind = Kind.HEADING;
                    line = line.substring(marks).trim();
                }
            } else if (line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ")) {
                kind = Kind.BULLET;
                line = line.substring(2).trim();
            } else if (line.matches("\\d{1,2}[.)] .*")) {
                kind = Kind.NUMBERED;
            }
            List<int[]> bold = new ArrayList<>();
            String text = inline(line, bold);
            // A line that is nothing but bold text reads as a section heading.
            if (kind == Kind.TEXT && bold.size() == 1 && bold.get(0)[0] == 0 && bold.get(0)[1] == text.length()
                    && !text.isEmpty()) {
                kind = Kind.HEADING;
            }
            if (kind == Kind.HEADING) bold = List.of();
            lines.add(new Line(kind, text, bold));
        }
        return lines;
    }

    /** Removes **, __ and ` marks, recording the bold ranges. An unclosed ** is kept as typed. */
    private static String inline(String line, List<int[]> bold) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < line.length()) {
            if (line.startsWith("**", i) || line.startsWith("__", i)) {
                String mark = line.substring(i, i + 2);
                int close = line.indexOf(mark, i + 2);
                if (close > i + 2) {
                    int start = out.length();
                    out.append(line.substring(i + 2, close).replace("`", ""));
                    bold.add(new int[]{start, out.length()});
                    i = close + 2;
                    continue;
                }
            }
            char c = line.charAt(i);
            if (c != '`') out.append(c);
            i++;
        }
        return out.toString();
    }
}
