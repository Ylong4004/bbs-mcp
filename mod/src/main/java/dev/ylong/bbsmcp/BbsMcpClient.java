package dev.ylong.bbsmcp;

import com.google.gson.JsonObject;
import dev.ylong.bbsmcp.bbs.BbsService;
import mchorse.bbs_mod.api.BBSApi;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.concurrent.CompletableFuture;

public final class BbsMcpClient implements ClientModInitializer {
    public static final Logger LOGGER=LoggerFactory.getLogger("BBS MCP");
    private BridgeServer server;
    private final BbsService bbs=new BbsService();
    private final RenderService render=new RenderService(bbs);
    private boolean editorTestRan;
    public void onInitializeClient() {
        BBSApi.requireVersion("bbs_mcp",2);
        ClientLifecycleEvents.CLIENT_STARTED.register(client->{
            try {
                BridgeConfig config=BridgeConfig.load(FabricLoader.getInstance().getGameDir());
                server=new BridgeServer(config,this::dispatch); server.start();
                LOGGER.info("BBS MCP ready at http://127.0.0.1:{}/api; token stored in {}",config.port(),config.file());
                if(Boolean.getBoolean("bbs.mcp.selftest")) NativeSelfTest.run(bbs);
            }catch(Exception ex){LOGGER.error("BBS MCP failed to start",ex);}
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client->{if(server!=null)server.close();});
        ClientTickEvents.END_CLIENT_TICK.register(client->{
            if(Boolean.getBoolean("bbs.mcp.selftest") && !editorTestRan && client.world!=null && client.player!=null){
                editorTestRan=true;
                try{NativeSelfTest.runEditor(bbs);}catch(Exception ex){LOGGER.error("Native editor self-test failed",ex);}
            }
        });
    }
    private CompletableFuture<JsonObject> dispatch(String method,JsonObject params) {
        CompletableFuture<JsonObject> future=new CompletableFuture<>();
        MinecraftClient.getInstance().execute(()->{
            if(future.isDone())return; // Timed out requests never run later from the client queue.
            try {
                if(render.isCapturing() && !method.equals("status"))throw new IllegalStateException("截图期间暂不接受其他工程操作");
                if(method.equals("render.capture"))render.capture(params,future);
                else future.complete(bbs.dispatch(method,params));
            }catch(Exception ex){future.completeExceptionally(ex);}
        });
        return future;
    }
}
