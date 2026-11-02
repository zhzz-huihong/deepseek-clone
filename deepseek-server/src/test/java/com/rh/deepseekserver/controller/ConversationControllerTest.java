
package com.rh.deepseekserver.controller;

import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.entity.Conversation;
import com.rh.deepseekserver.mapper.ConversationMapper;
import com.rh.deepseekserver.service.ChatMessageService;
import com.rh.deepseekserver.service.ConversationService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ConversationControllerTest {

    private MockMvc mockMvc;

    private ConversationService service;
    private ConversationMapper conversationMapper;
    private ChatMessageService chatMessageService;

    @BeforeEach
    void setUp() {
        service = mock(ConversationService.class);
        conversationMapper = mock(ConversationMapper.class);
        chatMessageService = mock(ChatMessageService.class);

        ConversationController controller =
                new ConversationController(
                        service,
                        conversationMapper,
                        chatMessageService
                );

        mockMvc = MockMvcBuilders
                .standaloneSetup(controller)
                .build();
    }

    private Conversation conversation(Long id, String title) {
        Conversation c = new Conversation();
        c.setId(id);
        c.setTitle(title);
        c.setModel("deepseek-flash");
        return c;
    }

    @Test
    void shouldCreateConversation() throws Exception {
        when(service.create("Java 学习"))
                .thenReturn(conversation(1L, "Java 学习"));

        mockMvc.perform(post("/api/conversations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Java 学习"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.title").value("Java 学习"));

        verify(service).create("Java 学习");
    }

    @Test
    void shouldTrimTitleWhenCreating() throws Exception {
        when(service.create("Java 学习"))
                .thenReturn(conversation(1L, "Java 学习"));

        mockMvc.perform(post("/api/conversations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"  Java 学习  "}
                                """))
                .andExpect(status().isOk());

        verify(service).create("Java 学习");
    }

    @Test
    void shouldListConversations() throws Exception {
        when(service.list()).thenReturn(List.of(
                conversation(1L, "Java"),
                conversation(2L, "Spring Boot")
        ));

        mockMvc.perform(get("/api/conversations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].title").value("Java"))
                .andExpect(jsonPath("$[1].title").value("Spring Boot"));
    }

    @Test
    void shouldRenameConversation() throws Exception {
        when(service.rename(1L, "JVM 学习"))
                .thenReturn(true);

        mockMvc.perform(patch("/api/conversations/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"JVM 学习"}
                                """))
                .andExpect(status().isNoContent());

        verify(service).rename(1L, "JVM 学习");
    }

    @Test
    void shouldReturn404WhenRenamingMissingConversation()
            throws Exception {

        when(service.rename(999L, "不存在"))
                .thenReturn(false);

        mockMvc.perform(patch("/api/conversations/999")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"不存在"}
                                """))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldDeleteConversation() throws Exception {
        when(service.delete(1L)).thenReturn(true);

        mockMvc.perform(delete("/api/conversations/1"))
                .andExpect(status().isNoContent());

        verify(service).delete(1L);
    }

    @Test
    void shouldReturn404WhenDeletingMissingConversation()
            throws Exception {

        when(service.delete(999L)).thenReturn(false);

        mockMvc.perform(delete("/api/conversations/999"))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldGetMessages() throws Exception {
        ChatMessage message = new ChatMessage();
        message.setId(10L);
        message.setConversationId(1L);
        message.setRole("user");
        message.setContent("你好");
        message.setStatus("COMPLETED");

        when(conversationMapper.findById(1L))
                .thenReturn(conversation(1L, "Java"));

        when(chatMessageService.list(1L))
                .thenReturn(List.of(message));

        mockMvc.perform(get("/api/conversations/1/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].content").value("你好"))
                .andExpect(jsonPath("$[0].role").value("user"));
    }

    @Test
    void shouldReturn404WhenConversationDoesNotExist()
            throws Exception {

        when(conversationMapper.findById(999L))
                .thenReturn(null);

        mockMvc.perform(get("/api/conversations/999/messages"))
                .andExpect(status().isNotFound());

        verify(chatMessageService, never()).list(anyLong());
    }

    @Test
    void shouldRejectMalformedJson() throws Exception {
        mockMvc.perform(post("/api/conversations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{invalid-json}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }
}
