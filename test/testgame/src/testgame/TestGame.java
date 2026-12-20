package testgame;

import arc.ApplicationListener;
import arc.Core;
import arc.scene.Element;
import arc.scene.ui.TextButton;
import arc.util.Log;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.game.Rules;
import mindustry.maps.Map;
import mindustry.mod.Mod;
import mindustry.type.SectorPreset;

public class TestGame extends Mod{
    private static final int WAIT_MENU = 0, WAIT_GAME = 1, PREPARE = 2, WAIT_PAUSE = 3,
        WAIT_RELOAD = 4, WAIT_RESUME = 5, VERIFY = 6, DONE = 7;

    private int stage;
    private int frames;
    private boolean phaseOne;
    private boolean sawOverlayWhileWaiting;

    @Override
    public void init(){
        if(System.getProperty("hotreload.testgame.mode") == null) return;
        phaseOne = "1".equals(System.getProperty("hotreload.testgame.phase"));
        stage = phaseOne ? WAIT_RESUME : WAIT_MENU;
        Core.app.addListener(new ApplicationListener(){
            @Override
            public void update(){
                tick();
            }
        });
    }

    private void tick(){
        frames++;
        switch(stage){
            case WAIT_MENU:
                if(frames >= 60){
                    startGame();
                    stage = WAIT_GAME;
                    frames = 0;
                }
                break;
            case WAIT_GAME:
                if(frames % 20 == 0 && Vars.state.isGame() && Vars.ui.loadfrag != null && !Vars.ui.loadfrag.shown()){
                    stage = PREPARE;
                    frames = 0;
                }else if(frames > 1800){
                    fail("Timed out starting the map.");
                }
                break;
            case PREPARE:
                if(frames >= 20){
                    prepareMarker();
                    Vars.ui.paused.show();
                    stage = WAIT_PAUSE;
                    frames = 0;
                }
                break;
            case WAIT_PAUSE:
                if(frames >= Integer.getInteger("hotreload.testgame.pauseDelay", 30)){
                    String expected = Core.bundle.get("hotreload.reload", "Reload All Mods");
                    Element button = findButton(Vars.ui.paused.cont, expected);
                    if(button == null){
                        fail("Pause menu reload button not found.");
                        return;
                    }
                    Log.info("[hotreload-testgame] pause button visible=@ disabled=@ checked=@ netActive=@ editor=@ game=@",
                        button.visible,
                        button instanceof arc.scene.ui.Button ? ((arc.scene.ui.Button)button).isDisabled() : false,
                        button instanceof arc.scene.ui.Button ? ((arc.scene.ui.Button)button).isChecked() : false,
                        Vars.net.active(), Vars.state.isEditor(), Vars.state.isGame());
                    Log.info("[hotreload-testgame] pause buttons: @", buttonSummary(Vars.ui.paused.cont));
                    Log.info("[hotreload-testgame] Clicking the pause menu reload button.");
                    button.fireClick();
                    stage = WAIT_RELOAD;
                    frames = 0;
                }
                break;
            case WAIT_RELOAD:
                if(frames > 300){
                    fail("Reload was not triggered by the pause menu button.");
                }
                break;
            case WAIT_RESUME:
                if(overlayPresent()) sawOverlayWhileWaiting = true;
                if(Vars.state.isGame() && Vars.ui.loadfrag != null && !Vars.ui.loadfrag.shown()){
                    stage = VERIFY;
                    frames = 0;
                }else if(frames > 2400){
                    fail("Timed out waiting for the saved game to resume.");
                }
                break;
            case VERIFY:
                if(frames >= 60){
                    verifyResume();
                    stage = DONE;
                    frames = 0;
                }
                break;
            case DONE:
                if(frames >= 30){
                    Core.app.exit();
                    stage = WAIT_RELOAD;
                }
                break;
        }
    }

    private void startGame(){
        String mode = System.getProperty("hotreload.testgame.mode", "map");
        if("sector".equals(mode)){
            SectorPreset preset = Vars.content.sector("groundZero");
            if(preset == null) preset = Vars.content.sectors().first();
            Log.info("[hotreload-testgame] starting sector @", preset.name);
            Vars.control.playSector(preset.sector);
        }else{
            Map map = Vars.maps.byName("ancientCaldera");
            if(map == null) map = Vars.maps.defaultMaps().first();
            Log.info("[hotreload-testgame] starting map @", map.name());
            Vars.control.playMap(map, new Rules(), false);
        }
    }

    private void prepareMarker(){
        if(Vars.player == null || Vars.world.width() < 4 || Vars.world.height() < 4){
            fail("Player or world is not ready.");
            return;
        }

        int tx = Vars.world.width() / 2;
        int ty = Vars.world.height() / 2;
        Vars.world.tile(tx, ty).setBlock(Blocks.router, Vars.state.rules.defaultTeam);

        float px = Vars.world.unitWidth() * 0.5f + 16f;
        float py = Vars.world.unitHeight() * 0.5f + 16f;
        Vars.player.set(px, py);
        Vars.state.wave = 321;

        System.setProperty("hotreload.testgame.expected.wave", String.valueOf(Vars.state.wave));
        System.setProperty("hotreload.testgame.expected.tx", String.valueOf(tx));
        System.setProperty("hotreload.testgame.expected.ty", String.valueOf(ty));
        System.setProperty("hotreload.testgame.expected.x", String.valueOf(px));
        System.setProperty("hotreload.testgame.expected.y", String.valueOf(py));
        System.setProperty("hotreload.testgame.expected.map", Vars.state.map.name());
        System.setProperty("hotreload.testgame.expected.sector",
            Vars.state.rules.sector == null ? "" : String.valueOf(Vars.state.rules.sector.id));
        System.setProperty("hotreload.testgame.phase", "1");

        Log.info("[hotreload-testgame] Prepared marker at tile @,@ and player @,@; opening pause menu.", tx, ty, px, py);
    }

    private Element findButton(Element root, String text){
        if(root instanceof arc.scene.Group){
            for(Element element : ((arc.scene.Group)root).getChildren()){
                if(element instanceof TextButton){
                    CharSequence value = ((TextButton)element).getText();
                    if(value != null && value.toString().contains(text)) return element;
                }
                Element nested = findButton(element, text);
                if(nested != null) return nested;
            }
        }
        return null;
    }

    private void verifyResume(){
        String mode = System.getProperty("hotreload.testgame.mode", "map");
        int expectedWave = Integer.parseInt(System.getProperty("hotreload.testgame.expected.wave", "-1"));
        int tx = Integer.parseInt(System.getProperty("hotreload.testgame.expected.tx", "-1"));
        int ty = Integer.parseInt(System.getProperty("hotreload.testgame.expected.ty", "-1"));
        float x = Float.parseFloat(System.getProperty("hotreload.testgame.expected.x", "NaN"));
        float y = Float.parseFloat(System.getProperty("hotreload.testgame.expected.y", "NaN"));

        boolean ok = Vars.state.isGame();
        ok &= Vars.state.wave == expectedWave;
        ok &= Vars.world.tile(tx, ty) != null && Vars.world.tile(tx, ty).block() == Blocks.router;
        ok &= Math.abs(Vars.player.x - x) < 2f && Math.abs(Vars.player.y - y) < 2f;

        if("sector".equals(mode)){
            String expectedSector = System.getProperty("hotreload.testgame.expected.sector", "");
            ok &= Vars.state.rules.sector != null && String.valueOf(Vars.state.rules.sector.id).equals(expectedSector);
        }else{
            String expectedMap = System.getProperty("hotreload.testgame.expected.map", "");
            ok &= Vars.state.rules.sector == null && Vars.state.map.name().equals(expectedMap);
        }

        boolean overlayGone = !overlayPresent();
        ok &= overlayGone;
        ok &= sawOverlayWhileWaiting;

        Log.info("[hotreload-testgame] verify mode=@ ok=@ wave=@ player=@,@ tile=@ overlayGone=@ sawOverlayWhileWaiting=@",
            mode, ok, Vars.state.wave, Vars.player.x, Vars.player.y,
            Vars.world.tile(tx, ty) == null ? "null" : Vars.world.tile(tx, ty).block().name,
            overlayGone, sawOverlayWhileWaiting);

        if(ok){
            Log.info("[hotreload-testgame] AUTO-TEST COMPLETE: resumed the game successfully.");
        }else{
            Log.err("[hotreload-testgame] AUTO-TEST FAILED: resumed state did not match.");
        }
    }

    private void fail(String message){
        Log.err("[hotreload-testgame] @", message);
        Core.app.exit();
        stage = DONE;
        frames = 0;
    }

    private boolean overlayPresent(){
        for(ApplicationListener listener : Core.app.getListeners()){
            if(listener != null && listener.getClass().getName().contains("ReloadOverlay")){
                return true;
            }
        }
        return false;
    }

    private String buttonSummary(arc.scene.Group group){
        StringBuilder result = new StringBuilder();
        for(Element element : group.getChildren()){
            if(element instanceof TextButton){
                result.append(((TextButton)element).getText()).append(':').append((int)element.y).append(' ');
            }
        }
        return result.toString();
    }
}
