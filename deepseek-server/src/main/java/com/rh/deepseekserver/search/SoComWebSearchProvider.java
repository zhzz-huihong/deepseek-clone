package com.rh.deepseekserver.search;

import com.rh.deepseekserver.config.WebSearchProperties;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 免 API Key 的联网搜索默认实现（基于 360 搜索公开网页结果解析）。
 */
@Component
public class SoComWebSearchProvider implements WebSearchProvider {

    private static final String SEARCH_URL = "https://www.so.com/s";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private final WebSearchProperties properties;

    public SoComWebSearchProvider(WebSearchProperties properties) {
        this.properties = properties;
    }

    @Override
    public List<WebSearchResult> search(String query, int maxResults) {
        if (query == null || query.isBlank() || maxResults <= 0) {
            return List.of();
        }

        try {
            Document doc = Jsoup.connect(SEARCH_URL)
                    .data("q", query.trim())
                    .userAgent(USER_AGENT)
                    .header("Accept-Language", "zh-CN,zh;q=0.9")
                    .timeout(properties.timeoutSeconds() * 1000)
                    .get();
            return parseDocument(doc, maxResults);
        } catch (IOException e) {
            throw new IllegalStateException("联网搜索请求失败：" + e.getMessage(), e);
        }
    }

    List<WebSearchResult> parseHtml(String html, int maxResults) {
        if (html == null || html.isBlank() || maxResults <= 0) {
            return List.of();
        }
        return parseDocument(Jsoup.parse(html, SEARCH_URL), maxResults);
    }

    private List<WebSearchResult> parseDocument(Document doc, int maxResults) {
        Elements items = doc.select("ul.result > li.res-list");
        List<WebSearchResult> results = new ArrayList<>();
        Set<String> seenUrls = new LinkedHashSet<>();

        for (Element item : items) {
            if (results.size() >= maxResults) {
                break;
            }

            Element link = item.selectFirst("h3.res-title a, h3 a");
            if (link == null) {
                continue;
            }

            String title = cleanText(link.text());
            String url = extractUrl(link);
            if (title.isEmpty() || url.isEmpty() || !seenUrls.add(url)) {
                continue;
            }

            String snippet = extractSnippet(item);
            String source = extractSource(item, url);

            results.add(new WebSearchResult(title, url, snippet, source));
        }

        return results;
    }

    private String extractUrl(Element link) {
        String mdurl = link.attr("data-mdurl").trim();
        if (isHttpUrl(mdurl)) {
            return mdurl;
        }
        String href = link.absUrl("href").trim();
        if (isHttpUrl(href)) {
            return href;
        }
        return "";
    }

    private boolean isHttpUrl(String url) {
        return url.startsWith("http://") || url.startsWith("https://");
    }

    private String extractSnippet(Element item) {
        Element summary = item.selectFirst(
                ".res-list-summary, p.res-desc, .res-desc, .res-comm-con p"
        );
        if (summary != null) {
            String text = cleanText(summary.text());
            if (!text.isEmpty()) {
                return text;
            }
        }
        return "";
    }

    private String extractSource(Element item, String url) {
        try {
            String host = URI.create(url).getHost();
            if (host != null && !host.isBlank()) {
                return host.startsWith("www.") ? host.substring(4) : host;
            }
        } catch (IllegalArgumentException ignored) {
            // fallback to cite text
        }
        Element cite = item.selectFirst(".g-linkinfo cite, cite");
        return cite == null ? "" : cleanText(cite.text());
    }

    private String cleanText(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("\\s+", " ").trim();
    }
}
