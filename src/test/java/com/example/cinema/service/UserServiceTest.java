package com.example.cinema.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.lenient;

import java.time.Instant;
import java.time.LocalDateTime;
import java.sql.Timestamp;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.example.cinema.dao.UserDao;
import com.example.cinema.exception.UserRegistrationException;
import com.example.cinema.model.Role;
import com.example.cinema.model.User;
import com.example.cinema.model.User.UserType;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserDao userDao;
    
    @Mock
    private PasswordEncoder passwordEncoder;
    
    @Mock
    private JdbcTemplate jdbcTemplate;
    
    @InjectMocks
    private UserService userService;
    
    private static final String TEST_USERNAME = "testuser";
    private static final String TEST_PASSWORD = "password123";
    private static final String ENCODED_PASSWORD = "encodedPassword123";
    private static final Long USER_ID = 1L;
    
    private User testUser;
    private Role userRole;
    
    @BeforeEach
    void setUp() {
        // 初始化角色
        userRole = new Role(1L, "ROLE_USER", "一般使用者", "基本用戶角色", 10);
        
        // 初始化測試用戶
        testUser = new User(
            USER_ID,
            TEST_USERNAME,
            "Test",
            "User",
            "test@example.com",
            "1234567890",
            ENCODED_PASSWORD,
            UserType.MEMBER,
            LocalDateTime.now(),
            Arrays.asList(userRole)
        );
        
        // 模擬密碼編碼器（使用 lenient 避免不必要的 stubbing 警告）
        lenient().when(passwordEncoder.encode(anyString())).thenReturn(ENCODED_PASSWORD);
    }
    
    @Test
    void registerUser_Success() {
        // 模擬 UserDao 行為
        when(userDao.createUser(anyString(), anyString(), any(UserType.class))).thenReturn(USER_ID);
        
        // 執行測試
        Long userId = userService.registerUser(TEST_USERNAME, TEST_PASSWORD, UserType.MEMBER, false);
        
        // 驗證結果
        assertNotNull(userId);
        assertEquals(USER_ID, userId);
        
        // 驗證方法調用
        verify(userDao).createUser(eq(TEST_USERNAME), eq(ENCODED_PASSWORD), eq(UserType.MEMBER));
        verify(userDao, never()).assignRole(anyLong(), anyString());
    }
    
    @Test
    void registerUser_WithAdminRole_Success() {
        // 模擬 UserDao 行為
        when(userDao.createUser(anyString(), anyString(), any(UserType.class))).thenReturn(USER_ID);
        
        // 執行測試
        Long userId = userService.registerUser(TEST_USERNAME, TEST_PASSWORD, UserType.MEMBER, true);
        
        // 驗證結果
        assertNotNull(userId);
        
        // member 註冊不會透過 roles/employee.role_id 指派管理權限
        verify(userDao, never()).assignRole(anyLong(), anyString());
    }
    
    @Test
    void registerUser_DuplicateUsername_ThrowsException() {
        // 模擬重複用戶名異常
        when(userDao.createUser(anyString(), anyString(), any(UserType.class)))
            .thenThrow(new DuplicateKeyException("Duplicate username"));
        
        // 驗證是否拋出預期異常
        UserRegistrationException exception = assertThrows(
            UserRegistrationException.class,
            () -> userService.registerUser(TEST_USERNAME, TEST_PASSWORD, UserType.MEMBER, false)
        );
        
        assertTrue(exception.getMessage().contains("已存在"));
    }
    
    @Test
    void mergeGuestWatchlistIntoUser_WithNewMovies_Success() {
        // 模擬用戶查詢
        when(userDao.findMemberByUsername(TEST_USERNAME)).thenReturn(Optional.of(testUser));
        
        // 模擬現有觀看清單（空列表）
        when(jdbcTemplate.queryForList(
            eq("SELECT movie_id FROM user_watchlist WHERE user_id = ?"),
            eq(String.class),
            eq(USER_ID))).thenReturn(Collections.emptyList());
        
        // 執行測試
        Set<String> movieIds = new HashSet<>(Arrays.asList("mv-01", "mv-02", "mv-03"));
        userService.mergeGuestWatchlistIntoUser(TEST_USERNAME, movieIds);
        
        // 驗證插入操作被調用3次
        verify(jdbcTemplate, times(3)).update(
            eq("INSERT INTO user_watchlist (user_id, movie_id) VALUES (?, ?)"),
            eq(USER_ID),
            anyString()
        );
    }
    
    @Test
    void mergeGuestWatchlistIntoUser_WithExistingMovies_NoDuplicates() {
        // 模擬用戶查詢
        when(userDao.findMemberByUsername(TEST_USERNAME)).thenReturn(Optional.of(testUser));
        
        // 模擬現有觀看清單（已包含電影ID 1和2）
        when(jdbcTemplate.queryForList(
            eq("SELECT movie_id FROM user_watchlist WHERE user_id = ?"),
            eq(String.class),
            eq(USER_ID))).thenReturn(Arrays.asList("mv-01", "mv-02"));
        
        // 執行測試（包含重複的電影ID）
        Set<String> movieIds = new HashSet<>(Arrays.asList("mv-01", "mv-02", "mv-03"));
        userService.mergeGuestWatchlistIntoUser(TEST_USERNAME, movieIds);
        
        // 驗證只插入了新的電影ID（3）
        verify(jdbcTemplate, times(1)).update(
            eq("INSERT INTO user_watchlist (user_id, movie_id) VALUES (?, ?)"),
            eq(USER_ID),
            eq("mv-03")
        );
    }

    @Test
    void issueMemberPasswordResetToken_ShouldReturnTokenWhenMemberExists() {
        when(userDao.findMemberByUsername(TEST_USERNAME)).thenReturn(Optional.of(testUser));
        when(userDao.lockMemberById(USER_ID)).thenReturn(true);

        String token = userService.issueMemberPasswordResetToken(TEST_USERNAME);

        assertNotNull(token);
        assertEquals(43, token.length());
        assertTrue(token.matches("[A-Za-z0-9_-]{43}"));
    }

    @Test
    void issueMemberPasswordResetToken_ShouldReturnNullWhenMemberNotExists() {
        when(userDao.findMemberByUsername(TEST_USERNAME)).thenReturn(Optional.empty());

        String token = userService.issueMemberPasswordResetToken(TEST_USERNAME);

        assertNull(token);
    }

    @Test
    void issueMemberPasswordResetToken_ShouldReturnRetriedTokenAfterCollision() {
        when(userDao.findMemberByUsername(TEST_USERNAME)).thenReturn(Optional.of(testUser));
        when(userDao.lockMemberById(USER_ID)).thenReturn(true);
        when(jdbcTemplate.queryForObject(
                contains("SELECT COUNT(*) FROM member_password_reset_tokens"),
                eq(Integer.class)))
                .thenReturn(0);
        List<String> attemptedTokens = new ArrayList<>();
        lenient().doAnswer(invocation -> {
                    String attempted = invocation.getArgument(1, String.class);
                    attemptedTokens.add(attempted);
                    if (attemptedTokens.size() == 1) {
                        throw new DuplicateKeyException("token collision");
                    }
                    return 1;
                })
                .when(jdbcTemplate)
                .update(
                        startsWith("INSERT INTO member_password_reset_tokens"),
                        anyString(),
                        eq(USER_ID),
                        any(Timestamp.class));

        String returned = userService.issueMemberPasswordResetToken(TEST_USERNAME);

        assertEquals(2, attemptedTokens.size());
        assertNotEquals(attemptedTokens.get(0), attemptedTokens.get(1));
        assertEquals(sha256(returned), attemptedTokens.get(1));
    }

    @Test
    void resetMemberPasswordWithToken_ShouldUpdatePassword() {
        when(userDao.findMemberByUsername(TEST_USERNAME)).thenReturn(Optional.of(testUser));
        when(userDao.lockMemberById(USER_ID)).thenReturn(true);
        when(jdbcTemplate.update(
                eq("UPDATE members SET password = ?, credential_version = credential_version + 1 WHERE nickname = ?"),
                anyString(),
                eq(TEST_USERNAME)))
                .thenReturn(1);

        String token = userService.issueMemberPasswordResetToken(TEST_USERNAME);
        userService.resetMemberPasswordWithToken(TEST_USERNAME, token, "newPassword123");

        verify(jdbcTemplate).update(
                eq("UPDATE members SET password = ?, credential_version = credential_version + 1 WHERE nickname = ?"),
                anyString(),
                eq(TEST_USERNAME));
    }

    @Test
    void changeMemberPassword_ShouldValidateCurrentPasswordAndUpdate() {
        when(userDao.findMemberByUsername(TEST_USERNAME)).thenReturn(Optional.of(testUser));
        when(userDao.lockMemberById(USER_ID)).thenReturn(true);
        when(passwordEncoder.matches("password123", ENCODED_PASSWORD)).thenReturn(true);
        when(passwordEncoder.matches("newPassword123", ENCODED_PASSWORD)).thenReturn(false);
        when(jdbcTemplate.update(
                eq("UPDATE members SET password = ?, credential_version = credential_version + 1 WHERE nickname = ?"),
                anyString(),
                eq(TEST_USERNAME)))
                .thenReturn(1);

        userService.changeMemberPassword(TEST_USERNAME, "password123", "newPassword123");

        verify(jdbcTemplate).update(
                eq("UPDATE members SET password = ?, credential_version = credential_version + 1 WHERE nickname = ?"),
                anyString(),
                eq(TEST_USERNAME));
    }

    @Test
    void changeMemberPassword_ShouldRejectWrongCurrentPassword() {
        when(userDao.findMemberByUsername(TEST_USERNAME)).thenReturn(Optional.of(testUser));
        when(userDao.lockMemberById(USER_ID)).thenReturn(true);
        when(passwordEncoder.matches("wrong", ENCODED_PASSWORD)).thenReturn(false);

        UserRegistrationException ex = assertThrows(
                UserRegistrationException.class,
                () -> userService.changeMemberPassword(TEST_USERNAME, "wrong", "newPassword123"));
        assertTrue(ex.getMessage().contains("目前密碼不正確"));
    }

    @Test
    void changeMemberPassword_ShouldRevokeAllActiveResetTokens() {
        when(userDao.findMemberByUsername(TEST_USERNAME)).thenReturn(Optional.of(testUser));
        when(userDao.lockMemberById(USER_ID)).thenReturn(true);
        when(passwordEncoder.matches("password123", ENCODED_PASSWORD)).thenReturn(true);
        when(passwordEncoder.matches("newPassword123", ENCODED_PASSWORD)).thenReturn(false);
        when(jdbcTemplate.queryForObject(
                contains("SELECT COUNT(*) FROM member_password_reset_tokens"),
                eq(Integer.class)))
                .thenReturn(0);
        when(jdbcTemplate.update(
                eq("UPDATE members SET password = ?, credential_version = credential_version + 1 WHERE nickname = ?"),
                anyString(),
                eq(TEST_USERNAME)))
                .thenReturn(1);

        userService.changeMemberPassword(TEST_USERNAME, "password123", "newPassword123");

        verify(jdbcTemplate).update(
                contains("UPDATE member_password_reset_tokens SET used_at"),
                any(Timestamp.class),
                eq(USER_ID));
    }

    private static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }
    
    // ensureBasicRole 已移除：此專案的 member 角色為隱含 MEMBER；employee 角色由 employee.role_id -> roles.code 決定。
}
