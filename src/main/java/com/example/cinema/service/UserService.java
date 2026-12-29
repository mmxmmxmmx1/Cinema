package com.example.cinema.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Collection;
import java.util.Base64;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.cinema.config.AppClock;
import com.example.cinema.dao.UserDao;
import com.example.cinema.exception.UserRegistrationException;
import com.example.cinema.exception.ServiceUnavailableException;
import com.example.cinema.model.User;
import com.example.cinema.model.User.UserType;

/**
 * 用戶服務，處理用戶註冊、認證和個人資料管理
 */
@Service
public class UserService {
    private static final Logger logger = LoggerFactory.getLogger(UserService.class);
    private static final Pattern ACCOUNT_PATTERN = Pattern.compile("^[A-Za-z0-9]+$");
    private static final Pattern PASSWORD_HAS_LETTER = Pattern.compile(".*[A-Za-z].*");
    private static final Pattern PASSWORD_HAS_DIGIT = Pattern.compile(".*\\d.*");
    private static final int MIN_PASSWORD_LENGTH = 6;
    private static final int MAX_PASSWORD_LENGTH = 100;
    private static final int RESET_TOKEN_EXPIRE_MINUTES = 15;
    private static final int RESET_TOKEN_BYTES = 32;
    private static final SecureRandom RESET_TOKEN_RANDOM = new SecureRandom();

    private final UserDao userDao;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;
    private volatile Boolean resetTokenStoreEnabled;
    @org.springframework.beans.factory.annotation.Value("${app.security.persistence-fail-closed:false}")
    private boolean resetTokenPersistenceFailClosed;
    private final Map<String, PasswordResetToken> memberResetTokens = new ConcurrentHashMap<>();

    public UserService(UserDao userDao, PasswordEncoder passwordEncoder, JdbcTemplate jdbcTemplate) {
        this.userDao = userDao;
        this.passwordEncoder = passwordEncoder;
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 註冊新用戶
     * 
     * @param username 用戶名
     * @param rawPassword 明文密碼
     * @param userType 用戶類型
     * @param asAdmin 是否為管理員
     * @return 用戶ID
     * @throws UserRegistrationException 當註冊失敗時拋出
     */
    public Long registerUser(
            String username,
            String rawPassword,
            UserType userType,
            boolean asAdmin) {

        String safeUsername = normalizeUsername(username);
        validateAccountName(safeUsername);
        validatePassword(rawPassword);

        logger.info("開始註冊用戶: {}", safeUsername);
        try {
            UserType effectiveType = (userType == null) ? UserType.MEMBER : userType;
            String hash = passwordEncoder.encode(rawPassword);
            Long userId = userDao.createUser(safeUsername, hash, effectiveType);

            // This project models employee roles via employee.role_id -> roles.code.
            // Member logins use the MEMBER role implicitly (see UserDao.MemberMapper).
            if (effectiveType == UserType.EMPLOYEE && asAdmin) {
                userDao.assignRole(userId, "ADMIN");
                logger.info("已為用戶 {} 分配管理員權限", safeUsername);
            } else if (effectiveType == UserType.MEMBER && asAdmin) {
                logger.warn("忽略 member 註冊的 asAdmin=true：管理/IT/主管身分需建立員工帳號。");
            }
            
            logger.info("用戶註冊成功，用戶ID: {}", userId);
            return userId;
            
        } catch (DuplicateKeyException e) {
            String errorMsg = String.format("用戶名 %s 已存在", safeUsername);
            logger.warn(errorMsg);
            throw new UserRegistrationException(errorMsg, e);
        } catch (Exception e) {
            String errorMsg = String.format("註冊用戶 %s 時發生錯誤", safeUsername);
            logger.error(errorMsg, e);
            throw new UserRegistrationException(errorMsg, e);
        }
    }

    /**
     * 註冊新員工
     * 
     * @param username 員工用戶名
     * @param rawPassword 明文密碼
     * @return 員工用戶ID
     * @throws UserRegistrationException 當註冊失敗時拋出
     */
    public Long registerEmployee(
            String username,
            String rawPassword) {

        String safeUsername = normalizeUsername(username);
        validateAccountName(safeUsername);
        validatePassword(rawPassword);

        logger.info("開始註冊員工: {}", safeUsername);
        try {
            String hash = passwordEncoder.encode(rawPassword);
            Long userId = userDao.createUser(safeUsername, hash, UserType.EMPLOYEE);
            
            logger.info("員工註冊成功，用戶ID: {}", userId);
            return userId;
            
        } catch (DuplicateKeyException e) {
            String errorMsg = String.format("員工用戶名 %s 已存在", safeUsername);
            logger.warn(errorMsg);
            throw new UserRegistrationException(errorMsg, e);
        } catch (Exception e) {
            String errorMsg = String.format("註冊員工 %s 時發生錯誤", safeUsername);
            logger.error(errorMsg, e);
            throw new UserRegistrationException(errorMsg, e);
        }
    }

    @Transactional
    public String issueMemberPasswordResetToken(String username) {
        String safeUsername = normalizeUsername(username);
        validateAccountName(safeUsername);

        User member = userDao.findMemberByUsername(safeUsername).orElse(null);
        if (member == null) {
            // Do not reveal whether account exists to avoid user enumeration.
            return null;
        }
        if (!userDao.lockMemberById(member.getId())) {
            return null;
        }
        cleanupExpiredResetTokens();

        String token = generateResetToken();
        Instant now = AppClock.nowInstant();
        Instant expiresAt = now.plus(RESET_TOKEN_EXPIRE_MINUTES, ChronoUnit.MINUTES);
        if (isResetTokenStoreEnabled()) {
            // Invalidate previous active tokens for this member to enforce single active token.
            jdbcTemplate.update(
                    "UPDATE member_password_reset_tokens SET used_at = ? WHERE member_id = ? AND used_at IS NULL",
                    java.sql.Timestamp.from(now), member.getId());
            token = insertResetTokenWithRetry(member.getId(), token, expiresAt);
        } else {
            if (resetTokenPersistenceFailClosed) {
                throw new ServiceUnavailableException("密碼重設服務暫時無法使用，請稍後再試。");
            }
            memberResetTokens.entrySet()
                    .removeIf(entry -> safeUsername.equalsIgnoreCase(entry.getValue().username()));
            memberResetTokens.put(hashResetToken(token), new PasswordResetToken(safeUsername, expiresAt));
        }
        return token;
    }

    @Transactional
    public void resetMemberPasswordWithToken(String username, String token, String newPassword) {
        String safeUsername = normalizeUsername(username);
        validateAccountName(safeUsername);
        validatePassword(newPassword);

        String safeToken = normalizeResetToken(token);
        if (safeToken.isBlank()) {
            throw new UserRegistrationException("重設碼不可為空");
        }

        cleanupExpiredResetTokens();
        Long memberId = null;
        if (isResetTokenStoreEnabled()) {
            User member = userDao.findMemberByUsername(safeUsername).orElse(null);
            if (member == null) {
                throw invalidResetToken();
            }
            if (!userDao.lockMemberById(member.getId())) {
                throw invalidResetToken();
            }
            memberId = member.getId();
            Instant now = AppClock.nowInstant();
            Long tokenMemberId = jdbcTemplate.query(
                    "SELECT member_id FROM member_password_reset_tokens " +
                            "WHERE token = ? AND used_at IS NULL AND expires_at >= ?",
                    ps -> {
                        ps.setString(1, hashResetToken(safeToken));
                        ps.setTimestamp(2, java.sql.Timestamp.from(now));
                    },
                    rs -> rs.next() ? rs.getLong("member_id") : null);
            if (tokenMemberId == null || tokenMemberId.longValue() != member.getId()) {
                throw invalidResetToken();
            }
            int consumed = jdbcTemplate.update(
                    "UPDATE member_password_reset_tokens SET used_at = ? " +
                            "WHERE token = ? AND used_at IS NULL AND expires_at >= ?",
                    java.sql.Timestamp.from(now),
                    hashResetToken(safeToken),
                    java.sql.Timestamp.from(now));
            if (consumed <= 0) {
                throw invalidResetToken();
            }
        } else {
            if (resetTokenPersistenceFailClosed) {
                throw new ServiceUnavailableException("密碼重設服務暫時無法使用，請稍後再試。");
            }
            String tokenHash = hashResetToken(safeToken);
            PasswordResetToken resetToken = memberResetTokens.get(tokenHash);
            Instant now = AppClock.nowInstant();
            if (resetToken == null || resetToken.expiresAt().isBefore(now)
                    || !safeUsername.equalsIgnoreCase(resetToken.username())) {
                throw invalidResetToken();
            }
            memberResetTokens.remove(tokenHash);
        }

        updateMemberPassword(safeUsername, newPassword);
        revokeMemberResetTokens(memberId, safeUsername);
    }

    @Transactional
    public void changeMemberPassword(String username, String currentPassword, String newPassword) {
        String safeUsername = normalizeUsername(username);
        validateAccountName(safeUsername);
        validatePassword(newPassword);

        if (currentPassword == null || currentPassword.isBlank()) {
            throw new UserRegistrationException("目前密碼不可為空");
        }

        User member = userDao.findMemberByUsername(safeUsername)
                .orElseThrow(() -> new UserRegistrationException("找不到會員帳號"));
        if (!userDao.lockMemberById(member.getId())) {
            throw new UserRegistrationException("找不到會員帳號");
        }

        if (!passwordEncoder.matches(currentPassword, member.getPassword())) {
            throw new UserRegistrationException("目前密碼不正確");
        }
        if (passwordEncoder.matches(newPassword, member.getPassword())) {
            throw new UserRegistrationException("新密碼不可與目前密碼相同");
        }

        updateMemberPassword(safeUsername, newPassword);
        revokeMemberResetTokens(member.getId(), safeUsername);
    }

    private static String normalizeUsername(String username) {
        return username == null ? "" : username.trim();
    }

    private static void validateAccountName(String username) {
        if (username.isBlank()) {
            throw new UserRegistrationException("用戶名不可為空");
        }
        if (username.length() > 100) {
            throw new UserRegistrationException("用戶名長度不可超過 100");
        }
        if (!ACCOUNT_PATTERN.matcher(username).matches()) {
            throw new UserRegistrationException("用戶名只能使用英文與數字");
        }
    }

    private static void validatePassword(String password) {
        if (password == null || password.isBlank()) {
            throw new UserRegistrationException("密碼不可為空");
        }
        // Keep raw input for validation so leading/trailing whitespace cannot bypass checks.
        String safe = password;
        if (safe.length() < MIN_PASSWORD_LENGTH) {
            throw new UserRegistrationException("密碼長度至少 " + MIN_PASSWORD_LENGTH + " 碼");
        }
        if (safe.length() > MAX_PASSWORD_LENGTH) {
            throw new UserRegistrationException("密碼長度不可超過 " + MAX_PASSWORD_LENGTH + " 碼");
        }
        if (safe.chars().anyMatch(Character::isWhitespace)) {
            throw new UserRegistrationException("密碼不可包含空白字元");
        }
        if (!PASSWORD_HAS_LETTER.matcher(safe).matches() || !PASSWORD_HAS_DIGIT.matcher(safe).matches()) {
            throw new UserRegistrationException("密碼需同時包含英文與數字");
        }
    }

    private void updateMemberPassword(String username, String newPassword) {
        String hash = passwordEncoder.encode(newPassword);
        int updated = jdbcTemplate.update(
                "UPDATE members SET password = ?, credential_version = credential_version + 1 WHERE nickname = ?",
                hash,
                username);
        if (updated <= 0) {
            throw new UserRegistrationException("密碼更新失敗，找不到會員帳號");
        }
    }

    private static String generateResetToken() {
        byte[] bytes = new byte[RESET_TOKEN_BYTES];
        RESET_TOKEN_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String normalizeResetToken(String token) {
        return token == null ? "" : token.trim();
    }

    private static String hashResetToken(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }

    private static UserRegistrationException invalidResetToken() {
        return new UserRegistrationException("帳號或重設碼無效，或重設碼已過期");
    }

    private void cleanupExpiredResetTokens() {
        Instant now = AppClock.nowInstant();
        if (isResetTokenStoreEnabled()) {
            // Keep table lean and avoid stale tokens piling up.
            jdbcTemplate.update(
                    "DELETE FROM member_password_reset_tokens " +
                            "WHERE expires_at < ? OR used_at IS NOT NULL",
                    java.sql.Timestamp.from(now));
        }
        memberResetTokens.entrySet()
                .removeIf(entry -> entry.getValue().expiresAt().isBefore(now));
    }

    private String insertResetTokenWithRetry(long memberId, String token, Instant expiresAt) {
        final int maxAttempts = 3;
        String current = token;
        for (int i = 0; i < maxAttempts; i++) {
            try {
                jdbcTemplate.update(
                        "INSERT INTO member_password_reset_tokens (token, member_id, expires_at) VALUES (?, ?, ?)",
                        hashResetToken(current),
                        memberId,
                        java.sql.Timestamp.from(expiresAt));
                return current;
            } catch (DuplicateKeyException ex) {
                current = generateResetToken();
            }
        }
        throw new UserRegistrationException("重設碼建立失敗，請稍後再試。");
    }

    private void revokeMemberResetTokens(Long memberId, String username) {
        if (memberId != null && isResetTokenStoreEnabled()) {
            jdbcTemplate.update(
                    "UPDATE member_password_reset_tokens SET used_at = ? " +
                            "WHERE member_id = ? AND used_at IS NULL",
                    java.sql.Timestamp.from(AppClock.nowInstant()), memberId);
        }
        memberResetTokens.entrySet()
                .removeIf(entry -> username.equalsIgnoreCase(entry.getValue().username()));
    }

    private boolean isResetTokenStoreEnabled() {
        Boolean cached = resetTokenStoreEnabled;
        if (Boolean.TRUE.equals(cached)) {
            return true;
        }
        try {
            Integer probe = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM member_password_reset_tokens WHERE 1 = 0",
                    Integer.class);
            if (probe == null) {
                if (resetTokenPersistenceFailClosed) {
                    throw new ServiceUnavailableException("密碼重設服務暫時無法使用，請稍後再試。");
                }
                resetTokenStoreEnabled = Boolean.FALSE;
                return false;
            }
            resetTokenStoreEnabled = Boolean.TRUE;
        } catch (DataAccessException ex) {
            if (resetTokenPersistenceFailClosed) {
                throw new ServiceUnavailableException("密碼重設服務暫時無法使用，請稍後再試。", ex);
            }
            resetTokenStoreEnabled = Boolean.FALSE;
        }
        return resetTokenStoreEnabled.booleanValue();
    }

    /**
     * 合併訪客的觀看清單到用戶帳號
     * 
     * @param username 目標用戶名
     * @param movieIds 要合併的電影ID集合
     */
    @Transactional
    public void mergeGuestWatchlistIntoUser(
            String username,
            Collection<String> movieIds) {
        
        logger.debug("開始合併觀看清單，用戶: {}", username);
        
        if (movieIds == null || movieIds.isEmpty()) {
            logger.debug("沒有需要合併的電影ID");
            return;
        }
        
        // Watchlists are stored against members.id, so resolve the member record explicitly.
        User user = userDao.findMemberByUsername(username).orElse(null);
        if (user == null) {
            logger.warn("找不到用戶: {}", username);
            return;
        }

        // 去重並過濾空值
        Set<String> deduplicated = movieIds.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .collect(Collectors.toCollection(HashSet::new));
                
        if (deduplicated.isEmpty()) {
            logger.debug("過濾後沒有有效的電影ID");
            return;
        }

        // 獲取用戶現有的觀看清單
        Set<String> existing = new HashSet<>();
        try {
            existing = new HashSet<>(jdbcTemplate.queryForList(
                    "SELECT movie_id FROM user_watchlist WHERE user_id = ?",
                    String.class,
                    user.getId()));
            logger.debug("用戶 {} 現有 {} 部電影在觀看清單中", username, existing.size());
        } catch (DataAccessException ex) {
            logger.error("獲取用戶 {} 的觀看清單時出錯", username, ex);
            return;
        }

        // 合併清單
        int addedCount = 0;
        for (String movieId : deduplicated) {
            if (!existing.contains(movieId)) {
                try {
                    jdbcTemplate.update(
                            "INSERT INTO user_watchlist (user_id, movie_id) VALUES (?, ?)",
                            user.getId(),
                            movieId);
                    addedCount++;
                } catch (DataAccessException e) {
                    logger.warn("無法將電影ID {} 添加到用戶 {} 的觀看清單", movieId, username, e);
                }
            }
        }
        
        logger.info("成功為用戶 {} 添加了 {} 部新電影到觀看清單", username, addedCount);
    
    }

    private record PasswordResetToken(
            String username,
            Instant expiresAt) {
    }
}
