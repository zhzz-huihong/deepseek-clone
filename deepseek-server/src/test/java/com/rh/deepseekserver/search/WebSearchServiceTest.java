package com.rh.deepseekserver.search;

import com.rh.deepseekserver.config.WebSearchProperties;
import com.rh.deepseekserver.context.TokenEstimator;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebSearchServiceTest {

    @Test
    void shouldParseSoComHtmlResults() {
        String html = """
                <html><body>
                <ul class="result">
                  <li class="res-list">
                    <h3 class="res-title">
                      <a href="https://www.so.com/link?m=abc" data-mdurl="https://www.deepseek.com/"><em>DeepSeek</em> | 深度求索</a>
                    </h3>
                    <span class="res-list-summary">深度求索开源 <em>DeepSeek</em>-V4 等前沿大模型。</span>
                  </li>
                  <li class="res-list">
                    <h3 class="res-title">
                      <a href="https://docs.example.com/guide">使用指南</a>
                    </h3>
                    <p class="res-desc">这是一段简介文本。</p>
                  </li>
                </ul>
                </body></html>
                """;

        SoComWebSearchProvider provider = new SoComWebSearchProvider(
                new WebSearchProperties(true, 5, 10, 2000)
        );
        List<WebSearchResult> results = provider.parseHtml(html, 5);

        assertEquals(2, results.size());
        assertEquals("DeepSeek | 深度求索", results.get(0).title());
        assertEquals("https://www.deepseek.com/", results.get(0).url());
        assertEquals("deepseek.com", results.get(0).source());
        assertTrue(results.get(0).snippet().contains("DeepSeek-V4"));

        assertEquals("使用指南", results.get(1).title());
        assertEquals("https://docs.example.com/guide", results.get(1).url());
        assertEquals("docs.example.com", results.get(1).source());
        assertEquals("这是一段简介文本。", results.get(1).snippet());
    }

    @Test
    void shouldBuildCitationsAndDegradeGracefullyOnProviderError() {
        WebSearchProperties props = new WebSearchProperties(true, 5, 10, 2000);
        TokenEstimator estimator = new TokenEstimator();

        WebSearchProvider okProvider = (q, max) -> List.of(
                new WebSearchResult("DeepSeek 官网", "https://www.deepseek.com/", "最新模型发布说明", "deepseek.com")
        );
        WebSearchService okService = new WebSearchService(okProvider, props, estimator);

        var prepared = okService.prepare("DeepSeek 最新模型", true, false);
        assertTrue(prepared.enabled());
        assertTrue(prepared.context().hasSources());
        assertEquals("[1]", prepared.context().citations().get(0).citation());
        assertTrue(prepared.context().contextText().contains("最新模型发布说明"));

        var combinedWithRag = okService.prepare("DeepSeek 最新模型", true, true);
        assertEquals("[W1]", combinedWithRag.context().citations().get(0).citation());

        WebSearchProvider failingProvider = (q, max) -> {
            throw new IllegalStateException("timeout");
        };
        WebSearchService failingService = new WebSearchService(failingProvider, props, estimator);
        var degraded = failingService.prepare("DeepSeek 最新模型", true, false);
        assertTrue(degraded.enabled());
        assertFalse(degraded.context().hasSources());
        assertTrue(degraded.instructions().contains("暂时不可用"));
    }
}
