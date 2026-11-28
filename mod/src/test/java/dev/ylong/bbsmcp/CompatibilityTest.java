package dev.ylong.bbsmcp;

import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class CompatibilityTest {
    @TempDir Path temp;
    @Test void acceptsInstalledBbsVersion()throws Exception {
        String metadata=new String(getClass().getResourceAsStream("/fabric.mod.json").readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        var predicate=VersionPredicate.parse(com.google.gson.JsonParser.parseString(metadata).getAsJsonObject().getAsJsonObject("depends").get("bbs").getAsString());
        assertTrue(predicate.test(Version.parse("2.7-1.21.11")));
        assertFalse(predicate.test(Version.parse("2.6-1.21.11")));
        assertFalse(predicate.test(Version.parse("2.8-1.21.11")));
    }
    @Test void tokenIsStableAcrossRestartAndNotShared()throws Exception {
        BridgeConfig a=BridgeConfig.load(temp.resolve("a"));
        assertEquals(a,BridgeConfig.load(temp.resolve("a")));
        assertNotEquals(a.token(),BridgeConfig.load(temp.resolve("b")).token());
        assertEquals(64,a.token().length());
    }
    @Test void rejectsTraversalIds() {
        assertThrows(IllegalArgumentException.class,()->dev.ylong.bbsmcp.bbs.BbsService.validId("../world"));
        assertThrows(IllegalArgumentException.class,()->dev.ylong.bbsmcp.bbs.BbsService.validId("C:/world"));
        assertEquals("中文/镜头01",dev.ylong.bbsmcp.bbs.BbsService.validId("中文/镜头01"));
    }
}
