
package com.rh.deepseekserver.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rh.deepseekserver.config.SecurityConfig;
import com.rh.deepseekserver.controller.AuthController;
import com.rh.deepseekserver.controller.ConversationController;
import com.rh.deepseekserver.dto.UserResponse;
import com.rh.deepseekserver.entity.AppUser;
import com.rh.deepseekserver.mapper.AppUserMapper;
import com.rh.deepseekserver.mapper.ConversationMapper;
import com.rh.deepseekserver.service.AuthService;
import com.rh.deepseekserver.service.ChatMessageService;
import com.rh.deepseekserver.service.ConversationService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {
        ConversationController.class,
        AuthController.class
})
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtService.class
})
class SecurityIntegrationTest {

    private static final String BASE_URL = "/api/conversations";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private AppUserMapper userMapper;

    @MockitoBean
    private ConversationMapper conversationMapper;

    @MockitoBean
    private ConversationService conversationService;

    @MockitoBean
    private ChatMessageService chatMessageService;

    @MockitoBean
    private AuthService authService;

    private AppUser enabledUser;

    @BeforeEach
    void setUp() {
        enabledUser = new AppUser();
        enabledUser.setId(1L);
        enabledUser.setUsername("testuser");
        enabledUser.setStatus(1);
    }

    private String validToken() {
        return jwtService.generateToken(1L);
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    @Test
    void shouldRejectUnauthenticatedRequest() throws Exception {
        mockMvc.perform(get(BASE_URL))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(conversationService);
    }

    @Test
    void shouldAllowRequestWithValidJwt() throws Exception {
        when(userMapper.findById(1L))
                .thenReturn(enabledUser);

        when(conversationService.list(1L))
                .thenReturn(List.of());

        mockMvc.perform(get(BASE_URL)
                        .header("Authorization", bearer(validToken())))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));

        verify(userMapper).findById(1L);
        verify(conversationService).list(1L);
    }

    @Test
    void shouldRejectInvalidJwt() throws Exception {
        mockMvc.perform(get(BASE_URL)
                        .header("Authorization",
                                "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(conversationService);
    }

    @Test
    void shouldRejectTamperedJwt() throws Exception {
        String token = validToken();

        // 修改签名部分，保证 token 已被篡改
        int lastIndex = token.length() - 1;
        char lastChar = token.charAt(lastIndex);
        char replacement = lastChar == 'A' ? 'B' : 'A';

        String tampered = token.substring(0, lastIndex)
                + replacement;

        mockMvc.perform(get(BASE_URL)
                        .header("Authorization", bearer(tampered)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldRejectDisabledUser() throws Exception {
        enabledUser.setStatus(0);

        when(userMapper.findById(1L))
                .thenReturn(enabledUser);

        mockMvc.perform(get(BASE_URL)
                        .header("Authorization", bearer(validToken())))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(conversationService);
    }

    @Test
    void shouldRejectDeletedUser() throws Exception {
        when(userMapper.findById(1L))
                .thenReturn(null);

        mockMvc.perform(get(BASE_URL)
                        .header("Authorization", bearer(validToken())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldAllowRegisterWithoutJwt() throws Exception {
        when(authService.register(any()))
                .thenReturn(new UserResponse(1L, "testuser"));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "testuser",
                                  "password": "Test@123456"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("testuser"));
    }

    @Test
    void shouldLoginAndReturnJwt() throws Exception {
        when(authService.login(any()))
                .thenReturn(new UserResponse(1L, "testuser"));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "testuser",
                                  "password": "Test@123456"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(1))
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    void shouldRejectProtectedPostWithoutJwt() throws Exception {
        mockMvc.perform(post(BASE_URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"新对话"}
                                """))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(conversationService);
    }
}
