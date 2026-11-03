
package com.rh.deepseekserver.controller;

import com.rh.deepseekserver.entity.ChatMessage;
import com.rh.deepseekserver.entity.Conversation;
import com.rh.deepseekserver.exception.GlobalExceptionHandler;
import com.rh.deepseekserver.service.ChatMessageService;
import com.rh.deepseekserver.service.ConversationService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class ConversationControllerTest {

    private MockMvc mockMvc;

    @Mock
    private ConversationService service;

    @Mock
    private ChatMessageService chatMessageService;

    @BeforeEach
    void setUp() {
        var authentication =
                new UsernamePasswordAuthenticationToken(
                        10086L,
                        null,
                        Collections.emptyList()
                );

        SecurityContextHolder.getContext()
                .setAuthentication(authentication);

        ConversationController controller =
                new ConversationController(
                        service,
                        chatMessageService
                );

        mockMvc = MockMvcBuilders
                .standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }
    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private Conversation conversation(Long id, String title) {
        Conversation conversation = new Conversation();
        conversation.setId(id);
        conversation.setUserId(10086L);
        conversation.setTitle(title);
        conversation.setModel("deepseek-flash");
        return conversation;
    }

    @Test
    void shouldCreateConversation() throws Exception {
        when(service.create(10086L,"Java 学习"))
                .thenReturn(conversation(1L, "Java 学习"));

        mockMvc.perform(post("/api/conversations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Java 学习"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.title").value("Java 学习"));

        verify(service).create(10086L,"Java 学习");
    }

    @Test
    void shouldTrimTitleWhenCreating() throws Exception {
        when(service.create(10086L ,"Java 学习"))
                .thenReturn(conversation(1L, "Java 学习"));

        mockMvc.perform(post("/api/conversations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"  Java 学习  "}
                                """))
                .andExpect(status().isOk());

        verify(service).create(10086L, "Java 学习");
    }

    @Test
    void shouldListConversations() throws Exception {
        when(service.list(10086L)).thenReturn(List.of(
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
        when(service.rename(10086L, 1L, "JVM 学习"))
                .thenReturn(true);

        mockMvc.perform(patch("/api/conversations/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"JVM 学习"}
                                """))
                .andExpect(status().isNoContent());

        verify(service).rename(10086L, 1L, "JVM 学习");
    }

    @Test
    void shouldReturn404WhenRenamingMissingConversation()
            throws Exception {

        when(service.rename(10086L, 999L,"不存在"))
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
        when(service.delete(10086L, 1L)).thenReturn(true);

        mockMvc.perform(delete("/api/conversations/1"))
                .andExpect(status().isNoContent());

        verify(service).delete(10086L, 1L);
    }

    @Test
    void shouldReturn404WhenDeletingMissingConversation()
            throws Exception {

        when(service.delete(10086L, 999L)).thenReturn(false);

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

        when(service.existsOwned(10086L, 1L))
                .thenReturn(true);

        when(chatMessageService.list(1L))
                .thenReturn(List.of(message));

        mockMvc.perform(get("/api/conversations/1/messages"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].content").value("你好"))
                .andExpect(jsonPath("$[0].role").value("user"));

        verify(service).existsOwned(10086L, 1L);
        verify(chatMessageService).list(1L);
    }

    @Test
    void shouldReturn404WhenConversationDoesNotExist()
            throws Exception {

        when(service.existsOwned(10086L, 999L))
                .thenReturn(false);

        mockMvc.perform(
                get("/api/conversations/999/messages")
        ).andExpect(status().isNotFound());

        verify(service).existsOwned(10086L, 999L);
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

    @Test
    void shouldUseDefaultTitleWhenTitleIsMissing() throws Exception {
        when(service.create(10086L, "新对话"))
                .thenReturn(conversation(1L, "新对话"));

        mockMvc.perform(post("/api/conversations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.title").value("新对话"));

        verify(service).create(10086L, "新对话");
    }

    @Test
    void shouldUseDefaultTitleWhenTitleIsBlank() throws Exception {
        when(service.create(10086L, "新对话"))
                .thenReturn(conversation(1L, "新对话"));

        mockMvc.perform(post("/api/conversations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"title":"   "}
                            """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("新对话"));

        verify(service).create(10086L, "新对话");
    }

    @Test
    void shouldUseDefaultTitleWhenTitleIsNull() throws Exception {
        when(service.create(10086L, "新对话"))
                .thenReturn(conversation(1L, "新对话"));

        mockMvc.perform(post("/api/conversations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"title":null}
                            """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("新对话"));

        verify(service).create(10086L, "新对话");
    }

    @Test
    void shouldRejectTitleLongerThan255Characters() throws Exception {
        String title = "a".repeat(256);

        mockMvc.perform(post("/api/conversations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"title":"%s"}
                            """.formatted(title)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message")
                        .value("title: 会话标题不能超过 255 个字符"));

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectMissingRequestBody() throws Exception {
        mockMvc.perform(post("/api/conversations")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message")
                        .value("请求体缺失或 JSON 格式不正确"));

        verifyNoInteractions(service);
    }

    @Test
    void shouldRejectNonPositiveConversationId() throws Exception {
        mockMvc.perform(delete("/api/conversations/0"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void shouldRenameToDefaultTitleWhenTitleIsBlank() throws Exception {
        when(service.rename(10086L, 1L, "新对话"))
                .thenReturn(true);

        mockMvc.perform(patch("/api/conversations/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"title":"   "}
                            """))
                .andExpect(status().isNoContent());

        verify(service).rename(10086L, 1L, "新对话");
    }
}
