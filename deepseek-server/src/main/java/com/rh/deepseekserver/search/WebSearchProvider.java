package com.rh.deepseekserver.search;

import java.util.List;

/**
 * 可插拔联网搜索引擎抽象，后续可替换为 Tavily / 博查 / Serper 等专业搜索 API。
 */
public interface WebSearchProvider {

    List<WebSearchResult> search(String query, int maxResults);
}
