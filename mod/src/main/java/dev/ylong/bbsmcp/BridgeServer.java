package dev.ylong.bbsmcp;

import com.google.gson.*;
import com.sun.net.httpserver.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.*;
import java.util.function.BiFunction;

/** HTTP workers never access Minecraft objects. Dispatcher schedules work onto the render thread. */
public final class BridgeServer implements AutoCloseable {
    private static final int MAX_BODY = 8 * 1024 * 1024;
    private final HttpServer server;
    private final ExecutorService workers = Executors.newFixedThreadPool(4, Thread.ofPlatform().name("bbs-mcp-http-", 0).daemon(true).factory());
    private final BridgeConfig config;
    private final BiFunction<String, JsonObject, CompletableFuture<JsonObject>> dispatch;

    public BridgeServer(BridgeConfig config, BiFunction<String, JsonObject, CompletableFuture<JsonObject>> dispatch) throws Exception {
        this.config = config;
        this.dispatch = dispatch;
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), config.port()), 16);
        server.setExecutor(workers);
        server.createContext("/health", e -> reply(e, 200, Jsons.obj("service", "BBS MCP", "version", "0.1.0")));
        server.createContext("/api", this::handle);
    }
    public void start() { server.start(); }
    private void handle(HttpExchange e) throws java.io.IOException {
        JsonElement id = JsonNull.INSTANCE;
        try {
            if (!"/api".equals(e.getRequestURI().getPath()) || !"POST".equals(e.getRequestMethod())) {
                reply(e, 405, Jsons.obj("error", Jsons.obj("code", "method", "message", "POST /api required"))); return;
            }
            String auth = e.getRequestHeaders().getFirst("Authorization");
            if (e.getRequestHeaders().containsKey("Origin") || auth == null || !MessageDigest.isEqual(
                    auth.getBytes(StandardCharsets.UTF_8), ("Bearer " + config.token()).getBytes(StandardCharsets.UTF_8))) {
                reply(e, 401, Jsons.obj("error", Jsons.obj("code", "unauthorized", "message", "需要本机 Bearer token；浏览器 Origin 不受支持"))); return;
            }
            String type = e.getRequestHeaders().getFirst("Content-Type");
            if (type == null || !type.toLowerCase(java.util.Locale.ROOT).startsWith("application/json"))
                throw new IllegalArgumentException("Content-Type 必须为 application/json");
            byte[] body = e.getRequestBody().readNBytes(MAX_BODY + 1);
            if (body.length > MAX_BODY) { reply(e, 413, Jsons.obj("error", Jsons.obj("code", "too_large", "message", "请求超过8MiB"))); return; }
            JsonObject req = JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
            if (req.has("id")) id = req.get("id");
            String method = Jsons.str(req, "method");
            JsonObject params = req.has("params") ? req.getAsJsonObject("params") : new JsonObject();
            CompletableFuture<JsonObject> task = dispatch.apply(method, params);
            try {
                JsonObject result = task.get(method.equals("render.capture") ? 45 : 30, TimeUnit.SECONDS);
                reply(e, 200, Jsons.obj("id", id, "result", result));
            } catch (TimeoutException ex) {
                task.cancel(false);
                reply(e, 504, Jsons.obj("id", id, "error", Jsons.obj("code", "timeout", "message", "游戏线程或渲染未及时响应；先读取状态再重试")));
            }
        } catch (Exception ex) {
            Throwable cause = ex instanceof ExecutionException && ex.getCause() != null ? ex.getCause() : ex;
            reply(e, 200, Jsons.obj("id", id, "error", Jsons.obj("code", cause instanceof IllegalArgumentException ? "invalid_params" : "operation_failed", "message", String.valueOf(cause.getMessage()))));
        }
    }
    private static void reply(HttpExchange e, int status, JsonObject data) throws java.io.IOException {
        byte[] bytes = Jsons.GSON.toJson(data).getBytes(StandardCharsets.UTF_8);
        e.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        e.getResponseHeaders().set("Cache-Control", "no-store");
        e.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        e.sendResponseHeaders(status, bytes.length);
        try (var out = e.getResponseBody()) { out.write(bytes); }
        finally { e.close(); }
    }
    public void close() { server.stop(0); workers.shutdownNow(); }
}
