package hotreload;

import arc.ApplicationListener;
import arc.Core;
import arc.assets.AssetDescriptor;
import arc.freetype.FreeTypeFontGenerator;
import arc.freetype.FreeTypeFontGenerator.FreeTypeFontParameter;
import arc.graphics.Color;
import arc.graphics.Gl;
import arc.graphics.Pixmap;
import arc.graphics.Texture;
import arc.graphics.Texture.TextureFilter;
import arc.graphics.Texture.TextureWrap;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Font;
import arc.graphics.g2d.GlyphLayout;
import arc.graphics.g2d.TextureRegion;
import arc.scene.ui.layout.Scl;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Disposable;
import arc.util.Log;
import arc.util.Log.LogHandler;
import arc.util.Log.LogLevel;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * The Minecraft-style reload screen: Mindustry logo at the top, a progress bar, the real
 * current loading step and a fading live log below it. Lives on the old mod class loader but
 * only uses shared arc.* classes, so it can draw on top of the fresh game instance while it
 * loads.
 */
public class ReloadOverlay implements ApplicationListener, LogHandler{
    private static final long HOLD_NANOS = Long.getLong("hotreload.overlay.hold", 550L) * 1_000_000L;
    private static final int MAX_LOGS = 16;
    private static final Color accent = Color.valueOf("ffd37f");
    private static final Color barBorder = Color.valueOf("5a5a5a");
    private static final Color barBack = Color.valueOf("1c1c1c");
    private static final Color dark = Color.valueOf("151515");
    private static final Color dirtBase = Color.valueOf("806b55");
    private static final Color dirtDark = Color.valueOf("6b5946");
    private static final Color dirtDarker = Color.valueOf("5a4a39");
    private static final Color dirtLight = Color.valueOf("927b62");
    private static final Color dirtGray = Color.valueOf("7a756a");
    private static final Color logInfoColor = Color.valueOf("dddddd");
    private static final Color logWarnColor = Color.valueOf("ffd37f");
    private static final Color logErrorColor = Color.valueOf("ff6b6b");
    private static final Color logDebugColor = Color.valueOf("9a9a9a");

    private final Object launcher;
    private final Field finishedField;
    private final String title;
    private final Map<String, String> stepLabels = new HashMap<>();
    private final Texture logoTexture;
    private final TextureRegion logoRegion;
    private final Texture backgroundTexture;
    private final TextureRegion backgroundRegion;
    private final FreeTypeFontGenerator fontGenerator;
    private final Font titleFont;
    private final Font stepFont;
    private final Font logFont;
    private final GlyphLayout logLayout = new GlyphLayout();
    private final Color logColor = new Color();
    private final String[] logTexts = new String[MAX_LOGS];
    private final int[] logLevels = new int[MAX_LOGS];
    private final Object logLock = new Object();
    private final LogHandler previousLogger;

    private float progress;
    private int logCount;
    private boolean done;
    private long doneAt;
    private long resumeWaitStart;
    private boolean waitedForResume;
    private boolean removing;
    private boolean disposed;

    public static ReloadOverlay create(Object launcher){
        try{
            return new ReloadOverlay(launcher);
        }catch(Throwable t){
            Log.err("[hotreload] Failed to create reload overlay.", t);
            return null;
        }
    }

    private ReloadOverlay(Object launcher) throws Exception{
        this.launcher = launcher;
        this.finishedField = findField(launcher.getClass(), "finished");
        if(this.finishedField != null){
            this.finishedField.setAccessible(true);
        }

        this.title = text("hotreload.screen.title", "Reloading Mods");
        putStep("waiting", "hotreload.step.waiting", "Preparing to load resources...");
        putStep("contentcreate", "hotreload.step.contentcreate", "Creating base content...");
        putStep("contentinit", "hotreload.step.contentinit", "Initializing content...");
        putStep("mergeui", "hotreload.step.mergeui", "Merging interface resources...");
        putStep("baseparts", "hotreload.step.baseparts", "Loading sector data...");
        putStep("maps", "hotreload.step.maps", "Loading map data...");
        putStep("atlas", "hotreload.step.atlas", "Loading sprite atlas...");
        putStep("texture", "hotreload.step.texture", "Loading textures...");
        putStep("font", "hotreload.step.font", "Loading fonts...");
        putStep("sound", "hotreload.step.sound", "Loading sound effects...");
        putStep("music", "hotreload.step.music", "Loading music...");
        putStep("effect", "hotreload.step.effect", "Loading effects...");
        putStep("content", "hotreload.step.content", "Loading content...");
        putStep("mod", "hotreload.step.mod", "Loading mod resources...");
        putStep("resource", "hotreload.step.resource", "Loading game resources...");
        putStep("resume", "hotreload.step.resume", "Restoring saved game...");
        putStep("done", "hotreload.screen.done", "Reload complete");

        logoTexture = new Texture(Core.files.internal("sprites/logo.png"));
        logoTexture.setFilter(TextureFilter.linear);
        logoRegion = new TextureRegion(logoTexture);

        backgroundTexture = createDirtTexture();
        backgroundRegion = new TextureRegion(backgroundTexture);

        fontGenerator = new FreeTypeFontGenerator(Core.files.internal("fonts/font.woff"));
        float scl = Math.max(0.75f, Scl.scl());
        titleFont = createFont(Math.max(22, Math.round(38f * scl)), true);
        stepFont = createFont(Math.max(16, Math.round(23f * scl)), false);
        logFont = createFont(Math.max(13, Math.round(17f * scl)), false);

        previousLogger = Log.logger;
        Log.logger = this;
    }

    private void putStep(String name, String key, String fallback){
        stepLabels.put(name, text(key, fallback));
    }

    private String step(String name){
        String value = stepLabels.get(name);
        return value == null ? text("hotreload.step." + name, "Loading...") : value;
    }

    private static String text(String key, String fallback){
        try{
            return Core.bundle == null ? fallback : Core.bundle.get(key, fallback);
        }catch(Throwable ignored){
            return fallback;
        }
    }

    private static Field findField(Class<?> type, String name){
        Class<?> current = type;
        while(current != null){
            try{
                return current.getDeclaredField(name);
            }catch(NoSuchFieldException ignored){
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private Font createFont(int size, boolean border){
        FreeTypeFontParameter parameter = new FreeTypeFontParameter();
        parameter.size = size;
        parameter.incremental = true;
        parameter.shadowColor = dark;
        parameter.shadowOffsetX = 1;
        parameter.shadowOffsetY = 2;
        if(border){
            parameter.borderWidth = 1.5f;
            parameter.borderColor = dark;
        }
        Font font = fontGenerator.generateFont(parameter);
        font.setUseIntegerPositions(true);
        return font;
    }

    private static Texture createDirtTexture(){
        int base = dirtBase.rgba8888();
        int darkColor = dirtDark.rgba8888();
        int darker = dirtDarker.rgba8888();
        int light = dirtLight.rgba8888();
        int gray = dirtGray.rgba8888();

        Pixmap pixmap = new Pixmap(16, 16);
        Random random = new Random(0x4D494E44L);
        for(int y = 0; y < 16; y++){
            for(int x = 0; x < 16; x++){
                int roll = random.nextInt(100);
                int color =
                    roll < 55 ? base :
                    roll < 75 ? darkColor :
                    roll < 89 ? darker :
                    roll < 97 ? light : gray;
                pixmap.set(x, y, color);
            }
        }

        Texture texture = new Texture(pixmap);
        pixmap.dispose();
        texture.setWrap(TextureWrap.repeat);
        texture.setFilter(TextureFilter.nearest);
        return texture;
    }

    /**
     * Log capture. Runs on any thread, so the ring buffer is guarded by logLock.
     */
    @Override
    public void log(LogLevel level, String message){
        captureLog(level, message);
        if(previousLogger != null){
            try{
                previousLogger.log(level, message);
            }catch(Throwable ignored){
            }
        }
    }

    private void captureLog(LogLevel level, String message){
        if(message == null) return;
        String cleaned;
        try{
            cleaned = Log.removeColors(message);
        }catch(Throwable t){
            cleaned = message;
        }

        String prefix =
            level == LogLevel.err ? "[E] " :
            level == LogLevel.warn ? "[W] " :
            level == LogLevel.debug ? "[D] " : "[I] ";
        String[] lines = cleaned.split("\\r?\\n");

        synchronized(logLock){
            //Insert in reverse so the first line of a multi-line message ends up newest/topmost.
            for(int i = lines.length - 1; i >= 0; i--){
                String line = lines[i];
                if(line == null) continue;
                line = line.trim();
                if(line.isEmpty()) continue;
                if(line.length() > 180){
                    line = line.substring(0, 177) + "...";
                }
                insertLog((i == 0 ? prefix : "") + line, level.ordinal());
            }
        }
    }

    private void insertLog(String text, int level){
        int move = Math.min(logCount, MAX_LOGS - 1);
        for(int i = move; i > 0; i--){
            logTexts[i] = logTexts[i - 1];
            logLevels[i] = logLevels[i - 1];
        }
        logTexts[0] = text;
        logLevels[0] = level;
        if(logCount < MAX_LOGS){
            logCount++;
        }
    }

    @Override
    public void update(){
        if(disposed) return;

        float width = Core.graphics.getWidth();
        float height = Core.graphics.getHeight();
        if(width <= 0f || height <= 0f) return;

        boolean finished = isFinished();
        boolean resumePending = "1".equals(System.getProperty("hotreload.resume.pending"));
        String step;
        float target;

        if(finished){
            if(resumePending){
                if(resumeWaitStart == 0){
                    resumeWaitStart = System.nanoTime();
                }
                //Safety valve: never leave the reload screen covering the game forever if the
                //resume request was lost.
                if(System.nanoTime() - resumeWaitStart > 30_000_000_000L){
                    System.clearProperty("hotreload.resume.pending");
                    resumePending = false;
                }
                waitedForResume = true;
                step = step("resume");
                target = 1f;
            }else{
                if(!done){
                    done = true;
                    //When a saved game is being restored, the overlay already stayed visible for
                    //the whole load; hide it as soon as the map is ready instead of holding the
                    //completion screen again.
                    doneAt = waitedForResume ? System.nanoTime() - HOLD_NANOS : System.nanoTime();
                }
                step = step("done");
                target = 1f;
            }
        }else{
            float assetProgress = 0f;
            AssetDescriptor current = null;
            try{
                if(Core.assets != null){
                    assetProgress = Core.assets.getProgress();
                    current = Core.assets.getCurrentLoading();
                }
            }catch(Throwable ignored){
            }
            if(Float.isNaN(assetProgress) || Float.isInfinite(assetProgress)){
                assetProgress = 0f;
            }
            assetProgress = Math.max(0f, Math.min(1f, assetProgress));
            target = 0.02f + assetProgress * 0.98f;
            step = currentStep(current);
        }

        float dt = Core.graphics.getDeltaTime();
        float factor = 1f - (float)Math.exp(-Math.max(0f, dt) * 12f);
        progress += (target - progress) * factor;
        if(done){
            progress = Math.max(progress, Math.min(1f, target));
        }
        progress = Math.max(0f, Math.min(1f, progress));

        render(width, height, step, progress);

        if(done && !removing && System.nanoTime() - doneAt >= HOLD_NANOS){
            scheduleRemoval();
        }
    }

    private String currentStep(AssetDescriptor current){
        if(current == null) return step("waiting");

        String file = current.fileName == null ? "" : current.fileName;
        String type = current.type == null ? "" : current.type.getSimpleName();

        if("contentcreate".equals(file)) return step("contentcreate");
        if("contentinit".equals(file) || "ContentLoader".equals(type)) return step("contentinit");
        if("mergeUI".equals(file) || "PixmapPacker".equals(type)) return step("mergeui");
        if("baseparts".equals(file) || "BaseRegistry".equals(type)) return step("baseparts");
        if("maps".equals(file) || file.startsWith("maps/") || "Map".equals(type)) return step("maps");
        if("TextureAtlas".equals(type) || file.endsWith(".aatls")) return step("atlas");
        if("Texture".equals(type) || file.endsWith(".png")) return step("texture");
        if("Font".equals(type) || file.startsWith("fonts/")) return step("font");
        if("Sound".equals(type)) return step("sound");
        if("Music".equals(type)) return step("music");
        if("Effect".equals(type)) return step("effect");
        if("Content".equals(type) || type.endsWith("Content")) return step("content");
        if(file.toLowerCase(Locale.ROOT).contains("mod")) return step("mod");
        if(file.startsWith("sprites/")) return step("texture");
        return step("resource");
    }

    private boolean isFinished(){
        if(finishedField == null) return false;
        try{
            return finishedField.getBoolean(launcher);
        }catch(Throwable ignored){
            return false;
        }
    }

    private void render(float w, float h, String step, float shown){
        float scl = Math.max(0.75f, Scl.scl());

        Gl.viewport(0, 0, (int)w, (int)h);
        Draw.proj().setOrtho(0f, 0f, w, h);
        Draw.color();

        //Tiled pixel "dirt" background, like Minecraft's loading screen.
        float tile = Math.max(24f, 36f * scl);
        backgroundRegion.set(0f, 0f, w / tile, h / tile);
        Draw.color(Color.white);
        Draw.rect(backgroundRegion, w / 2f, h / 2f, w, h);
        Draw.color(0f, 0f, 0f, 0.42f);
        Fill.rect(w / 2f, h / 2f, w, h);

        //Mindustry logo from the main menu, in the "MOJANG" spot.
        float logoW = Math.min(w * 0.46f, 620f * scl);
        float logoH = logoW * (107f / 768f);
        float logoY = h * 0.82f;
        Draw.color(0f, 0f, 0f, 0.5f);
        Draw.rect(logoRegion, w / 2f + 3f * scl, logoY - 4f * scl, logoW, logoH);
        Draw.color();
        Draw.rect(logoRegion, w / 2f, logoY, logoW, logoH);

        titleFont.setColor(Color.white);
        titleFont.draw(title, w / 2f, h * 0.68f, Align.center);

        //Progress bar.
        float barW = Math.min(w * 0.5f, 520f * scl);
        float barH = Math.max(12f, 14f * scl);
        float barX = w / 2f;
        float barY = h * 0.59f;
        float border = Math.max(2f, 3f * scl);

        Draw.color(0f, 0f, 0f, 0.65f);
        Fill.rect(barX, barY - 2f * scl, barW + border * 4f, barH + border * 4f);
        Draw.color(barBorder);
        Fill.rect(barX, barY, barW + border * 2f, barH + border * 2f);
        Draw.color(barBack);
        Fill.rect(barX, barY, barW, barH);

        float fillW = barW * shown;
        if(fillW > 0.5f){
            Draw.color(accent);
            Fill.rect(barX - barW / 2f + fillW / 2f, barY, fillW, barH);
            Draw.color(1f, 1f, 1f, 0.18f);
            Fill.rect(barX - barW / 2f + fillW / 2f, barY + barH * 0.24f, fillW, barH * 0.32f);
        }

        String label = step + "  " + Math.round(shown * 100f) + "%";
        stepFont.setColor(Color.white);
        stepFont.draw(label, w / 2f, h * 0.50f, Align.center);

        drawLogs(w, h, scl);

        Draw.color();
        Draw.flush();
    }

    private void drawLogs(float w, float h, float scl){
        float logTop = h * 0.435f;
        float lineH = Math.max(18f, logFont.getLineHeight() + 5f * scl);
        float bottom = h * 0.06f;
        int maxLines = Math.max(0, Math.min(10, (int)((logTop - bottom) / lineH)));
        float maxWidth = Math.min(w * 0.72f, 900f * scl);

        synchronized(logLock){
            int count = Math.min(logCount, maxLines);
            for(int i = 0; i < count; i++){
                String text = logTexts[i];
                if(text == null) continue;
                String fitted = fitText(text, maxWidth);
                if(fitted.isEmpty()) continue;

                int level = logLevels[i];
                float alpha = Math.max(0.16f, 1f - i * 0.12f);
                Color base =
                    level >= 3 ? logErrorColor :
                    level == 2 ? logWarnColor :
                    level == 0 ? logDebugColor : logInfoColor;
                logColor.set(base).a(alpha);
                logFont.setColor(logColor);
                logFont.draw(fitted, w / 2f, logTop - i * lineH, Align.center);
            }
        }
    }

    private String fitText(String text, float maxWidth){
        if(text.length() > 180){
            text = text.substring(0, 177) + "...";
        }
        logLayout.setText(logFont, text);
        if(logLayout.width <= maxWidth) return text;

        int low = 0, high = text.length();
        while(low < high){
            int mid = (low + high + 1) / 2;
            logLayout.setText(logFont, text.substring(0, mid));
            if(logLayout.width <= maxWidth){
                low = mid;
            }else{
                high = mid - 1;
            }
        }
        if(low <= 0) return "";
        if(low < 4) return text.substring(0, low);
        return text.substring(0, low - 3) + "...";
    }

    private void scheduleRemoval(){
        if(removing) return;
        removing = true;
        Core.app.post(() -> {
            try{
                Seq<ApplicationListener> listeners = Core.app.getListeners();
                for(int i = listeners.size - 1; i >= 0; i--){
                    if(listeners.get(i) == this){
                        listeners.remove(i);
                    }
                }
            }catch(Throwable t){
                Log.err("[hotreload] Failed to remove the reload overlay.", t);
            }finally{
                dispose();
            }
        });
    }

    @Override
    public void dispose(){
        if(disposed) return;
        disposed = true;

        if(Log.logger == this){
            Log.logger = previousLogger;
        }

        disposeFont(titleFont);
        disposeFont(stepFont);
        disposeFont(logFont);
        disposeTexture(logoTexture);
        disposeTexture(backgroundTexture);
        if(fontGenerator != null){
            try{
                fontGenerator.dispose();
            }catch(Throwable t){
                Log.err("[hotreload] Error disposing overlay font generator.", t);
            }
        }
    }

    private static void disposeFont(Font font){
        if(font == null) return;
        try{
            font.dispose();
        }catch(Throwable t){
            Log.err("[hotreload] Error disposing overlay font.", t);
        }
        try{
            if(font.getData() instanceof Disposable){
                ((Disposable)font.getData()).dispose();
            }
        }catch(Throwable t){
            Log.err("[hotreload] Error disposing overlay font data.", t);
        }
    }

    private static void disposeTexture(Texture texture){
        if(texture == null) return;
        try{
            texture.dispose();
        }catch(Throwable t){
            Log.err("[hotreload] Error disposing overlay texture.", t);
        }
    }
}
