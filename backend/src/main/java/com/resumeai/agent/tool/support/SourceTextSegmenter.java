package com.resumeai.agent.tool.support;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 只由服务端从原文生成位置锚点。
 *
 * <p>所有 offset 都采用 Java String 的 UTF-16 code-unit 下标，区间为
 * {@code [start, end)}，因此可直接用 {@link String#substring(int, int)} 复核。</p>
 */
public final class SourceTextSegmenter {
    private static final Pattern JD_SEGMENT = Pattern.compile("[^\\r\\n。；;!?！？]+");
    private static final Pattern LINE_SEGMENT = Pattern.compile("[^\\r\\n]+");

    private SourceTextSegmenter() {
    }

    public static List<Segment> jdSegments(String text, int maxLength, int limit) {
        return segments(text, JD_SEGMENT, maxLength, limit);
    }

    public static List<Segment> resumeSegments(String text, int maxLength, int limit) {
        return segments(text, LINE_SEGMENT, maxLength, limit);
    }

    private static List<Segment> segments(
            String text,
            Pattern pattern,
            int maxLength,
            int limit
    ) {
        List<Segment> result = new ArrayList<>();
        Matcher matcher = pattern.matcher(text);
        while (matcher.find()) {
            int start = trimStart(text, matcher.start(), matcher.end());
            int end = trimEnd(text, start, matcher.end());
            while (start < end) {
                if (result.size() >= limit) {
                    throw new IllegalArgumentException(
                            "文本分段超过工具处理上限，拒绝返回不完整分析"
                    );
                }
                int chunkEnd = Math.min(end, start + maxLength);
                if (chunkEnd < end
                        && Character.isHighSurrogate(text.charAt(chunkEnd - 1))
                        && Character.isLowSurrogate(text.charAt(chunkEnd))) {
                    chunkEnd--;
                }
                int actualEnd = trimEnd(text, start, chunkEnd);
                if (actualEnd > start) {
                    result.add(new Segment(
                            text.substring(start, actualEnd),
                            start,
                            actualEnd,
                            lineAt(text, start),
                            lineAt(text, Math.max(start, actualEnd - 1))
                    ));
                }
                start = trimStart(text, chunkEnd, end);
            }
        }
        if (result.isEmpty() && text != null && !text.isBlank()) {
            int start = trimStart(text, 0, text.length());
            int end = trimEnd(text, start, text.length());
            if (start < end) {
                int chunkEnd = Math.min(end, start + maxLength);
                result.add(new Segment(
                        text.substring(start, chunkEnd),
                        start,
                        chunkEnd,
                        lineAt(text, start),
                        lineAt(text, Math.max(start, chunkEnd - 1))
                ));
            }
        }
        return List.copyOf(result);
    }

    private static int trimStart(String text, int start, int end) {
        int value = start;
        while (value < end && Character.isWhitespace(text.charAt(value))) {
            value++;
        }
        return value;
    }

    private static int trimEnd(String text, int start, int end) {
        int value = end;
        while (value > start && Character.isWhitespace(text.charAt(value - 1))) {
            value--;
        }
        return value;
    }

    private static int lineAt(String text, int offset) {
        int line = 1;
        for (int index = 0; index < offset; index++) {
            if (text.charAt(index) == '\n') {
                line++;
            }
        }
        return line;
    }

    public record Segment(
            String text,
            int start,
            int end,
            int lineStart,
            int lineEnd
    ) {
    }
}
