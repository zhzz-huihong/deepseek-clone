package com.rh.deepseekserver.service;

import com.rh.deepseekserver.dto.*;
import com.rh.deepseekserver.entity.AppUser;
import com.rh.deepseekserver.mapper.AppUserMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private final AppUserMapper userMapper;
    private final BCryptPasswordEncoder encoder =
            new BCryptPasswordEncoder();

    public AuthService(AppUserMapper userMapper) {
        this.userMapper = userMapper;
    }

    public UserResponse register(RegisterRequest request) {
        String username = request.username().trim();

        if (userMapper.findByUsername(username) != null) {
            throw new IllegalArgumentException("用户名已存在");
        }

        AppUser user = new AppUser();
        user.setUsername(username);
        user.setPasswordHash(encoder.encode(request.password()));

        userMapper.insert(user);

        return new UserResponse(user.getId(), user.getUsername());
    }

    public UserResponse login(LoginRequest request) {
        AppUser user = userMapper.findByUsername(request.username().trim());

        if (user == null ||
                !encoder.matches(request.password(), user.getPasswordHash()) ||
                !Integer.valueOf(1).equals(user.getStatus())) {
            throw new IllegalArgumentException("用户名或密码错误");
        }

        return new UserResponse(user.getId(), user.getUsername());
    }
}