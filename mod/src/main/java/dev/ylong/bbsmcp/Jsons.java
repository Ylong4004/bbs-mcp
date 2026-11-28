package dev.ylong.bbsmcp;

import com.google.gson.*;
import mchorse.bbs_mod.data.DataToString;
import mchorse.bbs_mod.data.types.BaseType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class Jsons {
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    public static JsonObject obj(Object... pairs) {
        JsonObject result = new JsonObject();
        for (int i = 0; i < pairs.length; i += 2) result.add((String) pairs[i], GSON.toJsonTree(pairs[i + 1]));
        return result;
    }
    public static String str(JsonObject p, String name) {
        if (!p.has(name) || !p.get(name).isJsonPrimitive() || !p.getAsJsonPrimitive(name).isString())
            throw new IllegalArgumentException("缺少字符串参数: " + name);
        return p.get(name).getAsString();
    }
    public static String str(JsonObject p, String name, String fallback) { return p.has(name) ? str(p, name) : fallback; }
    public static double num(JsonObject p, String name, double fallback) {
        if (!p.has(name)) return fallback;
        if (!p.get(name).isJsonPrimitive() || !p.getAsJsonPrimitive(name).isNumber())
            throw new IllegalArgumentException("需要数值: " + name);
        double n = p.get(name).getAsDouble();
        if (!Double.isFinite(n)) throw new IllegalArgumentException("需要有限数值: " + name);
        return n;
    }
    public static JsonElement json(BaseType data) {
        return data == null ? JsonNull.INSTANCE : JsonParser.parseString(DataToString.toString(data, true));
    }
    public static BaseType data(JsonElement value) {
        finite(value);
        BaseType result = DataToString.fromString(GSON.toJson(value));
        if (result == null) throw new IllegalArgumentException("无效 BBS 数据");
        return result;
    }
    public static void finite(JsonElement value) {
        if (value == null || value.isJsonNull()) throw new IllegalArgumentException("不允许 null 动画数据");
        if (value.isJsonObject()) value.getAsJsonObject().entrySet().forEach(e -> finite(e.getValue()));
        else if (value.isJsonArray()) value.getAsJsonArray().forEach(Jsons::finite);
        else if (value.getAsJsonPrimitive().isNumber() && !Double.isFinite(value.getAsDouble()))
            throw new IllegalArgumentException("不允许 NaN 或 Infinity");
    }
    public static String hash(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))); }
        catch (Exception e) { throw new IllegalStateException(e); }
    }
    private Jsons() {}
}
