package com.rh.deepseekserver.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextChunkerTest {

    private final TextChunker chunker = new TextChunker();

    @Test
    void shouldSplitAtHeadingAndInjectSectionContextOnContinuation() {
        String longSection1 = "第一章 系统概述\n"
                + "这是第一章的核心介绍内容。".repeat(35)
                + "\n\n第二章 功能模块\n"
                + "这是第二章的模块详细说明。".repeat(70);

        List<String> chunks = chunker.split(longSection1);

        assertTrue(chunks.size() >= 3);
        assertTrue(chunks.get(0).contains("第一章 系统概述"));
        // 第二章应在新块中出现，且后续续块保留章节前缀
        boolean foundSecondChapter = chunks.stream().anyMatch(c -> c.contains("第二章 功能模块"));
        assertTrue(foundSecondChapter);
        assertTrue(chunks.get(chunks.size() - 1).contains("第二章 功能模块"));
    }

    @Test
    void shouldSplitLongParagraphOnSentenceBoundaries() {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 40; i++) {
            sb.append("第").append(i).append("条遥感业务规则描述了影像处理的具体要求与输出标准。");
        }

        List<String> chunks = chunker.split(sb.toString());

        assertTrue(chunks.size() >= 2);
        for (String chunk : chunks) {
            assertFalse(chunk.isBlank());
            assertTrue(chunk.endsWith("。"), "Chunk should end on sentence boundary: " + chunk);
        }
    }

    @Test
    void shouldReturnEmptyListForBlankText() {
        assertEquals(List.of(), chunker.split(null));
        assertEquals(List.of(), chunker.split("   \n\t "));
    }
}
