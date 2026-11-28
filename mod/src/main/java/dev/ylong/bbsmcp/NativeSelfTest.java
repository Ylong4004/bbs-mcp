package dev.ylong.bbsmcp;

import dev.ylong.bbsmcp.bbs.BbsService;
import com.google.gson.*;
import java.nio.file.*;
import net.fabricmc.loader.api.FabricLoader;
import static dev.ylong.bbsmcp.Jsons.*;

/** Opt-in integration checks executed against the installed BBS runtime; only writes a unique test film. */
public final class NativeSelfTest {
    public static void run(BbsService service)throws Exception {
        String id="bbs_mcp_selftest/"+java.util.UUID.randomUUID();
        JsonArray checks=new JsonArray();
        try {
            service.dispatch("project.create",obj("film",id));
            // Empty actors are intentional here: numeric movement channels do not require GPU model loading.
            JsonObject created=service.dispatch("actor.create",obj("film",id,"label","MCP integration test","form",obj("id","bbs:model","model","player/steve")));
            JsonObject data=service.dispatch("project.read",obj("film",id)).getAsJsonObject("data");
            // Actor ids are read from BBS's live stable list, never guessed from indices.
            String actor=service.film(id).replays.getList().get(0).getId();
            JsonArray edits=new JsonArray();
            edits.add(obj("actor",actor,"channel","x","tick",0,"value",0));
            edits.add(obj("actor",actor,"channel","x","tick",20,"value",10,"interp","linear"));
            service.dispatch("keyframes.batch",obj("film",id,"edits",edits,"request_id","native-test"));
            if(service.film(id).replays.getById(actor).keyframes.x.interpolate(10)!=5D)throw new AssertionError("native interpolation"); checks.add("native_interpolation");
            String revision=BbsService.revision(service.film(id));
            JsonArray bad=edits.deepCopy();bad.add(obj("actor","missing","channel","x","tick",1,"value",8));
            try{service.dispatch("keyframes.batch",obj("film",id,"edits",bad));throw new AssertionError("batch should fail");}catch(IllegalArgumentException expected){}
            if(!revision.equals(BbsService.revision(service.film(id))))throw new AssertionError("batch atomicity");checks.add("batch_atomicity");
            service.dispatch("project.undo",obj("film",id));
            if(service.film(id).replays.getById(actor).keyframes.x.getKeyframes().size()!=1)throw new AssertionError("undo");checks.add("undo");
            service.dispatch("project.redo",obj("film",id));
            if(service.film(id).replays.getById(actor).keyframes.x.interpolate(10)!=5D)throw new AssertionError("redo");checks.add("redo");
            service.film(id).replays.getById(actor).keyframes.x.insert(7,99D);
            try{service.dispatch("project.undo",obj("film",id));throw new AssertionError("conflict should fail");}catch(IllegalStateException expected){}
            checks.add("manual_edit_undo_conflict");
            service.dispatch("project.save",obj("film",id));
            if(service.manager().load(id).replays.getById(actor).keyframes.x.interpolate(7)!=99D)throw new AssertionError("BBS compressed save roundtrip");checks.add("native_save_roundtrip");
            write(obj("passed",true,"film",id,"checks",checks));
            BbsMcpClient.LOGGER.info("BBS MCP native integration checks PASSED: {}",checks);
        }catch(Throwable ex){write(obj("passed",false,"film",id,"checks",checks,"error",ex.toString()));throw new RuntimeException("Native self-test failed",ex);}
    }
    private static void write(JsonObject result)throws Exception {
        Path file=FabricLoader.getInstance().getGameDir().resolve("bbs-mcp-selftest.json");Files.writeString(file,GSON.toJson(result));
    }
    public static void runEditor(BbsService service)throws Exception {
        String id="bbs_mcp_editorcheck/"+java.util.UUID.randomUUID();
        JsonArray checks=new JsonArray();
        try {
            service.dispatch("project.create",obj("film",id));
            service.dispatch("actor.create",obj("film",id,"model","player/steve"));
            String actor=service.film(id).replays.getList().get(0).getId();
            var panel=service.open(id);
            JsonArray edits=new JsonArray();edits.add(obj("actor",actor,"channel","x","tick",20,"value",10));
            service.dispatch("keyframes.batch",obj("film",id,"edits",edits));
            panel.flushUndo();panel.undo();
            if(service.film(id).replays.getById(actor).keyframes.x.getKeyframes().size()!=1)throw new AssertionError("native UI undo did not resolve MCP edit");
            checks.add("native_editor_undo_of_mcp_batch");
            panel.redo();
            if(service.film(id).replays.getById(actor).keyframes.x.interpolate(20)!=10D)throw new AssertionError("native UI redo");
            checks.add("native_editor_redo_of_mcp_batch");
            var channel=service.film(id).replays.getById(actor).keyframes.x;
            channel.insert(7,77D);panel.flushUndo();
            if(panel.getData()!=service.film(id))throw new AssertionError("UI and MCP must edit same Film instance");
            service.dispatch("project.save",obj("film",id));
            if(service.manager().load(id).replays.getById(actor).keyframes.x.interpolate(7)!=77D)throw new AssertionError("manual key edit roundtrip");
            checks.add("native_manual_edit_visible_to_mcp_and_save");
            JsonArray targets=new JsonArray();targets.add(obj("actor",actor,"channel","x"));
            service.dispatch("animation.loop",obj("film",id,"channels",targets,"start",0,"source_end",20,"end",60));
            if(service.film(id).replays.getById(actor).keyframes.x.getLoops().size()!=1)throw new AssertionError("native loop block");
            checks.add("native_loop_block");
            Path file=FabricLoader.getInstance().getGameDir().resolve("bbs-mcp-editor-selftest.json");
            Files.writeString(file,GSON.toJson(obj("passed",true,"film",id,"checks",checks)));
            BbsMcpClient.LOGGER.info("BBS MCP native editor checks PASSED: {}",checks);
        }catch(Throwable ex){
            Path file=FabricLoader.getInstance().getGameDir().resolve("bbs-mcp-editor-selftest.json");
            Files.writeString(file,GSON.toJson(obj("passed",false,"film",id,"checks",checks,"error",ex.toString())));
            throw new RuntimeException(ex);
        }
    }
    private NativeSelfTest(){}
}
