package dev.watchhealth.sync;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class MarkdownTest {
    @Test public void boldLineIsAHeadingAndBulletsLoseTheirDash() {
        List<Markdown.Line> lines = Markdown.parse("週日步數幾乎是平常的兩倍。\n\n**睡眠**\n- 在床約 **9 小時**，睡著 8 小時\n## 心率\n1. 靜止心率 59");
        assertEquals(Markdown.Kind.TEXT, lines.get(0).kind);
        assertEquals(Markdown.Kind.BLANK, lines.get(1).kind);
        assertEquals(Markdown.Kind.HEADING, lines.get(2).kind);
        assertEquals("睡眠", lines.get(2).text);
        assertEquals(Markdown.Kind.BULLET, lines.get(3).kind);
        assertEquals("在床約 9 小時，睡著 8 小時", lines.get(3).text);
        assertEquals(1, lines.get(3).bold.size());
        assertEquals("9 小時", lines.get(3).text.substring(lines.get(3).bold.get(0)[0], lines.get(3).bold.get(0)[1]));
        assertEquals(Markdown.Kind.HEADING, lines.get(4).kind);
        assertEquals("心率", lines.get(4).text);
        assertEquals(Markdown.Kind.NUMBERED, lines.get(5).kind);
        assertEquals("1. 靜止心率 59", lines.get(5).text);
    }

    @Test public void unclosedBoldWhileStreamingStaysAsTyped() {
        List<Markdown.Line> lines = Markdown.parse("**睡");
        assertEquals("**睡", lines.get(0).text);
        assertTrue(lines.get(0).bold.isEmpty());
        assertEquals("a b", Markdown.parse("a `b`").get(0).text);
        assertEquals("#hashtag", Markdown.parse("#hashtag").get(0).text);
    }
}
