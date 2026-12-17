package com.rh.deepseekserver.rag;

import com.rh.deepseekserver.config.RagProperties;
import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.llm.DeepSeekClient;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QueryRewriteServiceTest {

    @Test
    void shouldSkipRewriteOnFirstTurn() {
        DeepSeekClient client = mock(DeepSeekClient.class);
        RagProperties props = new RagProperties(true, 5, 10, 2500, 0.3, true, true);
        QueryRewriteService service = new QueryRewriteService(client, props);

        String rewritten = service.rewrite(List.of(), "平台有哪些模块？", "sk-user");

        assertEquals("平台有哪些模块？", rewritten);
        verify(client, never()).chatOnce(anyList(), any(), anyInt(), any());
    }

    @Test
    void shouldRewriteFollowUpQuestionUsingRecentHistory() {
        DeepSeekClient client = mock(DeepSeekClient.class);
        RagProperties props = new RagProperties(true, 5, 10, 2500, 0.3, true, true);
        QueryRewriteService service = new QueryRewriteService(client, props);

        ChatMessage u1 = new ChatMessage();
        u1.setRole("user");
        u1.setContent("卫星遥感平台有哪些模块？");
        ChatMessage a1 = new ChatMessage();
        a1.setRole("assistant");
        a1.setContent("包含影像订阅管理、影像数据接入等五个模块。");

        when(client.chatOnce(anyList(), eq("sk-user"), anyInt(), any(Duration.class)))
                .thenReturn("“影像数据接入模块支持哪些文件格式？”");

        String rewritten = service.rewrite(List.of(u1, a1), "第二个模块支持哪些格式？", "sk-user");

        assertEquals("影像数据接入模块支持哪些文件格式？", rewritten);
    }

    @Test
    void shouldFallbackToOriginalQuestionWhenClientFails() {
        DeepSeekClient client = mock(DeepSeekClient.class);
        RagProperties props = new RagProperties(true, 5, 10, 2500, 0.3, true, true);
        QueryRewriteService service = new QueryRewriteService(client, props);

        ChatMessage u1 = new ChatMessage();
        u1.setRole("user");
        u1.setContent("上一轮问题");

        when(client.chatOnce(anyList(), eq("sk-user"), anyInt(), any(Duration.class)))
                .thenThrow(new IllegalStateException("timeout"));

        String rewritten = service.rewrite(List.of(u1), "它怎么配置？", "sk-user");

        assertEquals("它怎么配置？", rewritten);
    }
}
