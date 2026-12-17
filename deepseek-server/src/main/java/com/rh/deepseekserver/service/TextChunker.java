package com.rh.deepseekserver.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 语义边界感知的递归文本切分器：
 * 1. 优先按章节标题与段落边界（\n\n）切分，避免在模块或句子中间硬截断
 * 2. 超长段落依次按换行（\n）→ 句末标点（。！？!?;；）→ 定长滑窗兜底
 * 3. 同章节跨块时保留句级重叠（Overlap），并在续块头部注入所属章节标题上下文
 */
@Component
public class TextChunker {

    private static final int CHUNK_SIZE = 700;
    private static final int OVERLAP = 120;
    private static final int SECTION_FLUSH_THRESHOLD = 200;

    private static final Pattern HEADING_PATTERN = Pattern.compile(
            "^(?:"
                    + "#{1,6}\\s+.+"
                    + "|第[一二三四五六七八九十百千0-9]+[章节条款部分篇]\\s*.*"
                    + "|[一二三四五六七八九十]+[、.．]\\s*\\S+"
                    + "|\\d+(?:\\.\\d+){0,3}[、.．\\s]\\s*\\S+"
                    + ")$"
    );

    private static final Pattern SENTENCE_PATTERN = Pattern.compile(
            "[^。！？!?;；\\n]+[。！？!?;；]?|\\n"
    );

    private record Segment(String heading, String text, boolean startsNewSection) {}

    public List<String> split(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }

        String normalized = normalize(text);
        if (normalized.isEmpty()) {
            return List.of();
        }

        List<Segment> atomicSegments = buildAtomicSegments(normalized);
        List<String> chunks = new ArrayList<>();

        StringBuilder current = new StringBuilder();
        String currentHeading = null;

        for (Segment seg : atomicSegments) {
            // 遇到新章节且当前缓冲区已有一定内容时，主动换块保持章节语义完整
            if (seg.startsNewSection() && current.length() >= SECTION_FLUSH_THRESHOLD) {
                flushChunk(chunks, current);
                current = new StringBuilder();
                currentHeading = seg.heading();
            }

            if (current.isEmpty() && seg.heading() != null && !seg.text().startsWith(seg.heading())) {
                current.append(formatHeadingPrefix(seg.heading()));
                currentHeading = seg.heading();
            }

            String separator = current.isEmpty() ? "" : "\n";
            if (!current.isEmpty() && current.length() + separator.length() + seg.text().length() > CHUNK_SIZE) {
                String completed = current.toString().trim();
                if (!completed.isEmpty()) {
                    chunks.add(completed);
                }

                current = new StringBuilder();
                String activeHeading = seg.heading() != null ? seg.heading() : currentHeading;
                currentHeading = activeHeading;

                if (activeHeading != null && !seg.text().startsWith(activeHeading)) {
                    current.append(formatHeadingPrefix(activeHeading));
                }

                // 仅在同一章节内部续块时附加句尾重叠，跨章节不强行重叠
                if (!seg.startsNewSection()) {
                    String overlap = extractTailOverlap(completed, OVERLAP);
                    if (!overlap.isEmpty()
                            && current.length() + overlap.length() + seg.text().length() + 2 <= CHUNK_SIZE) {
                        if (!current.isEmpty()) {
                            current.append("\n");
                        }
                        current.append(overlap);
                    }
                }
            }

            if (!current.isEmpty()) {
                current.append("\n");
            }
            current.append(seg.text());
            if (seg.heading() != null) {
                currentHeading = seg.heading();
            }
        }

        flushChunk(chunks, current);
        return chunks;
    }

    private String normalize(String text) {
        String unified = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] rawLines = unified.split("\n", -1);
        StringBuilder sb = new StringBuilder(unified.length());
        int emptyCount = 0;

        for (String rawLine : rawLines) {
            String cleaned = rawLine.replaceAll("[\\t ]+", " ").trim();
            if (cleaned.isEmpty()) {
                emptyCount++;
                if (emptyCount == 1 && !sb.isEmpty()) {
                    sb.append("\n\n");
                }
            } else {
                if (emptyCount == 0 && !sb.isEmpty()) {
                    sb.append("\n");
                }
                emptyCount = 0;
                sb.append(cleaned);
            }
        }
        return sb.toString().trim();
    }

    private List<Segment> buildAtomicSegments(String normalized) {
        List<Segment> result = new ArrayList<>();
        String activeHeading = null;

        String[] paragraphs = normalized.split("\n\n+");
        for (String paragraph : paragraphs) {
            String trimmedPara = paragraph.trim();
            if (trimmedPara.isEmpty()) {
                continue;
            }

            String[] lines = trimmedPara.split("\n");
            StringBuilder paraBuffer = new StringBuilder();
            boolean pendingNewSection = false;

            for (String line : lines) {
                String trimmedLine = line.trim();
                if (trimmedLine.isEmpty()) {
                    continue;
                }

                if (isHeading(trimmedLine)) {
                    if (!paraBuffer.isEmpty()) {
                        appendSplitParagraph(result, activeHeading, paraBuffer.toString().trim(), pendingNewSection);
                        paraBuffer.setLength(0);
                        pendingNewSection = false;
                    }
                    activeHeading = trimmedLine;
                    paraBuffer.append(trimmedLine);
                    pendingNewSection = true;
                } else {
                    if (!paraBuffer.isEmpty()) {
                        paraBuffer.append("\n");
                    }
                    paraBuffer.append(trimmedLine);
                }
            }

            if (!paraBuffer.isEmpty()) {
                appendSplitParagraph(result, activeHeading, paraBuffer.toString().trim(), pendingNewSection);
            }
        }

        return result;
    }

    private void appendSplitParagraph(
            List<Segment> out,
            String heading,
            String paragraph,
            boolean startsNewSection
    ) {
        int maxBody = heading != null
                ? Math.max(200, CHUNK_SIZE - formatHeadingPrefix(heading).length() - 2)
                : CHUNK_SIZE;

        if (paragraph.length() <= maxBody) {
            out.add(new Segment(heading, paragraph, startsNewSection));
            return;
        }

        // 1. 先按单行拆分
        String[] lines = paragraph.split("\n");
        boolean first = startsNewSection;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (trimmed.length() <= maxBody) {
                out.add(new Segment(heading, trimmed, first));
                first = false;
            } else {
                // 2. 超长行按句子标点拆分
                List<String> sentences = splitBySentences(trimmed);
                for (String sentence : sentences) {
                    if (sentence.length() <= maxBody) {
                        out.add(new Segment(heading, sentence, first));
                        first = false;
                    } else {
                        // 3. 极端无标点长串兜底定长滑窗
                        for (String piece : splitFixed(sentence, maxBody, OVERLAP)) {
                            out.add(new Segment(heading, piece, first));
                            first = false;
                        }
                    }
                }
            }
        }
    }

    private List<String> splitBySentences(String line) {
        List<String> sentences = new ArrayList<>();
        Matcher matcher = SENTENCE_PATTERN.matcher(line);
        while (matcher.find()) {
            String s = matcher.group().trim();
            if (!s.isEmpty()) {
                sentences.add(s);
            }
        }
        return sentences.isEmpty() ? List.of(line) : sentences;
    }

    private List<String> splitFixed(String text, int size, int overlap) {
        List<String> parts = new ArrayList<>();
        int stepOverlap = Math.min(overlap, size / 3);
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + size, text.length());
            String piece = text.substring(start, end).trim();
            if (!piece.isEmpty()) {
                parts.add(piece);
            }
            if (end == text.length()) {
                break;
            }
            start = end - stepOverlap;
        }
        return parts;
    }

    private boolean isHeading(String line) {
        if (line.length() < 2 || line.length() > 45) {
            return false;
        }
        char last = line.charAt(line.length() - 1);
        if (last == '。' || last == '；' || last == ';' || last == '，' || last == ',' || last == '：' || last == ':') {
            return false;
        }
        return HEADING_PATTERN.matcher(line).matches();
    }

    private static String formatHeadingPrefix(String heading) {
        return "【" + heading + "】";
    }

    private String extractTailOverlap(String text, int maxOverlap) {
        if (text == null || text.isEmpty() || maxOverlap <= 0) {
            return "";
        }
        if (text.length() <= maxOverlap) {
            return "";
        }
        String tail = text.substring(text.length() - maxOverlap);
        // 尽量从句末标点或换行之后开始截取，避免半截句子作为重叠
        int boundary = -1;
        for (int i = 0; i < tail.length() - 1; i++) {
            char c = tail.charAt(i);
            if (c == '\n' || c == '。' || c == '！' || c == '？' || c == ';' || c == '；') {
                boundary = i + 1;
                break;
            }
        }
        String candidate = boundary > 0 && boundary < tail.length()
                ? tail.substring(boundary).trim()
                : tail.trim();
        return candidate.length() >= 15 ? candidate : "";
    }

    private static void flushChunk(List<String> chunks, StringBuilder current) {
        String text = current.toString().trim();
        if (!text.isEmpty()) {
            chunks.add(text);
        }
    }
}
