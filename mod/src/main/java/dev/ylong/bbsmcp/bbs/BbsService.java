package dev.ylong.bbsmcp.bbs;

import com.google.gson.*;
import dev.ylong.bbsmcp.Jsons;
import mchorse.bbs_mod.BBSMod;
import mchorse.bbs_mod.BBSModClient;
import mchorse.bbs_mod.actions.ActionState;
import mchorse.bbs_mod.api.BBSApi;
import mchorse.bbs_mod.cubic.ModelInstance;
import mchorse.bbs_mod.cubic.RigBone;
import mchorse.bbs_mod.data.DataToString;
import mchorse.bbs_mod.data.migration.SaveVersion;
import mchorse.bbs_mod.data.types.*;
import mchorse.bbs_mod.film.*;
import mchorse.bbs_mod.film.replays.*;
import mchorse.bbs_mod.film.replays.tracks.*;
import mchorse.bbs_mod.forms.FormUtils;
import mchorse.bbs_mod.forms.forms.*;
import mchorse.bbs_mod.forms.forms.utils.FormBone;
import mchorse.bbs_mod.settings.values.base.*;
import mchorse.bbs_mod.ui.dashboard.UIDashboard;
import mchorse.bbs_mod.ui.film.UIFilmPanel;
import mchorse.bbs_mod.ui.framework.UIScreen;
import mchorse.bbs_mod.network.ClientNetwork;
import mchorse.bbs_mod.camera.clips.overwrite.KeyframeClip;
import mchorse.bbs_mod.utils.interps.Interpolations;
import mchorse.bbs_mod.utils.keyframes.*;
import mchorse.bbs_mod.utils.keyframes.factories.*;
import mchorse.bbs_mod.utils.pose.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import static dev.ylong.bbsmcp.Jsons.*;

/** All methods must run on the Minecraft client thread. BBS 2.7 / Addon API 2 adapter. */
@SuppressWarnings({"rawtypes", "unchecked"})
public final class BbsService {
    private final Map<String, Film> loaded = new HashMap<>();
    private final Map<String, Deque<Change>> undo = new HashMap<>(), redo = new HashMap<>();
    private final LinkedHashMap<String, Receipt> receipts = new LinkedHashMap<>();
    private String scope = "";
    private record Change(MapType before, MapType after, String beforeHash, String afterHash) {}
    private record Receipt(String hash, JsonObject result) {}

    public FilmManager manager() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world != null && !mc.isIntegratedServerRunning()) throw new IllegalStateException("当前版本仅支持单人世界和本地工程；不编辑远程服务器工程");
        FilmManager manager = mc.isIntegratedServerRunning() ? BBSMod.getFilms()
            : new FilmManager(() -> new java.io.File(BBSMod.getAssetsFolder().getParentFile(), "data/films"));
        String key = manager.getFolder().getAbsolutePath();
        if (!scope.equals(key)) { scope = key; loaded.clear(); undo.clear(); redo.clear(); receipts.clear(); }
        return manager;
    }
    public static String validId(String id) {
        if (id.isBlank() || id.length() > 200 || id.contains("\\") || id.contains(":") || id.startsWith("/") || id.endsWith("/"))
            throw new IllegalArgumentException("无效工程ID");
        for (String part : id.split("/", -1)) if (part.isBlank() || part.equals(".") || part.equals("..") || part.endsWith(".") || part.chars().anyMatch(c -> c < 32 || "<>\"|?*".indexOf(c) >= 0))
            throw new IllegalArgumentException("工程ID不可包含路径跳转或Windows保留字符");
        return id;
    }
    public UIFilmPanel currentPanel() {
        UIDashboard d = BBSModClient.getDashboardIfCreated();
        return d == null ? null : d.getPanel(UIFilmPanel.class);
    }
    public Film film(String id) {
        manager(); validId(id);
        UIFilmPanel panel = currentPanel();
        if (panel != null && panel.getData() != null && id.equals(panel.getData().getId())) return panel.getData();
        Film found = loaded.get(id);
        if (found == null) {
            if (!manager().exists(id)) throw new IllegalArgumentException("工程不存在: " + id);
            found = manager().load(id);
            if (found == null) throw new IllegalStateException("BBS无法加载工程（检查格式版本和日志）: " + id);
            loaded.put(id, found);
        }
        return found;
    }
    public static MapType snapshot(Film f) { MapType d = f.toData().asMap(); SaveVersion.stamp(d); return d; }
    public static String revision(Film f) { return revision(snapshot(f)); }
    private static String revision(MapType data) {
        JsonObject j = json(data).getAsJsonObject(); j.remove("time_spent_active");
        return hash(GSON.toJson(j));
    }
    private static Film cloneFilm(Film f) { Film clone = new Film(); clone.fromData(snapshot(f)); clone.setId(f.getId()); return clone; }
    private Path backup(Film f, String reason) throws Exception {
        Path root = FabricLoader.getInstance().getGameDir().resolve("config/bbs-mcp/backups").resolve(hash(scope).substring(0, 16));
        Files.createDirectories(root);
        Path file = root.resolve(Instant.now().toEpochMilli() + "-" + UUID.randomUUID() + ".json");
        Files.writeString(file, GSON.toJson(obj("film", f.getId(), "scope", scope, "reason", reason, "data", json(snapshot(f)))), StandardOpenOption.CREATE_NEW);
        return file;
    }
    private void refresh(Film f) {
        UIFilmPanel panel = currentPanel();
        if (panel != null && panel.getData() == f) {
            panel.cameraEditor.setClips(f.camera);
            panel.replayEditor.setFilm(f);
            panel.fillData();
            panel.getController().createEntities();
            if (MinecraftClient.getInstance().world != null) {
                ClientNetwork.sendSyncData(f.getId(),f.replays);
                panel.notifyServer(ActionState.RESTART);
            }
        }
    }
    private void install(Film live, MapType next) {
        long active = live.timeSpentActive.get();
        BaseValue.edit(live, v -> v.fromData(next));
        live.timeSpentActive.set(active);
        refresh(live);
        UIFilmPanel p = currentPanel();
        if (p != null && p.getData() == live) p.flushUndo();
    }
    private JsonObject mutate(JsonObject p, Consumer<Film> action) throws Exception {
        String id = str(p, "film"); Film live = film(id);
        String request = str(p, "request_id", "");
        String signature = hash(GSON.toJson(p));
        String requestKey = id + ":" + request;
        if (!request.isEmpty() && receipts.containsKey(requestKey)) {
            Receipt receipt = receipts.get(requestKey);
            if (!receipt.hash.equals(signature)) throw new IllegalArgumentException("request_id已用于不同请求");
            return receipt.result.deepCopy();
        }
        String beforeHash = revision(live);
        if (p.has("expected_revision") && !str(p, "expected_revision").equals(beforeHash)) throw new IllegalStateException("revision_conflict: 工程已被手动或其他请求修改");
        Film work = cloneFilm(live);
        action.accept(work); // Entire batch validated on an isolated native Film. No live writes here.
        MapType before = snapshot(live), after = snapshot(work);
        String afterHash = revision(after);
        if (beforeHash.equals(afterHash)) return obj("film", id, "revision", beforeHash, "changed", false);
        Path file = backup(live, "before_edit");
        try { install(live, after); }
        catch (Exception ex) { install(live, before); throw ex; }
        Deque<Change> history = undo.computeIfAbsent(id, k -> new ArrayDeque<>());
        history.push(new Change(before, after, beforeHash, revision(live)));
        while (history.size() > 32) history.removeLast();
        redo.computeIfAbsent(id, k -> new ArrayDeque<>()).clear();
        JsonObject result = obj("film", id, "revision", revision(live), "changed", true, "backup", file.toString(), "undo_depth", history.size());
        if (!request.isEmpty()) {
            receipts.put(requestKey, new Receipt(signature, result.deepCopy()));
            while (receipts.size() > 256) receipts.remove(receipts.keySet().iterator().next());
        }
        return result;
    }
    private static Replay actor(Film f, String id) {
        Replay r = f.replays.getById(id);
        if (r == null) throw new IllegalArgumentException("角色稳定ID不存在: " + id + "；先调用 project.read");
        return r;
    }
    private static Form form(Replay r, String path) {
        Form form = FormUtils.getForm(r.form.get(), path);
        if (form == null) throw new IllegalArgumentException("Form不存在: " + path);
        return form;
    }
    private static ModelInstance model(Form form) {
        if (!(form instanceof ModelForm m)) throw new IllegalArgumentException("此Form不是ModelForm，无法控制模型骨骼");
        // getModel() only queues an asynchronous load and initially returns null.
        // Commands need a concrete skeleton now, so use the same native loader synchronously.
        ModelInstance instance = BBSModClient.getModels().models.get(m.model.get());
        if (instance == null) instance = BBSModClient.getModels().loadModel(m.model.get());
        if (instance == null || instance.model == null) throw new IllegalArgumentException("模型未找到: " + m.model.get());
        return instance;
    }
    private static RigBone bone(Form f, String name) {
        for (RigBone b : model(f).model.getRigBones()) if (b.getBoneName().equals(name)) return b;
        throw new IllegalArgumentException("模型没有骨骼: " + name);
    }
    private static KeyframeChannel channel(Film f, JsonObject edit, boolean create) {
        Replay r = actor(f, str(edit, "actor")); String key = str(edit, "channel");
        BaseValue base = r.keyframes.get(key);
        if (base instanceof KeyframeChannel c) return c;
        TrackId track = TrackId.parse(key);
        if (track == null) throw new IllegalArgumentException("无效轨道: " + key);
        Form target = form(r, track.formPath());
        if (track.is(TrackKind.BONE)) bone(target, track.subject());
        if (create) {
            KeyframeChannel c = r.properties.getOrCreate(r.form.get(), track);
            if (c == null) throw new IllegalArgumentException("此属性不可K帧: " + key);
            return c;
        }
        KeyframeChannel c = r.properties.get(track);
        if (c == null) throw new IllegalArgumentException("轨道不存在: " + key);
        return c;
    }
    private static float tick(JsonObject p, String field) {
        double tick = num(p, field, -1);
        if (tick < 0 || tick > 10_000_000) throw new IllegalArgumentException(field + "须为0..10000000的tick（20 tick/秒）");
        return (float) tick;
    }
    private static void setKey(KeyframeChannel c, JsonObject e) {
        float t = tick(e, "tick");
        String op = str(e, "op", "set");
        if (op.equals("delete")) {
            for (int i = c.getKeyframes().size() - 1; i >= 0; i--) if (c.get(i).getTick() == t) c.remove(i);
            return;
        }
        if (!op.equals("set")) throw new IllegalArgumentException("op需要set/delete");
        JsonElement value = e.get("value"); finite(value);
        IKeyframeFactory factory = c.getFactory();
        if ((factory == KeyframeFactories.POSE_TRANSFORM || factory == KeyframeFactories.TRANSFORM || factory == KeyframeFactories.ANCHOR || factory == KeyframeFactories.IK)
            && !value.isJsonObject()) throw new IllegalArgumentException("此轨道需要对象value");
        if ((factory == KeyframeFactories.DOUBLE || factory == KeyframeFactories.FLOAT || factory == KeyframeFactories.INTEGER)
            && (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())) throw new IllegalArgumentException("数值轨道需要数值value");
        Object decoded;
        if (factory == KeyframeFactories.POSE_TRANSFORM && value.isJsonObject() && (value.getAsJsonObject().has("rotate") || value.getAsJsonObject().has("translate") || value.getAsJsonObject().has("scale"))) {
            JsonObject v = value.getAsJsonObject(); PoseTransform transform = new PoseTransform();
            vector(v, "translate", transform.translate, false); vector(v, "rotate", transform.rotate, true); vector(v, "scale", transform.scale, false);
            decoded = transform;
        } else decoded = factory.fromData(data(value));
        if (decoded == null) throw new IllegalArgumentException("value不能被BBS轨道工厂解析");
        Keyframe key = c.get(c.insert(t, decoded));
        if (e.has("interp")) {
            String interp = str(e, "interp");
            if (!Interpolations.MAP.containsKey(interp)) throw new IllegalArgumentException("无效插值: " + interp);
            key.getInterpolation().setInterp(Interpolations.MAP.get(interp));
        }
        if (e.has("handles")) {
            JsonObject h = e.getAsJsonObject("handles");
            key.lx = (float) num(h, "lx", 5); key.ly = (float) num(h, "ly", 0);
            key.rx = (float) num(h, "rx", 5); key.ry = (float) num(h, "ry", 0);
        }
    }
    /** O(n log n) per channel: sort and notify once, rather than repeatedly using BBS insert's linear scan. */
    private static void batch(Film f, JsonArray edits) {
        if(edits==null || edits.isEmpty() || edits.size()>20000)throw new IllegalArgumentException("edits需要1..20000条");
        Map<KeyframeChannel, TreeMap<Float, Keyframe>> pending=new LinkedHashMap<>();
        int index=0;
        for(JsonElement item:edits) {
            try {
                JsonObject e=item.getAsJsonObject();
                KeyframeChannel c=channel(f,e,!str(e,"op","set").equals("delete"));
                TreeMap<Float,Keyframe> frames=pending.computeIfAbsent(c,k->{
                    TreeMap<Float,Keyframe> map=new TreeMap<>();
                    for(Object key:c.getKeyframes()){Keyframe frame=(Keyframe)key;map.put(frame.getTick(),frame);}
                    return map;
                });
                float t=c.getSourceTick(tick(e,"tick"));
                if(str(e,"op","set").equals("delete")){frames.remove(t);}
                else {
                    KeyframeChannel scratch=new KeyframeChannel("scratch",c.getFactory());
                    Keyframe previous=frames.get(t);
                    if(previous!=null){scratch.insert(t,c.getFactory().copy(previous.getValue()));scratch.get(0).copy(previous);}
                    JsonObject mapped=e.deepCopy();mapped.addProperty("tick",t);
                    setKey(scratch,mapped);frames.put(t,scratch.get(0));
                }
            }catch(Exception ex){throw new IllegalArgumentException("edits["+index+"]: "+ex.getMessage(),ex);}
            index++;
        }
        for(var entry:pending.entrySet()) {
            MapType saved=entry.getKey().toData().asMap();ListType frames=new ListType();
            for(Keyframe frame:entry.getValue().values())frames.add(frame.toData());
            saved.put("keyframes",frames);entry.getKey().fromData(saved);
        }
    }
    private static void vector(JsonObject p, String name, org.joml.Vector3f target, boolean degrees) {
        if (!p.has(name)) return;
        JsonArray a = p.getAsJsonArray(name);
        if (a.size() != 3) throw new IllegalArgumentException(name + "需要3个数");
        finite(a);
        float factor = degrees ? (float) (Math.PI / 180.0) : 1;
        target.set(a.get(0).getAsFloat() * factor, a.get(1).getAsFloat() * factor, a.get(2).getAsFloat() * factor);
        if (!target.isFinite()) throw new IllegalArgumentException(name + "超出浮点数范围");
    }
    public UIFilmPanel open(String id) {
        if (MinecraftClient.getInstance().world == null) throw new IllegalStateException("渲染/打开编辑器需要先进入单人世界");
        Film f = film(id);
        UIDashboard d = BBSModClient.getDashboard();
        UIFilmPanel p = d.getPanel(UIFilmPanel.class);
        if (p.getData() != f) { if (p.getData() != null) p.saveOpen(); p.fill(f); }
        if (d.getPanels().panel != p) d.setPanel(p);
        if (UIScreen.getCurrentMenu() != d) UIScreen.open(d);
        return p;
    }
    public JsonObject dispatch(String method, JsonObject p) throws Exception {
        switch (method) {
            case "status": {
                MinecraftClient mc = MinecraftClient.getInstance();
                return obj("name", "BBS MCP", "version", "0.1.0", "bbs", BBSApi.getModVersion(), "addon_api", BBSApi.VERSION,
                    "world_loaded", mc.world != null, "singleplayer", mc.isIntegratedServerRunning(), "irlights", FabricLoader.getInstance().isModLoaded("irlite"),
                    "time_unit", "tick", "ticks_per_second", 20, "rotation_input", "degrees (rotate); native r uses radians",
                    "methods", List.of("project.list","project.read","project.create","project.open","project.save","project.backup","project.export","project.import","project.undo","project.redo","actor.create","actor.delete","model.list","model.bones","properties.list","properties.set","rig.ik","timeline.read","timeline.sample","timeline.seek","keyframes.batch","animation.loop","camera.keyframes","render.capture"));
            }
            case "project.list": return obj("folder", manager().getFolder().toString(), "films", manager().getKeys());
            case "project.create": {
                String id = validId(str(p,"film"));
                if (manager().exists(id) || loaded.containsKey(id)) throw new IllegalArgumentException("工程已存在，拒绝覆盖");
                Film f = new Film(); f.setId(id); f.stampCreationTimeNow(); loaded.put(id, f);
                if (!manager().save(id, snapshot(f))) { loaded.remove(id); throw new IllegalStateException("保存新工程失败"); }
                return obj("film", id, "revision", revision(f));
            }
            case "project.read": {
                Film f = film(str(p,"film"));
                return obj("film",f.getId(),"revision",revision(f),"data",json(snapshot(f)));
            }
            case "project.open": { UIFilmPanel panel = open(str(p,"film")); return obj("film", panel.getData().getId(), "frame", panel.getCursor()); }
            case "project.save": {
                Film f = film(str(p,"film")); Path b = backup(f,"before_save");
                if (!manager().save(f.getId(), snapshot(f))) throw new IllegalStateException("BBS工程保存失败");
                return obj("saved",true,"file",manager().getFile(f.getId()).toString(),"backup",b.toString(),"revision",revision(f));
            }
            case "project.backup": { Film f = film(str(p,"film")); return obj("backup",backup(f,"manual").toString()); }
            case "project.export": { Film f = film(str(p,"film")); return obj("format","bbs-native-json","version",1,"film",f.getId(),"data",json(snapshot(f))); }
            case "project.import": {
                JsonObject d = p.getAsJsonObject("data");
                MapType nativeData = data(d).asMap();
                if (SaveVersion.read(nativeData) > SaveVersion.CURRENT) throw new IllegalArgumentException("不支持较新工程格式");
                return mutate(p, f -> f.fromData(nativeData));
            }
            case "project.undo", "project.redo": {
                Film f = film(str(p,"film")); boolean backwards = method.equals("project.undo");
                Deque<Change> src = (backwards ? undo : redo).computeIfAbsent(f.getId(), k -> new ArrayDeque<>());
                Deque<Change> dst = (backwards ? redo : undo).computeIfAbsent(f.getId(), k -> new ArrayDeque<>());
                if (src.isEmpty()) throw new IllegalArgumentException("没有可撤销/重做的MCP操作");
                Change c = src.peek(); String expected = backwards ? c.afterHash : c.beforeHash;
                if (!revision(f).equals(expected)) throw new IllegalStateException("undo_conflict: 工程在操作后已被修改，保留现有修改");
                backup(f, backwards ? "before_undo" : "before_redo");
                install(f, backwards ? c.before : c.after); src.pop(); dst.push(c);
                return obj("film",f.getId(),"revision",revision(f),"undo_depth",undo.getOrDefault(f.getId(),new ArrayDeque<>()).size());
            }
            case "actor.create": {
                JsonObject out = mutate(p, f -> {
                    Replay r = f.replays.addReplay(); r.label.set(str(p,"label","Actor"));
                    Form form;
                    if (p.has("form")) form = FormUtils.fromData(data(p.get("form")));
                    else { ModelForm m = new ModelForm(); m.model.set(str(p,"model","player/steve")); model(m); form = m; }
                    if (form == null || form instanceof UnknownForm) throw new IllegalArgumentException("BBS未注册此Form类型（灯光请确认IRLights已加载）");
                    r.form.set(form);
                    JsonArray pos = p.has("position") ? p.getAsJsonArray("position") : GSON.toJsonTree(List.of(0,0,0)).getAsJsonArray();
                    if (pos.size()!=3) throw new IllegalArgumentException("position需要3个数"); finite(pos);
                    r.keyframes.x.insert(0,pos.get(0).getAsDouble()); r.keyframes.y.insert(0,pos.get(1).getAsDouble()); r.keyframes.z.insert(0,pos.get(2).getAsDouble());
                });
                out.add("actors", json(film(str(p,"film")).replays.toData())); return out;
            }
            case "actor.delete": return mutate(p,f -> f.replays.remove(actor(f,str(p,"actor"))));
            case "model.list": return obj("models",BBSModClient.getModels().getAvailableKeys());
            case "model.bones": {
                Film f = film(str(p,"film")); Replay r = actor(f,str(p,"actor"));
                Form form = form(r,str(p,"form_path","")); ModelInstance instance = model(form);
                JsonArray bones = new JsonArray();
                for (RigBone b : instance.model.getRigBones()) bones.add(obj("name",b.getBoneName(),"parent",b.getParentBone()==null?null:b.getParentBone().getBoneName(),
                    "rest_translation",List.of(b.getRestTranslation().x,b.getRestTranslation().y,b.getRestTranslation().z),"rotation_storage",b.isRotationInDegrees()?"degrees":"radians"));
                return obj("model",instance.id,"bones",bones,"pose",form instanceof IPosedForm posed?json(posed.getPose().getOriginalValue().toData()):null);
            }
            case "properties.list": {
                Film f=film(str(p,"film")); Replay r=actor(f,str(p,"actor")); JsonArray values=new JsonArray();
                for (String path:FormUtils.collectPropertyPaths(r.form.get())) {
                    BaseValueBasic v=FormUtils.getProperty(r.form.get(),path);
                    if (v!=null) values.add(obj("path",path,"value",json(v.toData()),"keyframable",v instanceof BaseKeyframeFactoryValue));
                }
                return obj("properties",values,"form",json(FormUtils.toData(r.form.get())));
            }
            case "properties.set": return mutate(p,f -> {
                Replay r=actor(f,str(p,"actor")); JsonObject props=p.getAsJsonObject("values");
                for (var e:props.entrySet()) {
                    BaseValueBasic value=FormUtils.getProperty(r.form.get(),e.getKey());
                    if (value==null) throw new IllegalArgumentException("属性不存在: "+e.getKey());
                    value.fromData(data(e.getValue()));
                }
            });
            case "timeline.read": {
                Film f=film(str(p,"film")); Replay r=actor(f,str(p,"actor"));
                return obj("actor",r.getId(),"revision",revision(f),"movement",json(r.keyframes.toData()),"properties",json(r.properties.toData()),"interpolations",Interpolations.MAP.keySet());
            }
            case "timeline.sample": {
                Film f=film(str(p,"film")); JsonObject samples=new JsonObject();
                for(JsonElement item:p.getAsJsonArray("channels")) {
                    JsonObject e=item.getAsJsonObject(); KeyframeChannel c=channel(f,e,false); float t=tick(p,"frame");
                    Object v=c.interpolate(t); samples.add(str(e,"actor")+":"+str(e,"channel"),v==null?JsonNull.INSTANCE:json(c.getFactory().toData(v)));
                }
                return obj("frame",tick(p,"frame"),"revision",revision(f),"samples",samples);
            }
            case "timeline.seek": { UIFilmPanel panel=open(str(p,"film")); if(panel.isRunning()) panel.togglePlayback(); panel.setCursor(tick(p,"frame")); return obj("frame",panel.getCursor(0)); }
            case "keyframes.batch": return mutate(p,f -> batch(f,p.getAsJsonArray("edits")));
            case "rig.ik": return mutate(p,f -> {
                Replay r=actor(f,str(p,"actor"));Form form=form(r,str(p,"form_path",""));
                if(!(form instanceof ModelForm m))throw new IllegalArgumentException("IK需要ModelForm");
                String tip=str(p,"tip"),target=str(p,"target"),pole=str(p,"pole","");
                RigBone tipBone=bone(m,tip);
                if(!target.isEmpty())bone(m,target);
                if(!pole.isEmpty())bone(m,pole);
                if(tip.equals(target))throw new IllegalArgumentException("IK目标不可为tip自身");
                int length=(int)num(p,"chain_length",2);if(length<1 || length>64)throw new IllegalArgumentException("chain_length需要1..64");
                double weight=num(p,"weight",1);if(weight<0 || weight>1)throw new IllegalArgumentException("weight需要0..1");
                FormBone b=m.bones.getOrCreate(tip);b.ikTarget.set(target);b.ikPoleTarget.set(pole);b.ikChainLength.set(length);
                if(p.has("stretch"))b.ikStretch.set(p.get("stretch").getAsBoolean());
                var control=b.ik.getOriginalValue().copy();control.weight=(float)weight;
                if(p.has("enabled"))control.enabled=p.get("enabled").getAsBoolean();
                b.ik.set(control);
            });
            case "animation.loop": return mutate(p,f -> {
                for(JsonElement item:p.getAsJsonArray("channels")) {
                    KeyframeChannel c=channel(f,item.getAsJsonObject(),false);
                    KeyframeLoop loop=new KeyframeLoop(str(p,"loop_id","bbs-mcp-loop"),tick(p,"start"),tick(p,"source_end"),tick(p,"end"));
                    if(!loop.isValid())throw new IllegalArgumentException("循环区间须 start < source_end <= end");
                    c.putLoop(loop);
                }
            });
            case "camera.keyframes": return mutate(p,f -> {
                int index=(int)num(p,"clip",-1); KeyframeClip clip;
                if(index<0){ clip=new KeyframeClip(); clip.layer.set((int)num(p,"layer",8)); clip.title.set("BBS MCP Camera"); f.camera.addClip(clip); }
                else { if(!(f.camera.get(index) instanceof KeyframeClip c))throw new IllegalArgumentException("指定clip不是关键帧摄像机"); clip=c; }
                int duration=(int)num(p,"duration",100);
                if(duration<1 || duration>10000000)throw new IllegalArgumentException("duration超出范围"); clip.duration.set(duration);
                JsonArray edits=p.getAsJsonArray("edits"); if(edits.size()>20000)throw new IllegalArgumentException("摄像机最多20000条关键帧");
                for(JsonElement item:edits){ JsonObject e=item.getAsJsonObject(); BaseValue v=clip.get(str(e,"channel")); if(!(v instanceof KeyframeChannel c))throw new IllegalArgumentException("无效摄像机轨道");setKey(c,e); }
            });
            default: throw new IllegalArgumentException("未知方法: "+method);
        }
    }
}
