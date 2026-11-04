
package com.rh.deepseekserver.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class TextChunker {

    private static final int CHUNK_SIZE = 800;
    private static final int OVERLAP = 120;

    public List<String> split(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }

        String normalized = text
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .replaceAll("[\\t ]+", " ")
                .trim();

        List<String> chunks = new ArrayList<>();

        int start = 0;

        while (start < normalized.length()) {
            int end = Math.min(
                    start + CHUNK_SIZE,
                    normalized.length()
            );

            String chunk = normalized
                    .substring(start, end)
                    .trim();

            if (!chunk.isEmpty()) {
                chunks.add(chunk);
            }

            if (end == normalized.length()) {
                break;
            }

            start = end - OVERLAP;
        }

        return chunks;
    }
}
