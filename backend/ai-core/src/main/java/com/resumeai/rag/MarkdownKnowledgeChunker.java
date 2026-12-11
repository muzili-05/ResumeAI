package com.resumeai.rag;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 按标题层级和自然边界切片；长度与重叠均按 Unicode code point 计数。 */
final class MarkdownKnowledgeChunker {
    static final String ALGORITHM_VERSION = "markdown-hierarchy-v3";
    private static final Pattern HEADING = Pattern.compile("^ {0,3}(#{1,6})(?:[\\t ]+(.+?)|[\\t ]*)$");
    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");
    private static final Pattern LINK_ONLY_LINE = Pattern.compile("(?m)^[\\t ]*[-*+][\\t ]+\\[[^\\]\\n]*\\]\\([^)\\n]*\\)[\\t ]*$\\n?");

    private MarkdownKnowledgeChunker() { }

    /** 把 Markdown 按标题切成带章节路径的片段；纯链接列表行（参考来源）不是知识，不入库，只剩链接的章节不产生片段。 */
    static List<RagDocument> chunk(String source, String text, int maxChars, int overlapChars) {
        if (maxChars <= 0 || overlapChars < 0 || overlapChars >= maxChars) {
            throw new IllegalArgumentException("chunkMaxChars must be positive and greater than chunkOverlapChars");
        }
        if (text == null || text.isEmpty()) return List.of();
        String normalized = normalize(text);
        String version = sha256(ALGORITHM_VERSION + "\nchunk=" + maxChars + ":" + overlapChars + "\n" + normalized);
        List<RagDocument> chunks = new ArrayList<>();
        for (Section section : sections(normalized)) {
            // 评测发现链接标题列表对短查询的相似度很高（如“了解 Redis”命中参考来源），会挤掉真正的知识片段。
            String body = LINK_ONLY_LINE.matcher(section.content()).replaceAll("").strip();
            if (body.isEmpty()) continue;
            int[] offsets = codePointOffsets(body);
            int length = offsets.length - 1;
            for (int start = 0; start < length;) {
                int end = (int) Math.min(length, (long) start + maxChars);
                if (end < length) {
                    // 边界不能退到重叠区内，也不因开头空格或短句产生大量微小切片。
                    int minimum = start + Math.max(overlapChars + 1, maxChars / 2 + maxChars % 2);
                    end = boundary(body, offsets, minimum, end);
                }
                String content = body.substring(offsets[start], offsets[end]);
                if (!content.isBlank()) {
                    chunks.add(new RagDocument(source, content, section.title(), chunks.size(), version));
                }
                if (end == length) break;
                start = end - overlapChars;
            }
        }
        return List.copyOf(chunks);
    }

    private static String normalize(String text) {
        String normalized = text.startsWith("\uFEFF") ? text.substring(1) : text;
        return normalized.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static List<Section> sections(String text) {
        List<Section> result = new ArrayList<>();
        List<Heading> headings = new ArrayList<>();
        String title = "";
        int bodyStart = 0;
        char fenceMarker = 0;
        int fenceLength = 0;
        for (int start = 0; start < text.length();) {
            int newline = text.indexOf('\n', start);
            int end = newline < 0 ? text.length() : newline;
            int next = newline < 0 ? end : end + 1;
            String line = text.substring(start, end);
            Matcher fence = FENCE.matcher(line);
            if (fence.matches()) {
                char marker = fence.group(1).charAt(0);
                if (fenceMarker == 0 && (marker != '`' || !fence.group(2).contains("`"))) {
                    fenceMarker = marker;
                    fenceLength = fence.group(1).length();
                } else if (marker == fenceMarker && fence.group(1).length() >= fenceLength
                        && fence.group(2).isBlank()) {
                    fenceMarker = 0;
                }
            } else if (fenceMarker == 0) {
                Matcher heading = HEADING.matcher(line);
                if (heading.matches()) {
                    result.add(new Section(title, text.substring(bodyStart, start)));
                    int level = heading.group(1).length();
                    String name = heading.group(2) == null ? "" : heading.group(2)
                            .replaceFirst("[\\t ]+#+[\\t ]*$", "").strip();
                    headings.removeIf(previous -> previous.level() >= level);
                    if (!name.isEmpty()) headings.add(new Heading(level, name));
                    title = String.join(" > ", headings.stream().map(Heading::name).toList());
                    bodyStart = next;
                }
            }
            start = next;
        }
        result.add(new Section(title, text.substring(bodyStart)));
        return result;
    }

    private static int[] codePointOffsets(String text) {
        int[] offsets = new int[text.codePointCount(0, text.length()) + 1];
        for (int index = 1; index < offsets.length; index++) {
            offsets[index] = offsets[index - 1] + Character.charCount(text.codePointAt(offsets[index - 1]));
        }
        return offsets;
    }

    private static int boundary(String text, int[] offsets, int minimum, int end) {
        int sentence = -1;
        int line = -1;
        int whitespace = -1;
        for (int index = end; index >= minimum; index--) {
            int position = offsets[index];
            int previous = text.codePointBefore(position);
            if (previous == '\n') {
                int before = position - 2;
                while (before >= 0 && (text.charAt(before) == ' ' || text.charAt(before) == '\t')) before--;
                if (before >= 0 && text.charAt(before) == '\n') return index;
                if (line < 0) line = index;
            }
            if (sentence < 0 && ("。！？；!?;".indexOf(previous) >= 0
                    || previous == '.' && (position == text.length()
                    || Character.isWhitespace(text.codePointAt(position))))) {
                sentence = index;
            }
            if (whitespace < 0 && Character.isWhitespace(previous)) whitespace = index;
        }
        if (sentence >= 0) return sentence;
        if (line >= 0) return line;
        return whitespace >= 0 ? whitespace : end;
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record Heading(int level, String name) { }
    private record Section(String title, String content) { }
}
