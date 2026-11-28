package dev.ylong.bbsmcp;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.opengl.GlStateManager;
import dev.ylong.bbsmcp.bbs.BbsService;
import mchorse.bbs_mod.client.BBSRendering;
import mchorse.bbs_mod.BBSSettings;
import mchorse.bbs_mod.graphics.PixelPackState;
import mchorse.bbs_mod.graphics.texture.Texture;
import mchorse.bbs_mod.ui.film.UIFilmPanel;
import net.minecraft.client.MinecraftClient;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.*;
import static dev.ylong.bbsmcp.Jsons.*;

/** Reads the same clean export texture as BBS's native screenshot command, after real rendering. */
public final class RenderService {
    private final BbsService bbs;
    private CompletableFuture<JsonObject> active;
    public RenderService(BbsService bbs) { this.bbs=bbs; }
    public boolean isCapturing() { return active!=null; }
    public void capture(JsonObject p, CompletableFuture<JsonObject> future) {
        if (active!=null) throw new IllegalStateException("已有截图请求正在渲染");
        int w=((int)num(p,"width",1280)+1)&~1, h=((int)num(p,"height",720)+1)&~1;
        double frame=num(p,"frame",-1);
        if(w<64 || h<64 || w>4096 || h>4096 || (long)w*h>8_388_608 || frame<0 || frame>10_000_000)
            throw new IllegalArgumentException("截图需要64..4096像素、最多8M像素；frame为0..10000000 tick");
        String id=str(p,"film");
        UIFilmPanel panel=bbs.open(id);
        if(panel.recorder.isExporting())throw new IllegalStateException("BBS正在导出视频，请完成后再截图");
        if(panel.getData().camera.get().isEmpty()) throw new IllegalStateException("工程没有摄像机，请先创建camera.keyframes");
        if(panel.isRunning())panel.togglePlayback();
        panel.setFlight(false);
        panel.getController().setPov(0);
        panel.setCursor((float)frame);
        String revision=BbsService.revision(panel.getData());
        active=future;
        int previousMode=BBSSettings.editorPreviewSizeMode.get();
        int previousWidth=BBSSettings.editorPreviewCustomWidth.get(),previousHeight=BBSSettings.editorPreviewCustomHeight.get();
        future.orTimeout(20,TimeUnit.SECONDS).whenComplete((v,error)->MinecraftClient.getInstance().execute(()-> {
            if(active==future){
                active=null;
                BBSSettings.editorPreviewCustomWidth.set(previousWidth);
                BBSSettings.editorPreviewCustomHeight.set(previousHeight);
                BBSSettings.editorPreviewSizeMode.set(previousMode);
                panel.restorePreviewSize();
            }
        }));
        // The panel can resize itself while opening. Use its native custom-preview settings
        // so a layout pass cannot overwrite the requested export resolution midway through capture.
        BBSSettings.editorPreviewCustomWidth.set(w);
        BBSSettings.editorPreviewCustomHeight.set(h);
        BBSSettings.editorPreviewSizeMode.set(1);
        BBSRendering.setCustomSize(true,w,h);
        // Two completed export frames allow seek/evaluation and a resized framebuffer to settle.
        awaitFrame(panel,id,(float)frame,w,h,revision,future,2);
    }
    private void awaitFrame(UIFilmPanel panel,String id,float frame,int w,int h,String revision,CompletableFuture<JsonObject> future,int remaining) {
        BBSRendering.scheduleAfterNextExportFrame(()-> {
            if(future.isDone())return;
            try {
                if(bbs.currentPanel()!=panel || panel.getData()==null || !panel.getData().getId().equals(id)
                    || panel.isRunning() || Math.abs(panel.getCursor(0)-frame)>0.001 || !revision.equals(BbsService.revision(panel.getData())))
                    throw new IllegalStateException("capture_conflict: 截图期间工程或时间轴发生变化");
                if(remaining>1){ awaitFrame(panel,id,frame,w,h,revision,future,remaining-1); return; }
                Texture texture=BBSRendering.getTexture();
                if(texture.width!=w || texture.height!=h)throw new IllegalStateException("BBS渲染分辨率不匹配");
                byte[] png=read(texture,w,h);
                Path folder=FabricLoader.getInstance().getGameDir().resolve("config/bbs-mcp/renders"); Files.createDirectories(folder);
                Path file=folder.resolve(UUID.randomUUID()+".png"); Files.write(file,png,StandardOpenOption.CREATE_NEW);
                future.complete(obj("film",id,"frame",frame,"revision",revision,"width",w,"height",h,"mime_type","image/png","file",file.toString(),"png_base64",Base64.getEncoder().encodeToString(png)));
            }catch(Exception ex){future.completeExceptionally(ex);}
        });
    }
    private static byte[] read(Texture texture,int w,int h)throws Exception {
        ByteBuffer bytes=MemoryUtil.memAlloc(w*h*4);
        int previous=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            GlStateManager._bindTexture(texture.id);
            try(PixelPackState pack=PixelPackState.push()) { GL11.glGetTexImage(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,bytes); }
            BufferedImage image=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
            int[] pixels=new int[w*h];
            for(int y=0;y<h;y++)for(int x=0;x<w;x++){
                int i=(y*w+x)*4;
                pixels[(h-1-y)*w+x]=((bytes.get(i)&255)<<16)|((bytes.get(i+1)&255)<<8)|(bytes.get(i+2)&255);
            }
            image.setRGB(0,0,w,h,pixels,0,w);
            ByteArrayOutputStream out=new ByteArrayOutputStream(); ImageIO.write(image,"PNG",out); return out.toByteArray();
        }finally{GlStateManager._bindTexture(previous);MemoryUtil.memFree(bytes);}
    }
}
