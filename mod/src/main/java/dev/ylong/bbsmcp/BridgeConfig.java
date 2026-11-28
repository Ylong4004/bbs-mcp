package dev.ylong.bbsmcp;

import com.google.gson.JsonObject;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.HexFormat;

public record BridgeConfig(int port, String token, Path file) {
    public static BridgeConfig load(Path gameDir) throws Exception {
        Path file = gameDir.resolve("config/bbs-mcp.json");
        Files.createDirectories(file.getParent());
        if (!Files.exists(file)) {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            JsonObject config = Jsons.obj("port", 18771, "token", HexFormat.of().formatHex(bytes));
            Files.writeString(file, Jsons.GSON.toJson(config), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        }
        JsonObject config = Jsons.GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), JsonObject.class);
        int port = (int) Jsons.num(config, "port", 18771);
        String token = Jsons.str(config, "token");
        if (port < 1024 || port > 65535 || token.length() < 32) throw new IllegalArgumentException("bbs-mcp.json: port 必须为1024..65535，token至少32字符");
        return new BridgeConfig(port, token, file);
    }
}
