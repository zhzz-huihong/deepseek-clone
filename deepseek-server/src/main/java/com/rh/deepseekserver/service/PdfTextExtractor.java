
package com.rh.deepseekserver.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;

@Component
public class PdfTextExtractor {

    public String extract(Path path) throws IOException {
        try (PDDocument document =
                     Loader.loadPDF(path.toFile())) {

            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);

            String text = stripper.getText(document);

            if (text == null || text.isBlank()) {
                throw new IOException(
                        "PDF未提取到有效文字，可能是扫描件"
                );
            }

            return text;
        }
    }
}
