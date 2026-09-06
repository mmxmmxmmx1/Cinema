package com.example.cinema.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@DisplayName("MySQL 維運腳本")
class MaintenanceScriptsTest {

    private final Path projectRoot = Path.of("").toAbsolutePath();

    @TempDir
    Path tempDir;

    private Path fakeBin;
    private Path capturedArgs;
    private Path capturedInput;

    @BeforeEach
    void prepareFakeClients() throws IOException {
        fakeBin = Files.createDirectories(tempDir.resolve("bin"));
        capturedArgs = tempDir.resolve("mysql-args.txt");
        capturedInput = tempDir.resolve("mysql-input.sql");
        writeExecutable(
                fakeBin.resolve("mysqldump"),
                "#!/usr/bin/env bash\nprintf '%s\\n' 'CREATE TABLE backup_probe (id INT);'\n");
        writeExecutable(
                fakeBin.resolve("mysql"),
                "#!/usr/bin/env bash\nprintf '%s\\n' \"$@\" > \"$CAPTURE_ARGS\"\n"
                        + "cat > \"$CAPTURE_INPUT\"\n");
    }

    @Test
    @DisplayName("預設相對目錄產生的備份應通過還原 checksum 驗證")
    void backupChecksumShouldBePortableForRestore() throws Exception {
        ProcessResult backup = runScript(
                "scripts/mysql-backup.sh",
                Map.of(
                        "DB_HOST", "127.0.0.1",
                        "DB_PORT", "3307",
                        "DB_NAME", "cinema_test",
                        "DB_USERNAME", "cinema_user",
                        "DB_PASSWORD", "secret",
                        "BACKUP_DIR", "./backups",
                        "BACKUP_RETENTION_DAYS", "0"));
        assertEquals(0, backup.exitCode(), backup.output());

        Path backupFile;
        try (var files = Files.list(tempDir.resolve("backups"))) {
            backupFile = files.filter(path -> path.getFileName().toString().endsWith(".sql.gz"))
                    .findFirst()
                    .orElseThrow();
        }
        String checksum = Files.readString(Path.of(backupFile + ".sha256"));
        assertTrue(checksum.endsWith("  " + backupFile.getFileName() + System.lineSeparator()));
        assertFalse(checksum.contains("backups/"));

        ProcessResult restore = runScript(
                "scripts/mysql-restore.sh",
                Map.of(
                        "DB_HOST", "127.0.0.1",
                        "DB_PORT", "3307",
                        "DB_NAME", "cinema_restore",
                        "DB_USERNAME", "cinema_user",
                        "DB_PASSWORD", "secret",
                        "CONFIRM_RESTORE", "yes"),
                "./backups/" + backupFile.getFileName());

        assertEquals(0, restore.exitCode(), restore.output());
        assertTrue(restore.output().contains("OK"));
        assertTrue(Files.readString(capturedInput).contains("CREATE TABLE backup_probe"));
    }

    @Test
    @DisplayName("demo 重置應使用 URL 連線資訊且清除配額與 outbox")
    void resetShouldUseParsedConnectionAndClearDependentTables() throws Exception {
        ProcessResult reset = runScript(
                "scripts/reset-dev-demo-data.sh",
                Map.of(
                        "DB_URL", "jdbc:mysql://127.0.0.1:3307/cinema_dev?serverTimezone=Asia/Taipei",
                        "DB_USERNAME", "cinema_user",
                        "DB_PASSWORD", "secret",
                        "CONFIRM_RESET", "yes"));

        assertEquals(0, reset.exitCode(), reset.output());
        List<String> arguments = Files.readAllLines(capturedArgs);
        assertTrue(arguments.contains("--host=127.0.0.1"));
        assertTrue(arguments.contains("--port=3307"));
        assertTrue(arguments.contains("--user=cinema_user"));
        assertTrue(arguments.contains("cinema_dev"));
        assertTrue(arguments.stream().noneMatch(value -> value.contains("secret")));

        String sql = Files.readString(capturedInput);
        assertTrue(sql.contains("TRUNCATE TABLE order_side_effect_outbox"));
        assertTrue(sql.contains("TRUNCATE TABLE member_screening_quota_slots"));
        assertTrue(sql.indexOf("order_side_effect_outbox") < sql.indexOf("member_orders"));
        assertTrue(sql.indexOf("member_screening_quota_slots") < sql.indexOf("member_orders"));
    }

    @Test
    @DisplayName("demo 重置應拒絕未確認、遠端與 production 資料庫")
    void resetShouldRejectUnsafeTargets() throws Exception {
        ProcessResult unconfirmed = runScript(
                "scripts/reset-dev-demo-data.sh",
                Map.of(
                        "DB_URL", "jdbc:mysql://localhost:3306/cinema",
                        "DB_USERNAME", "cinema_user"));
        assertEquals(2, unconfirmed.exitCode());

        ProcessResult remote = runScript(
                "scripts/reset-dev-demo-data.sh",
                Map.of(
                        "DB_URL", "jdbc:mysql://db.example:3306/cinema_dev",
                        "DB_USERNAME", "cinema_user",
                        "CONFIRM_RESET", "yes"));
        assertEquals(2, remote.exitCode());

        ProcessResult production = runScript(
                "scripts/reset-dev-demo-data.sh",
                Map.of(
                        "DB_URL", "jdbc:mysql://localhost:3306/cinema_production",
                        "DB_USERNAME", "cinema_user",
                        "CONFIRM_RESET", "yes"));
        assertEquals(2, production.exitCode());
        assertFalse(Files.exists(capturedArgs));
    }

    private ProcessResult runScript(String relativeScript, Map<String, String> environment, String... arguments)
            throws Exception {
        List<String> command = new ArrayList<>();
        command.add("bash");
        command.add(projectRoot.resolve(relativeScript).toString());
        command.addAll(List.of(arguments));

        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(tempDir.toFile())
                .redirectErrorStream(true);
        builder.environment().put(
                "PATH",
                fakeBin + File.pathSeparator + builder.environment().getOrDefault("PATH", ""));
        builder.environment().put("CAPTURE_ARGS", capturedArgs.toString());
        builder.environment().put("CAPTURE_INPUT", capturedInput.toString());
        builder.environment().putAll(environment);

        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new ProcessResult(process.waitFor(), output);
    }

    private static void writeExecutable(Path path, String content) throws IOException {
        Files.writeString(path, content, StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------"));
    }

    private record ProcessResult(int exitCode, String output) {
    }
}
